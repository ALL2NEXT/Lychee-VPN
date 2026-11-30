import type { Database } from "../../../infrastructure/storage/contracts.ts";
import { cleanText } from "../../../shared/values.ts";
import type { RegistrationCodeRow } from "./registration.rows.ts";

export async function readCodeUsages(db: Database, codeId: number) {
  const code = await db.prepare(
    "SELECT id, code FROM registration_codes_mb WHERE id = ?",
  ).bind(codeId).first<{ id: number; code: string }>();
  if (!code) return null;

  const query = await db.prepare(
    `SELECT use_number, uid, used_at
         FROM registration_code_usages_mb
        WHERE registration_code_id = ?
        ORDER BY use_number ASC`,
  ).bind(codeId).all<{ use_number: number; uid: string; used_at: string }>();
  return {
    ok: true,
    code: cleanText(code.code),
    usages: (query.results || []).map((row) => ({
      useNumber: Number(row.use_number),
      uid: cleanText(row.uid),
      usedAt: cleanText(row.used_at),
    })),
  };
}

export async function readCodes(db: Database, limit: number) {
  const query = await db.prepare(
    `SELECT codes.id, codes.code, codes.created_at, codes.max_uses,
              codes.use_count, codes.used_at, codes.used_by_uid,
              COALESCE((
                SELECT group_concat(uid, ', ')
                  FROM (
                    SELECT usage.uid
                      FROM registration_code_usages_mb AS usage
                     WHERE usage.registration_code_id = codes.id
                       AND usage.uid <> ''
                     ORDER BY usage.use_number
                     LIMIT 2
                  )
              ), '') AS preview_uids
         FROM registration_codes_mb AS codes
        ORDER BY codes.created_at DESC, codes.id DESC
        LIMIT ?`,
  ).bind(limit).all<RegistrationCodeRow>();
  return (query.results || []).map((row) => ({
      id: Number(row.id),
      code: cleanText(row.code),
      createdAt: cleanText(row.created_at),
      maxUses: Number(row.max_uses),
      useCount: Number(row.use_count),
      usedAt: cleanText(row.used_at),
      usedByUid: cleanText(row.used_by_uid),
      previewUids: cleanText(row.preview_uids),
      used: Number(row.use_count) >= Number(row.max_uses),
  }));
}

export async function insertCodes(db: Database, codes: Set<string>, createdAt: string, requestedMaxUses: number) {
  const statements = Array.from(codes, (code) => db.prepare(
    "INSERT INTO registration_codes_mb (code, created_at, max_uses) VALUES (?, ?, ?)",
  ).bind(code, createdAt, requestedMaxUses));
  await db.batch(statements);
}
