import type { Env } from "../../../infrastructure/runtime/env.ts";
import type { Database } from "../../../infrastructure/storage/contracts.ts";
import { verifySubscriptionBody, type SubscriptionBody } from "../domain/subscription-body.ts";
import type { SubscriptionSource } from "../types/subscription.types.ts";

interface Condition {
  sql: string;
  values: (string | number)[];
}

export interface SubscriptionPartRow {
  source_id: string;
  part_index: number | null;
  part_count: number;
  byte_count: number;
  content_hash: string;
  content: string;
}

export function subscriptionsDb(env: Env) {
  if (!env.SUBSCRIPTIONS_DB) throw new Error("Missing database SUBSCRIPTIONS_DB");
  return env.SUBSCRIPTIONS_DB;
}

export const bodyPartsQuery = `SELECT body.source_id, body.content_hash, body.byte_count, body.part_count,
    part.part_index, part.content
  FROM subscription_bodies AS body
  JOIN subscription_sources AS source ON source.id = body.source_id
  LEFT JOIN subscription_body_parts AS part
    ON part.source_id = body.source_id AND part.content_hash = body.content_hash`;

export async function readSubscriptionContent(env: Env, source: SubscriptionSource) {
  const rows = await subscriptionsDb(env).prepare(
    `${bodyPartsQuery}
     WHERE source.id = ? AND source.source_type = ? AND source.url = ?
       AND (source.source_type = 'content' OR EXISTS (
         SELECT 1 FROM subscription_runtime_cache
         WHERE source_id = source.id AND source_url = source.url
       ))
     ORDER BY part.part_index`,
  ).bind(source.id, source.sourceType, source.url).all<SubscriptionPartRow>();
  return verifySubscriptionBody(rows.results);
}

export function replaceSubscriptionBody(
  db: Database, sourceId: string, body: SubscriptionBody, guard: Condition = { sql: "1", values: [] },
) {
  return [
    db.prepare(`DELETE FROM subscription_bodies
      WHERE source_id = ? AND content_hash <> ? AND (${guard.sql})`)
      .bind(sourceId, body.contentHash, ...guard.values),
    db.prepare(`INSERT INTO subscription_bodies (source_id, content_hash, byte_count, part_count)
      SELECT ?, ?, ?, ? WHERE ${guard.sql}
      ON CONFLICT(source_id) DO NOTHING`)
      .bind(sourceId, body.contentHash, body.byteCount, body.parts.length, ...guard.values),
    ...body.parts.map((content, index) => db.prepare(`INSERT INTO subscription_body_parts
      (source_id, content_hash, part_index, content) SELECT ?, ?, ?, ? WHERE ${guard.sql}
      ON CONFLICT(source_id, content_hash, part_index) DO NOTHING`)
      .bind(sourceId, body.contentHash, index, content, ...guard.values)),
  ];
}
