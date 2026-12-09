import type { Env } from "../../../infrastructure/runtime/env.ts";
import type { Database } from "../../../infrastructure/storage/contracts.ts";
import type { SubscriptionBody } from "../domain/subscription-body.ts";
import type { SubscriptionSource, SubscriptionTrafficMetadata } from "../types/subscription.types.ts";
import { replaceSubscriptionBody, subscriptionsDb } from "./subscription-body.repository.ts";

export interface CacheMetadataRow {
  content_hash: string | null;
  content_cached_at: number | null;
  traffic_fetched_at: number | null;
  traffic_json: string | null;
  refresh_blocked_until?: number | null;
}

export interface ExternalSnapshot {
  body: SubscriptionBody;
  contentCachedAt: number;
  trafficFetchedAt: number;
  traffic: SubscriptionTrafficMetadata | null;
}

export function bumpSubscriptionVersion(
  db: Database, sourceId: string, condition = { sql: "1", values: [] as (number | string)[] },
) {
  return db.prepare(
    `INSERT INTO subscription_versions (source_id, version) SELECT ?, 1 WHERE ${condition.sql}
     ON CONFLICT(source_id) DO UPDATE SET version = MIN(version + 1, 9007199254740991)`,
  ).bind(sourceId, ...condition.values);
}

export async function readExternalCache(env: Env, source: SubscriptionSource) {
  return subscriptionsDb(env).prepare(
    `SELECT CASE WHEN cache.source_id IS NOT NULL THEN body.content_hash END AS content_hash,
       cache.content_cached_at, cache.traffic_fetched_at, cache.traffic_json,
       CASE WHEN lease.owner <> '' THEN lease.expires_at END AS expires_at,
       lease.expires_at AS refresh_blocked_until
     FROM subscription_sources source
     LEFT JOIN subscription_bodies body ON body.source_id = source.id
     LEFT JOIN subscription_runtime_cache cache ON cache.source_id = source.id AND cache.source_url = source.url
     LEFT JOIN subscription_refresh_leases lease ON lease.source_id = source.id
     WHERE source.id = ? AND source.source_type = 'url' AND source.url = ?`,
  ).bind(source.id, source.url).first<CacheMetadataRow & { expires_at: number | null }>();
}

export async function claimExternalRefresh(
  env: Env, source: SubscriptionSource, owner: string, startedAt: number, expiresAt: number,
  freshAfter: number, mode: "content" | "traffic" | "force",
) {
  const fresh = mode === "traffic"
    ? "cache.traffic_fetched_at > ?"
    : `cache.content_cached_at > ? AND EXISTS (SELECT 1 FROM subscription_bodies WHERE source_id = source.id)`;
  const result = await subscriptionsDb(env).prepare(
    `INSERT INTO subscription_refresh_leases (source_id, owner, expires_at)
     SELECT source.id, ?, ? FROM subscription_sources source
     WHERE source.id = ? AND source.source_type = 'url' AND source.url = ? AND source.enabled = 1
       AND (source.update_enabled = 1 OR ? = 'force')
       AND source.cache_minutes = ?
       AND NOT EXISTS (SELECT 1 FROM subscription_runtime_cache cache
         WHERE cache.source_id = source.id AND cache.source_url = source.url AND ${fresh})
     ON CONFLICT(source_id) DO UPDATE SET owner = excluded.owner, expires_at = excluded.expires_at
     WHERE subscription_refresh_leases.expires_at <= ?
        OR (subscription_refresh_leases.owner = '' AND ? = 'force')`,
  ).bind(owner, expiresAt, source.id, source.url, mode, source.cacheMinutes, freshAfter, startedAt, mode).run();
  return result.meta?.changes === 1;
}

export function deferFailedRefresh(env: Env, sourceId: string, owner: string, retryAt: number) {
  return subscriptionsDb(env).prepare(
    "UPDATE subscription_refresh_leases SET owner = '', expires_at = ? WHERE source_id = ? AND owner = ?",
  ).bind(retryAt, sourceId, owner).run();
}

export function storeExternalSnapshot(
  db: Database, source: SubscriptionSource, snapshot: ExternalSnapshot,
  condition = { sql: "1", values: [] as (string | number)[] }, replaceBody = true,
) {
  return [
    ...(replaceBody ? replaceSubscriptionBody(db, source.id, snapshot.body, condition) : []),
    db.prepare(
      `INSERT INTO subscription_runtime_cache (source_id, source_url, content_cached_at, traffic_fetched_at, traffic_json)
       SELECT ?, ?, ?, ?, ? WHERE ${condition.sql}
       ON CONFLICT(source_id) DO UPDATE SET source_url = excluded.source_url,
         content_cached_at = excluded.content_cached_at, traffic_fetched_at = excluded.traffic_fetched_at,
         traffic_json = excluded.traffic_json`,
    ).bind(source.id, source.url, snapshot.contentCachedAt, snapshot.trafficFetchedAt,
      snapshot.traffic === null ? null : JSON.stringify(snapshot.traffic), ...condition.values),
  ];
}

export async function commitExternalRefresh(
  env: Env, source: SubscriptionSource, owner: string, snapshot: ExternalSnapshot, previousHash: string | null,
) {
  const db = subscriptionsDb(env);
  const condition = {
    sql: `EXISTS (SELECT 1 FROM subscription_refresh_leases WHERE source_id = ? AND owner = ? AND expires_at > ?)`,
    values: [source.id, owner, Date.now()],
  };
  const bodyChanged = previousHash !== snapshot.body.contentHash;
  const results = await db.batch([
    ...(bodyChanged ? [bumpSubscriptionVersion(db, source.id, condition)] : []),
    ...storeExternalSnapshot(db, source, snapshot, condition, bodyChanged),
    db.prepare("DELETE FROM subscription_refresh_leases WHERE source_id = ? AND owner = ?").bind(source.id, owner),
  ]);
  // The metadata UPDATE and snapshot/version changes are committed by the same batch.
  if (results.at(-2)?.meta?.changes !== 1) throw new Error("subscription_refresh_superseded");
}
