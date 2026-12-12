import { createHash } from "node:crypto";
import { normalizeSettings } from "../../server/modules/configuration/policy.ts";
import { normalizeSubscriptionGroups } from "../../server/modules/subscription/domain/subscription-normalization.ts";
import { prepareSubscriptionBody } from "../../server/modules/subscription/domain/subscription-body.ts";
import {
  normalizeSystemLogRecordingSettings, SYSTEM_LOG_CATEGORIES, SYSTEM_LOG_DETAIL_KEYS,
} from "../../server/modules/system-log/system-log-settings.domain.ts";

export function columns(db, table) {
  return new Set(db?.prepare(`PRAGMA table_info(${table})`).all().map((row) => row.name) ?? []);
}

function readJson(entries, key) {
  const value = entries.get(key);
  if (value === undefined) return undefined;
  try {
    return JSON.parse(value);
  } catch {
    throw new Error(`legacy_json_invalid:${key}`);
  }
}

export function readLegacyLogSettings(entries) {
  const settings = normalizeSystemLogRecordingSettings(readJson(entries, "system-log-settings:v1"));
  const prefix = "system-log-settings:v2:";
  for (const category of SYSTEM_LOG_CATEGORIES) {
    const enabled = readJson(entries, `${prefix}category:${category}`);
    if (typeof enabled === "boolean") settings.categories[category] = enabled;
    for (const detail of SYSTEM_LOG_DETAIL_KEYS) {
      const value = readJson(entries, `${prefix}detail:${category}:${detail}`);
      if (typeof value === "boolean") settings.details[category][detail] = value;
    }
  }
  settings.schedule = readJson(entries, prefix + "schedule") ?? settings.schedule;
  settings.endpointRecording = readJson(entries, prefix + "endpoints") ?? settings.endpointRecording;
  for (const key of [...entries.keys()].sort()) {
    if (!key.startsWith(prefix + "endpoint:")) continue;
    const suffix = key.slice((prefix + "endpoint:").length);
    const rule = Buffer.from(suffix, "base64url").toString("utf8");
    const value = readJson(entries, key);
    if (typeof value === "boolean") settings.endpointRecording[rule] = value;
  }
  return normalizeSystemLogRecordingSettings(settings);
}

function legacyDatabaseCatalog(db) {
  const groupColumns = columns(db, "subscription_groups");
  if (!groupColumns.size) return null;
  const imported = columns(db, "subscription_store_meta").size && db.prepare(
    "SELECT value FROM subscription_store_meta WHERE key = 'legacy_kv_imported'",
  ).get()?.value === "1";
  const select = (columns, name, fallback) => columns.has(name) ? name : `${fallback} AS ${name}`;
  const groupRows = db.prepare(`SELECT id, name, enabled, allowed_statuses_json, min_app_version, max_app_version,
    ${select(groupColumns, "allowed_account_types_json", "NULL")},
    ${select(groupColumns, "allowed_identity_types_json", "'[\"human\",\"bot\"]'")},
    ${select(groupColumns, "allowed_membership_types_json", "'[\"member\",\"non_member\"]'")},
    ${select(groupColumns, "update_enabled", "0")}, ${select(groupColumns, "cache_minutes", "30")}
    FROM subscription_groups ORDER BY group_order, id`).all();
  if (!imported && !groupRows.length) return null;
  const selection = (value) => {
    try {
      const result = JSON.parse(value);
      return Array.isArray(result) ? result : [];
    } catch {
      return [];
    }
  };
  const legacyGroups = new Map(groupRows.map((row) => [row.id, {
    id: row.id, name: row.name, enabled: Boolean(row.enabled),
    allowedStatuses: selection(row.allowed_statuses_json),
    allowedAccountTypes: row.allowed_account_types_json === null ? undefined : selection(row.allowed_account_types_json),
    allowedIdentityTypes: selection(row.allowed_identity_types_json),
    allowedMembershipTypes: selection(row.allowed_membership_types_json),
    minAppVersion: row.min_app_version, maxAppVersion: row.max_app_version,
    updateEnabled: Boolean(row.update_enabled), cacheMinutes: row.cache_minutes, subscriptions: [],
  }]));
  const sourceColumns = columns(db, "subscription_sources");
  const rows = db.prepare(`SELECT id, group_id, name, source_type, url, content, content_key, enabled,
    auto_rename, remark, ${select(sourceColumns, "deduplicate", "1")},
    ${select(sourceColumns, "update_enabled", "NULL")}, ${select(sourceColumns, "cache_minutes", "NULL")}
    FROM subscription_sources ORDER BY group_id, source_order, id`).all();
  for (const row of rows) {
    const group = legacyGroups.get(row.group_id);
    if (!group) throw new Error("legacy_subscription_group_missing");
    group.subscriptions.push({
      id: row.id, name: row.name, sourceType: row.source_type, url: row.url, content: row.content,
      contentKey: row.content_key, enabled: Boolean(row.enabled), autoRename: Boolean(row.auto_rename),
      deduplicate: Boolean(row.deduplicate), remark: row.remark,
      updateEnabled: row.update_enabled === null ? group.updateEnabled : Boolean(row.update_enabled),
      cacheMinutes: row.cache_minutes ?? group.cacheMinutes,
    });
  }
  return [...legacyGroups.values()];
}

function rawSources(state) {
  if (Array.isArray(state.subscriptionGroups) && state.subscriptionGroups.length) {
    return state.subscriptionGroups.flatMap((group) => group?.subscriptions ?? group?.sources ?? []);
  }
  return state.subscriptions ?? state.sources ?? [];
}

function timestamp(value) {
  return Number.isSafeInteger(value) && value > 0 ? value : null;
}

function parseLegacyMigrationRecord(value) {
  if (typeof value !== "string" || value.length > 16_384) return {};
  try {
    const parsed = JSON.parse(value);
    return parsed && typeof parsed === "object" && !Array.isArray(parsed) ? parsed : {};
  } catch {
    return {};
  }
}

function normalizeLegacyAppSettings(value) {
  const settings = value && typeof value === "object" && !Array.isArray(value) ? { ...value } : {};
  if (Object.hasOwn(settings, "resourceMode")) {
    const legacy = parseLegacyMigrationRecord(settings.migrationLegacyJson);
    const source = settings.resourceMode === "remote" ? "remote_url"
      : legacy.downloadMode === "r2" || legacy.downloadMode === "local_file" ? legacy.downloadMode : null;
    return normalizeSettings({
      ...settings,
      resourceSource: source,
      distributionStrategy: settings.distributionStrategy || (settings.cdnEnabled ? "cdn_proxy" : "direct"),
      remoteAppVersion: settings.remoteAppVersion || (source === "remote_url" ? settings.latestAppVersion : ""),
      migrationStatus: source ? settings.migrationStatus : "resource_source_migration_pending",
    });
  }
  if (Object.hasOwn(settings, "resourceSource")) return normalizeSettings(settings);

  const mode = settings.downloadMode || "direct_url";
  const directUrl = String(settings.directUrl ?? settings.appDownloadUrl ?? "").trim();
  const cdnSourceUrl = String(settings.cdnSourceUrl ?? "").trim();
  const remoteConflict = Boolean(directUrl && cdnSourceUrl && directUrl !== cdnSourceUrl);
  const legacy = {
    downloadMode: mode, directUrl, cdnSourceUrl,
    r2BaseUrl: String(settings.r2BaseUrl ?? "").trim(),
    localFileBaseUrl: String(settings.localFileBaseUrl ?? "").trim(),
  };
  const version = String(settings.latestAppVersion ?? "").trim();
  if (mode === "r2" || mode === "local_file") {
    const fallback = (mode === "r2" ? legacy.r2BaseUrl : legacy.localFileBaseUrl).replace(/\/+$/, "");
    return normalizeSettings({
      ...settings, resourceSource: mode, distributionStrategy: "direct", remoteSourceUrl: "",
      remoteAppVersion: "",
      managedResourceKey: version ? `v${version}` : "", managedSha256: "",
      migrationStatus: version ? "managed_migration_pending" : "",
      migrationFallbackUrl: fallback,
      migrationLegacyJson: JSON.stringify(legacy), appDownloadUrl: "",
    });
  }
  if (mode !== "direct_url" && mode !== "cdn_proxy_url") throw new Error("legacy_download_mode_invalid");
  return normalizeSettings({
    ...settings, resourceSource: "remote_url",
    distributionStrategy: mode === "cdn_proxy_url" ? "cdn_proxy" : "direct",
    remoteSourceUrl: mode === "cdn_proxy_url" ? cdnSourceUrl : directUrl,
    remoteAppVersion: version,
    managedResourceKey: "", managedSha256: "",
    migrationStatus: remoteConflict ? "remote_source_conflict" : "",
    migrationFallbackUrl: "", migrationLegacyJson: remoteConflict ? JSON.stringify(legacy) : "",
    appDownloadUrl: "",
  });
}

export async function buildLegacyPlan(entries, subscriptionDb) {
  const state = readJson(entries, "state:v1") ?? {};
  const existing = legacyDatabaseCatalog(subscriptionDb);
  const input = existing ? { subscriptionGroups: existing } : state;
  const groups = normalizeSubscriptionGroups(input);
  const originals = rawSources(input).filter((source) => source && typeof source === "object");
  if (existing && originals.length !== groups.reduce((total, group) => total + group.subscriptions.length, 0)) {
    throw new Error("legacy_subscription_source_count_mismatch");
  }
  const originalsById = new Map(originals.map((source) => [String(source.id), source]));
  const legacyCache = columns(subscriptionDb, "subscription_runtime_cache").size
    ? subscriptionDb.prepare(`SELECT source_id, source_url, content_cached_at, traffic_fetched_at, traffic_json
      FROM subscription_runtime_cache`).all()
    : [];
  const cacheById = new Map(legacyCache.map((row) => [row.source_id, row]));
  const versions = new Map(Object.entries(state.subscriptionVersions ?? {})
    .filter(([, version]) => Number.isSafeInteger(Number(version)) && Number(version) >= 0)
    .map(([id, version]) => [id, Number(version)]));
  const localBodies = new Map();
  const warmed = new Map();
  const metadataOnly = new Map();
  const unmatchedCacheIds = [];
  const missingDisabledSnapshotIds = [];

  for (const source of groups.flatMap((group) => group.subscriptions)) {
    if (source.sourceType === "content") {
      const original = originalsById.get(source.id);
      if (original?.contentKey) {
        const text = entries.get(original.contentKey);
        if (text === undefined) throw new Error(`legacy_subscription_content_missing:${source.id}`);
        const expectedKey = `subscription-content:v1:${source.id}:${createHash("sha256").update(text).digest("hex")}`;
        if (original.contentKey !== expectedKey) throw new Error(`legacy_subscription_checksum_mismatch:${source.id}`);
        source.content = text;
      } else if (typeof original?.content === "string") {
        source.content = original.content;
      }
      localBodies.set(source.id, await prepareSubscriptionBody(source.content));
      continue;
    }
    const cache = cacheById.get(source.id);
    const content = entries.get(`subscription-cache:v1:${source.id}`);
    const matches = source.url && cache?.source_url === source.url;
    if (content !== undefined && !matches) unmatchedCacheIds.push(source.id);
    if (!source.updateEnabled && source.url && (content === undefined || !matches)) {
      missingDisabledSnapshotIds.push(source.id);
    }
    if (!matches) continue;
    const metadata = {
      trafficFetchedAt: timestamp(cache.traffic_fetched_at),
      traffic: cache.traffic_json ? JSON.parse(cache.traffic_json) : null,
    };
    if (content !== undefined) {
      warmed.set(source.id, {
        ...metadata, body: await prepareSubscriptionBody(content),
        contentCachedAt: timestamp(cache.content_cached_at),
        startedAt: Number.MAX_SAFE_INTEGER,
      });
    } else {
      metadataOnly.set(source.id, metadata);
    }
  }
  return {
    settings: normalizeLegacyAppSettings(state.settings),
    updatedAt: typeof state.updatedAt === "string" && Number.isFinite(Date.parse(state.updatedAt)) ? state.updatedAt : "",
    logSettings: readLegacyLogSettings(entries),
    groups, versions, localBodies, warmed, metadataOnly, unmatchedCacheIds, missingDisabledSnapshotIds,
    existingCatalog: Boolean(existing),
  };
}
