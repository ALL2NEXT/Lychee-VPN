import { deepStrictEqual } from "node:assert/strict";
import { importMigratedAppSettings, readAdminAppSettingsRecord } from "../../server/modules/configuration/index.ts";
import { readSubscriptionContent } from "../../server/modules/subscription/repository/subscription-body.repository.ts";
import { readExternalCache } from "../../server/modules/subscription/repository/subscription-cache.repository.ts";
import { readSubscriptionCatalog, saveSubscriptionCatalog } from "../../server/modules/subscription/repository/subscription.repository.ts";
import {
  importSystemLogSettings, readSystemLogRecordingSettings,
} from "../../server/modules/system-log/system-log-settings.repository.ts";
import { migrateHistoricalLogs } from "./legacy-logs.mjs";

function verify(actual, expected, errorCode) {
  try {
    deepStrictEqual(actual, expected);
  } catch {
    throw new Error(errorCode);
  }
}

async function importDomain(db, digest, verifyOnly, importAndVerify) {
  const table = await db.prepare(
    "SELECT name FROM sqlite_schema WHERE type = 'table' AND name = 'storage_cutover_receipt'",
  ).first();
  const receipt = table ? await db.prepare("SELECT backup_digest FROM storage_cutover_receipt WHERE id = 1").first() : null;
  if (receipt && receipt.backup_digest !== digest) throw new Error("storage_migration_backup_conflict");
  if (verifyOnly && !receipt) throw new Error("storage_migration_receipt_missing");
  const result = await importAndVerify(!verifyOnly && !receipt);
  if (!receipt) {
    await db.batch([
      db.prepare(`CREATE TABLE IF NOT EXISTS storage_cutover_receipt (
        id INTEGER PRIMARY KEY CHECK (id = 1), backup_digest TEXT NOT NULL, verified_at TEXT NOT NULL
      )`),
      db.prepare("INSERT INTO storage_cutover_receipt (id, backup_digest, verified_at) VALUES (1, ?, ?)")
        .bind(digest, new Date().toISOString()),
    ]);
  }
  return result;
}

export async function migrateStorageData(legacyUsers, env, plan, digest, verifyOnly, progress = () => {}) {
  progress("USERS_DB");
  await importDomain(env.USERS_DB, digest, verifyOnly, async (write) => {
    if (write) await importMigratedAppSettings(env, plan.settings, plan.updatedAt);
    const actual = (await readAdminAppSettingsRecord(env)).settings;
    const expectedFields = Object.keys(plan.settings).filter((field) => field !== "appDownloadUrl");
    verify(
      Object.fromEntries(expectedFields.map((field) => [field, actual[field]])),
      Object.fromEntries(expectedFields.map((field) => [field, plan.settings[field]])),
      "app_settings_verification_failed",
    );
  });

  progress("SUBSCRIPTIONS_DB");
  const subscriptions = await importDomain(env.SUBSCRIPTIONS_DB, digest, verifyOnly, async (write) => {
    const db = env.SUBSCRIPTIONS_DB;
    if (write) {
      await saveSubscriptionCatalog(env, await readSubscriptionCatalog(env), {
        groups: plan.groups, localBodies: plan.localBodies, warmed: plan.warmed,
        importedVersions: plan.versions, updatedAt: plan.updatedAt,
      });
      if (plan.metadataOnly.size) {
        const urls = new Map(plan.groups.flatMap((group) => group.subscriptions.map((source) => [source.id, source.url])));
        await db.batch([...plan.metadataOnly].map(([id, item]) =>
          db.prepare(
            `INSERT INTO subscription_runtime_cache (source_id, source_url, traffic_fetched_at, traffic_json)
             VALUES (?, ?, ?, ?) ON CONFLICT(source_id) DO UPDATE SET source_url = excluded.source_url,
               content_cached_at = NULL, traffic_fetched_at = excluded.traffic_fetched_at, traffic_json = excluded.traffic_json`,
          ).bind(id, urls.get(id), item.trafficFetchedAt, item.traffic === null ? null : JSON.stringify(item.traffic))));
      }
    }
    const actual = await readSubscriptionCatalog(env, { includeContent: true });
    verify(actual.groups, plan.groups, "subscription_catalog_verification_failed");
    const sources = actual.groups.flatMap((group) => group.subscriptions);
    const versions = new Map(sources.map((source) => [source.id, 0]));
    for (const [id, version] of plan.versions) versions.set(id, version);
    verify(actual.versions, versions, "subscription_version_verification_failed");

    for (const source of sources) {
      const cached = plan.warmed.get(source.id);
      const metadata = cached ?? plan.metadataOnly.get(source.id);
      if (metadata) {
        const row = await readExternalCache(env, source);
        verify([row?.content_cached_at, row?.traffic_fetched_at, row?.traffic_json],
          [cached?.contentCachedAt ?? null, metadata.trafficFetchedAt,
            metadata.traffic === null ? null : JSON.stringify(metadata.traffic)],
          `subscription_cache_metadata_verification_failed:${source.id}`);
      }
      if (cached) {
        verify(await readSubscriptionContent(env, source), cached.body.parts.join(""),
          `subscription_cache_content_verification_failed:${source.id}`);
      }
    }
    return {
      groups: actual.groups.length,
      sources: sources.length,
      versions: actual.versions.size,
      managedBodies: plan.localBodies.size,
      cachedBodies: plan.warmed.size,
      trafficMetadataOnly: plan.metadataOnly.size,
    };
  });

  progress("LOGS_DB");
  const logs = await importDomain(env.LOGS_DB, digest, verifyOnly, async (write) => {
    if (write) await importSystemLogSettings(env, plan.logSettings);
    verify(await readSystemLogRecordingSettings(env), plan.logSettings, "system_log_settings_verification_failed");
    return migrateHistoricalLogs(legacyUsers, env.LOGS_DB, write);
  });

  return {
    ...subscriptions, ...logs,
    appSettings: Object.keys(plan.settings).length,
    logEndpointRules: Object.keys(plan.logSettings.endpointRecording).length,
    existingSubscriptionCatalog: plan.existingCatalog,
    unmatchedCacheIds: plan.unmatchedCacheIds,
    missingDisabledSnapshotIds: plan.missingDisabledSnapshotIds,
  };
}
