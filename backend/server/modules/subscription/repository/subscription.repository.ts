import type { Env } from "../../../infrastructure/runtime/env.ts";
import type { Database, PreparedStatement } from "../../../infrastructure/storage/contracts.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { verifySubscriptionBody, type SubscriptionBody } from "../domain/subscription-body.ts";
import type { SubscriptionGroup, SubscriptionSource } from "../types/subscription.types.ts";
import { bodyPartsQuery, replaceSubscriptionBody, subscriptionsDb, type SubscriptionPartRow } from "./subscription-body.repository.ts";
import { bumpSubscriptionVersion, storeExternalSnapshot, type CacheMetadataRow, type ExternalSnapshot } from "./subscription-cache.repository.ts";

interface GroupRow {
  id: string;
  name: string;
  enabled: number;
  allowed_statuses_json: string;
  allowed_identity_types_json: string;
  allowed_membership_types_json: string;
  min_app_version: string;
  max_app_version: string;
}

interface SourceRow extends CacheMetadataRow {
  cache_source_id: string | null;
  id: string;
  group_id: string;
  name: string;
  source_type: SubscriptionSource["sourceType"];
  url: string;
  enabled: number;
  update_enabled: number;
  cache_minutes: number;
  auto_rename: number;
  deduplicate: number;
  remark: string;
  version: number | null;
}

interface CatalogRow {
  revision: number;
  updated_at: string;
}

interface CatalogOptions {
  sourceId?: string;
  includeContent?: boolean;
  includeCache?: boolean;
}

function parseSelection<T extends string>(value: string, allowed: T[]): T[] {
  const parsed: unknown = JSON.parse(value);
  return Array.isArray(parsed)
    ? [...new Set(parsed.filter((item): item is T => allowed.includes(item)))]
    : [];
}

export async function readSubscriptionCatalog(env: Env, options: CatalogOptions = {}) {
  const db = subscriptionsDb(env);
  const bySource = options.sourceId !== undefined;
  const groupQuery = `SELECT id, name, enabled, allowed_statuses_json, allowed_identity_types_json,
       allowed_membership_types_json, min_app_version, max_app_version
     FROM subscription_groups
     ${bySource ? "WHERE id = (SELECT group_id FROM subscription_sources WHERE id = ?)" : ""}
     ORDER BY group_order, id`;
  const sourceQuery = `SELECT source.id, source.group_id, source.name, source.source_type, source.url,
       source.enabled, source.update_enabled, source.cache_minutes, source.auto_rename,
       source.deduplicate, source.remark, body.content_hash, versions.version
       ${options.includeCache ? `, cache.source_id AS cache_source_id, cache.content_cached_at,
         cache.traffic_fetched_at, cache.traffic_json, lease.expires_at AS refresh_blocked_until` : ""}
     FROM subscription_sources source
     LEFT JOIN subscription_bodies body ON body.source_id = source.id
     LEFT JOIN subscription_versions versions ON versions.source_id = source.id
     ${options.includeCache ? `LEFT JOIN subscription_runtime_cache cache
       ON cache.source_id = source.id AND cache.source_url = source.url
       LEFT JOIN subscription_refresh_leases lease ON lease.source_id = source.id` : ""}
     ${bySource ? "WHERE source.id = ?" : ""}
     ORDER BY source.group_id, source.source_order, source.id`;
  const statements = [
    db.prepare("SELECT revision, updated_at FROM subscription_catalog WHERE id = 1"),
    ...[groupQuery, sourceQuery].map((query) => bySource ? db.prepare(query).bind(options.sourceId) : db.prepare(query)),
  ];
  if (options.includeContent) {
    statements.push(
      db.prepare(`${bodyPartsQuery} WHERE source.source_type = 'content'
        ORDER BY body.source_id, part.part_index`),
      db.prepare("SELECT source_id, version FROM subscription_versions"),
    );
  }
  const [catalog, groupResult, sourceResult, parts, allVersions] = await db.batch(statements);
  const metadata = catalog.results[0] as CatalogRow | undefined;
  if (!metadata) throw new Error("subscription_catalog_missing");

  const partsBySource = new Map<string, SubscriptionPartRow[]>();
  for (const row of (parts?.results || []) as SubscriptionPartRow[]) {
    const rows = partsBySource.get(row.source_id) ?? [];
    rows.push(row);
    partsBySource.set(row.source_id, rows);
  }
  const sourcesByGroup = new Map<string, SubscriptionSource[]>();
  const versions = new Map<string, number>();
  const bodyHashes = new Map<string, string>();
  const cache = new Map<string, CacheMetadataRow>();
  for (const row of sourceResult.results as SourceRow[]) {
    const content = options.includeContent && row.source_type === "content"
      ? await verifySubscriptionBody(partsBySource.get(row.id) ?? [])
      : "";
    const sources = sourcesByGroup.get(row.group_id) ?? [];
    sources.push({
      id: row.id, sourceType: row.source_type, name: row.name, url: row.url, content,
      enabled: row.enabled === 1, updateEnabled: row.update_enabled === 1, cacheMinutes: row.cache_minutes,
      autoRename: row.source_type === "url" && row.auto_rename === 1,
      deduplicate: row.source_type === "url" && row.deduplicate === 1,
      remark: row.remark,
    });
    sourcesByGroup.set(row.group_id, sources);
    versions.set(row.id, row.version ?? 0);
    if (row.content_hash) bodyHashes.set(row.id, row.content_hash);
    if (options.includeCache && row.source_type === "url") {
      cache.set(row.id, {
        content_hash: row.cache_source_id === null ? null : row.content_hash,
        content_cached_at: row.content_cached_at,
        traffic_fetched_at: row.traffic_fetched_at,
        traffic_json: row.traffic_json,
        refresh_blocked_until: row.refresh_blocked_until,
      });
    }
  }
  for (const row of (allVersions?.results || []) as { source_id: string; version: number }[]) {
    versions.set(row.source_id, row.version);
  }
  const groups: SubscriptionGroup[] = (groupResult.results as GroupRow[]).map((row) => ({
    id: row.id, name: row.name, enabled: row.enabled === 1,
    allowedStatuses: parseSelection(row.allowed_statuses_json, ["normal", "banned"]),
    allowedIdentityTypes: [...new Set(parseSelection(row.allowed_identity_types_json, ["human", "bot", "unknown"])
      .map((identity) => identity === "unknown" ? "human" : identity))],
    allowedMembershipTypes: parseSelection(row.allowed_membership_types_json, ["member", "non_member"]),
    minAppVersion: row.min_app_version, maxAppVersion: row.max_app_version,
    subscriptions: sourcesByGroup.get(row.id) ?? [],
  }));
  return { revision: metadata.revision, updatedAt: metadata.updated_at, groups, versions, bodyHashes, cache };
}

function groupFields(group: SubscriptionGroup, order: number) {
  return [group.id, order, group.name, Number(group.enabled), JSON.stringify(group.allowedStatuses),
    JSON.stringify(group.allowedIdentityTypes), JSON.stringify(group.allowedMembershipTypes),
    group.minAppVersion, group.maxAppVersion];
}

function sourceFields(source: SubscriptionSource) {
  return [source.id, source.name, source.sourceType, source.url, Number(source.enabled), Number(source.updateEnabled),
    source.cacheMinutes, Number(source.autoRename), Number(source.deduplicate), source.remark];
}

type Catalog = Awaited<ReturnType<typeof readSubscriptionCatalog>>;
export type WarmedSubscription = ExternalSnapshot & { startedAt: number };

interface CatalogUpdate {
  groups: SubscriptionGroup[];
  localBodies: ReadonlyMap<string, SubscriptionBody>;
  warmed?: ReadonlyMap<string, WarmedSubscription>;
  importedVersions?: ReadonlyMap<string, number>;
  updatedAt?: string;
}

export async function saveSubscriptionCatalog(env: Env, current: Catalog, update: CatalogUpdate) {
  const { groups, localBodies, warmed, importedVersions, updatedAt = beijingTimestamp() } = update;
  const db = subscriptionsDb(env);
  const previousGroups = new Map(current.groups.map((group, index) => [group.id, groupFields(group, index)]));
  const previousSources = new Map(current.groups.flatMap((group) =>
    group.subscriptions.map((source, order) => [source.id, { source, order, groupId: group.id }] as const)));
  const statements: PreparedStatement[] = [];
  const nextGroupIds = new Set<string>();
  for (const [order, group] of groups.entries()) {
    if (nextGroupIds.has(group.id)) throw new Error("duplicate_subscription_group_id");
    nextGroupIds.add(group.id);
    const fields = groupFields(group, order);
    if (JSON.stringify(fields) === JSON.stringify(previousGroups.get(group.id))) continue;
    statements.push(db.prepare(
      `INSERT INTO subscription_groups (id, group_order, name, enabled, allowed_statuses_json,
        allowed_identity_types_json, allowed_membership_types_json, min_app_version, max_app_version, encryption_mode)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'none')
       ON CONFLICT(id) DO UPDATE SET group_order = excluded.group_order, name = excluded.name,
         enabled = excluded.enabled, allowed_statuses_json = excluded.allowed_statuses_json,
         allowed_identity_types_json = excluded.allowed_identity_types_json,
         allowed_membership_types_json = excluded.allowed_membership_types_json,
         min_app_version = excluded.min_app_version, max_app_version = excluded.max_app_version`,
    ).bind(...fields));
  }

  const nextSourceIds = new Set<string>();
  for (const group of groups) {
    for (const [order, source] of group.subscriptions.entries()) {
      if (nextSourceIds.has(source.id)) throw new Error("duplicate_subscription_source_id");
      nextSourceIds.add(source.id);
      const previous = previousSources.get(source.id);
      const fields = sourceFields(source);
      const sourceChanged = !previous || JSON.stringify(fields) !== JSON.stringify(sourceFields(previous.source));
      if (sourceChanged || previous?.order !== order || previous?.groupId !== group.id) {
        statements.push(putSource(db, fields, group.id, order));
      }
      if (sourceChanged && previous) {
        statements.push(db.prepare("DELETE FROM subscription_refresh_leases WHERE source_id = ?").bind(source.id));
        if (previous.source.url !== source.url || previous.source.sourceType !== source.sourceType) {
          statements.push(
            db.prepare("DELETE FROM subscription_runtime_cache WHERE source_id = ?").bind(source.id),
            db.prepare("DELETE FROM subscription_bodies WHERE source_id = ?").bind(source.id),
          );
        }
      }
      const localBody = localBodies.get(source.id);
      const localChanged = localBody && (
        previous?.source.sourceType !== "content" || localBody.contentHash !== current.bodyHashes.get(source.id)
      );
      if (localChanged) statements.push(...replaceSubscriptionBody(db, source.id, localBody));
      const snapshot = warmed?.get(source.id);
      if (snapshot) {
        statements.push(...storeExternalSnapshot(db, source, snapshot, {
          sql: `NOT EXISTS (SELECT 1 FROM subscription_runtime_cache
            WHERE source_id = ? AND source_url = ? AND content_cached_at > ?)`,
          values: [source.id, source.url, snapshot.startedAt],
        }));
      }
      if (!importedVersions && (sourceChanged || localChanged)) {
        statements.push(bumpSubscriptionVersion(db, source.id));
      }
    }
  }
  for (const id of previousSources.keys()) {
    if (!nextSourceIds.has(id)) statements.push(db.prepare("DELETE FROM subscription_sources WHERE id = ?").bind(id));
  }
  for (const id of previousGroups.keys()) {
    if (!nextGroupIds.has(id)) statements.push(db.prepare("DELETE FROM subscription_groups WHERE id = ?").bind(id));
  }
  if (importedVersions?.size) {
    for (const [id, version] of importedVersions) {
      if (current.versions.get(id) === version) continue;
      statements.push(db.prepare(
        `INSERT INTO subscription_versions (source_id, version) VALUES (?, ?)
         ON CONFLICT(source_id) DO UPDATE SET version = MAX(version, excluded.version)`,
      ).bind(id, version));
    }
  }
  if (!statements.length) return;
  try {
    await db.batch([
      db.prepare(`UPDATE subscription_catalog
        SET revision = CASE WHEN revision = ? THEN revision + 1 ELSE -1 END, updated_at = ? WHERE id = 1`)
        .bind(current.revision, updatedAt),
      ...statements,
    ]);
  } catch (error) {
    if (error instanceof Error && error.message.includes("subscription_catalog_revision")) {
      throw new Error("subscription_state_conflict", { cause: error });
    }
    throw error;
  }
}

function putSource(db: Database, fields: (string | number)[], groupId: string, order: number) {
  return db.prepare(
    `INSERT INTO subscription_sources (id, name, source_type, url, enabled, update_enabled, cache_minutes,
       auto_rename, deduplicate, remark, group_id, source_order)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
     ON CONFLICT(id) DO UPDATE SET name = excluded.name, source_type = excluded.source_type,
       url = excluded.url, enabled = excluded.enabled, update_enabled = excluded.update_enabled,
       cache_minutes = excluded.cache_minutes, auto_rename = excluded.auto_rename,
       deduplicate = excluded.deduplicate, remark = excluded.remark,
       group_id = excluded.group_id, source_order = excluded.source_order`,
  ).bind(...fields, groupId, order);
}
