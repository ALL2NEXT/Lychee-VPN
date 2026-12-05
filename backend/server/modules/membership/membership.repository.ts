import type { Database } from "../../infrastructure/storage/contracts.ts";
import type { ClientAuth } from "../../shared/client-auth.ts";
import { cleanText } from "../../shared/values.ts";

export function readActivationAccount(db: Database, userId: number) {
  return db.prepare("SELECT status FROM users_mb WHERE id = ?").bind(userId).first<{ status: string }>();
}

export function findUnusedCard(db: Database, code: string) {
  return db.prepare("SELECT duration_days FROM vip_activation_codes_mb WHERE code = ? AND used_at IS NULL")
    .bind(code).first<{ duration_days: number }>();
}

export function redeemCard(db: Database, code: string, { userId, uid, sessionId }: ClientAuth, durationDays: number, usedAt: string) {
  return db.batch([
    db.prepare(
      `UPDATE vip_activation_codes_mb
              SET used_at = ?, used_by_user_id = ?, used_by_uid = ?
            WHERE code = ? AND used_at IS NULL
              AND EXISTS (SELECT 1 FROM users_mb WHERE id = ? AND status = 'active')
              AND EXISTS (SELECT 1 FROM user_sessions_mb WHERE id = ? AND user_id = ? AND revoked_at IS NULL)`,
    ).bind(usedAt, userId, uid, code, userId, sessionId, userId),
    db.prepare(
      `UPDATE users_mb
              SET vip_expires_at = strftime(
                '%Y-%m-%dT%H:%M:%S+08:00',
                MAX(COALESCE(unixepoch(vip_expires_at), 0), unixepoch(?)) + ? * 86400,
                'unixepoch', '+8 hours'
              )
            WHERE id = ? AND status = 'active' AND changes() > 0`,
    ).bind(usedAt, durationDays, userId),
  ]);
}

export async function readVipCodes(db: Database, limit: number) {
  const query = await db.prepare(
    `SELECT id, code, duration_days, created_at, used_at, used_by_uid
         FROM vip_activation_codes_mb
        ORDER BY created_at DESC, id DESC
        LIMIT ?`,
  ).bind(limit).all<{
    id: number;
    code: string;
    duration_days: number;
    created_at: string;
    used_at: string | null;
    used_by_uid: string;
  }>();
  return (query.results || []).map((row) => ({
      id: Number(row.id),
      code: cleanText(row.code),
      durationDays: Number(row.duration_days),
      createdAt: cleanText(row.created_at),
      usedAt: cleanText(row.used_at),
      usedByUid: cleanText(row.used_by_uid),
      used: Boolean(row.used_at),
  }));
}

export async function insertVipCodes(db: Database, codes: Set<string>, durationDays: number, createdAt: string) {
  await db.batch(Array.from(codes, (code) => db.prepare(
    "INSERT INTO vip_activation_codes_mb (code, duration_days, created_at) VALUES (?, ?, ?)",
  ).bind(code, durationDays, createdAt)));
}
