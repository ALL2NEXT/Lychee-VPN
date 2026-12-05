import type { Env } from "../../infrastructure/runtime/env.ts";
import type { Database } from "../../infrastructure/storage/contracts.ts";
import type { ClientAuth } from "../../shared/client-auth.ts";
import { isFutureTimestamp } from "../../shared/time.ts";
import { digest, randomCredential, unixTime, type DeviceProof } from "./auth-crypto.ts";

const DAY = 86400;
const iso = (seconds: number) => new Date(seconds * 1000).toISOString();

function setting(value: string | undefined, fallback: number, maximum: number) {
  if (value === undefined || value === "") return fallback;
  const number = Number(value);
  if (!Number.isSafeInteger(number) || number < 1 || number > maximum) throw new Error("invalid_auth_configuration");
  return number;
}

export function maxDevices(env: Env) {
  return setting(env.AUTH_MAX_DEVICES, 5, 100);
}

export async function createCredentials(env: Env, absoluteExpiry?: string) {
  const now = unixTime();
  const absolute = absoluteExpiry ? Date.parse(absoluteExpiry) / 1000
    : now + setting(env.AUTH_SESSION_TTL_SECONDS, 90 * DAY, 365 * DAY);
  const access = Math.min(absolute, now + setting(env.AUTH_ACCESS_TTL_SECONDS, 900, DAY));
  const refresh = Math.min(absolute, now + setting(env.AUTH_REFRESH_IDLE_SECONDS, 30 * DAY, 365 * DAY));
  const accessToken = randomCredential();
  const refreshToken = randomCredential();
  const [accessHash, refreshHash] = await Promise.all([digest(accessToken), digest(refreshToken)]);
  return {
    accessHash, refreshHash, now: iso(now),
    tokens: { tokenType: "DPoP", accessToken, refreshToken,
      accessExpiresAt: iso(access), refreshExpiresAt: iso(refresh), absoluteExpiresAt: iso(absolute) },
  };
}

export type Credentials = Awaited<ReturnType<typeof createCredentials>>;

const SESSION_COLUMNS = `s.id, s.user_id, s.device_row_id, s.absolute_expires_at,
    k.thumbprint, d.device_id, d.app_version, u.uid, u.email, u.identity_type, u.vip_expires_at,
    EXISTS (SELECT 1 FROM auth_verified_emails_mb v WHERE v.user_id = u.id AND v.email = u.email) AS email_verified`;
const SESSION_JOINS = `FROM user_sessions_mb s JOIN users_mb u ON s.user_id = u.id
    JOIN user_devices_mb d ON s.device_row_id = d.id AND d.user_id = u.id
    JOIN auth_device_keys_mb k ON d.id = k.device_row_id`;
const DB_NOW = "strftime('%Y-%m-%dT%H:%M:%fZ', 'now')";
const LIVE_SESSION = `s.revoked_at IS NULL AND s.absolute_expires_at > ${DB_NOW} AND s.refresh_expires_at > ${DB_NOW}
    AND u.status = 'active' AND NOT EXISTS (
      SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
    )`;

interface SessionRow {
  id: string;
  user_id: number;
  device_row_id: number;
  absolute_expires_at: string;
  thumbprint: string;
  device_id: string;
  app_version: string;
  uid: string;
  email: string;
  identity_type: string;
  vip_expires_at: string | null;
  email_verified: number;
}

export function findAccessSession(db: Database, hash: string) {
  return db.prepare(`SELECT ${SESSION_COLUMNS} ${SESSION_JOINS}
    WHERE ${LIVE_SESSION} AND s.access_token_hash = ? AND s.access_expires_at > ${DB_NOW}`)
    .bind(hash).first<SessionRow>();
}

function proofStatement(db: Database, proof: DeviceProof, operationId: string) {
  return db.prepare(`INSERT OR IGNORE INTO auth_request_proofs_mb (thumbprint, jti, operation_id, expires_at)
    SELECT ?, ?, ?, ? WHERE ? > unixepoch()`)
    .bind(proof.thumbprint, proof.jti, operationId, proof.expiresAt, proof.expiresAt);
}

const operationAllowed = `EXISTS (SELECT 1 FROM auth_request_proofs_mb
  WHERE thumbprint = ? AND jti = ? AND operation_id = ?)`;

function pruneProofs(db: Database) {
  return db.prepare(`DELETE FROM auth_request_proofs_mb WHERE rowid IN
    (SELECT rowid FROM auth_request_proofs_mb WHERE expires_at <= unixepoch() ORDER BY expires_at LIMIT 500)`);
}

export async function consumeAccessProof(db: Database, tokenHash: string, proof: DeviceProof): Promise<ClientAuth | null> {
  const now = unixTime();
  const timestamp = iso(now);
  const operation = [proof.thumbprint, proof.jti, crypto.randomUUID()];
  const results = await db.batch<SessionRow>([
    pruneProofs(db),
    proofStatement(db, proof, operation[2]),
    db.prepare(`UPDATE user_sessions_mb SET last_used_at = ?
      WHERE access_token_hash = ? AND last_used_at <= ? AND ${operationAllowed}
        AND id IN (SELECT s.id ${SESSION_JOINS} WHERE ${LIVE_SESSION}
          AND s.access_token_hash = ? AND s.access_expires_at > ${DB_NOW} AND k.thumbprint = ?)`)
      .bind(timestamp, tokenHash, iso(now - 60), ...operation, tokenHash, proof.thumbprint),
    db.prepare(`SELECT ${SESSION_COLUMNS} ${SESSION_JOINS}
      WHERE ${LIVE_SESSION} AND s.access_token_hash = ? AND s.access_expires_at > ${DB_NOW} AND k.thumbprint = ?
        AND ${operationAllowed}`)
      .bind(tokenHash, proof.thumbprint, ...operation),
  ]);
  const row = results[3]?.results[0];
  return row ? {
    userId: row.user_id, uid: row.uid, deviceId: row.device_id, deviceRowId: row.device_row_id,
    sessionId: row.id, email: row.email, emailVerified: Boolean(row.email_verified),
    access: { accountStatus: "normal", identityType: row.identity_type === "bot" ? "bot" : "human",
      vipActive: isFutureTimestamp(row.vip_expires_at), appVersion: row.app_version },
  } : null;
}

export function findRefreshSession(db: Database, hash: string) {
  return db.prepare(`SELECT ${SESSION_COLUMNS} ${SESSION_JOINS} WHERE ${LIVE_SESSION} AND s.id = COALESCE(
    (SELECT id FROM user_sessions_mb WHERE refresh_token_hash = ?),
    (SELECT session_id FROM user_session_refresh_history_mb WHERE token_hash = ?))`)
    .bind(hash, hash).first<SessionRow>();
}

export async function rotateRefresh(
  db: Database, session: SessionRow, presented: string, proof: DeviceProof, next: Credentials,
) {
  const operation = [proof.thumbprint, proof.jti, crypto.randomUUID()];
  // Only the request that inserted this proof can mutate the family. A fresh proof
  // with a spent refresh token revokes it, including when two rotations race.
  const results = await db.batch([
    pruneProofs(db),
    proofStatement(db, proof, operation[2]),
    db.prepare(`UPDATE user_sessions_mb SET revoked_at = ?, revoke_reason = 'refresh_reuse'
      WHERE id = ? AND revoked_at IS NULL AND absolute_expires_at > ${DB_NOW} AND refresh_expires_at > ${DB_NOW}
        AND ${operationAllowed} AND EXISTS (
          SELECT 1 FROM user_session_refresh_history_mb WHERE session_id = ? AND token_hash = ?
        )`).bind(next.now, session.id, ...operation, session.id, presented),
    db.prepare(`INSERT INTO user_session_refresh_history_mb (session_id, token_hash, used_at)
      SELECT s.id, ?, ? ${SESSION_JOINS}
      WHERE ${LIVE_SESSION} AND s.id = ? AND s.refresh_token_hash = ? AND k.thumbprint = ?
        AND ${operationAllowed}`)
      .bind(presented, next.now, session.id, presented, proof.thumbprint, ...operation),
    db.prepare(`UPDATE user_sessions_mb
      SET access_token_hash = ?, refresh_token_hash = ?, access_expires_at = ?, refresh_expires_at = ?, last_used_at = ?
      WHERE id = ? AND changes() = 1`)
      .bind(next.accessHash, next.refreshHash, next.tokens.accessExpiresAt, next.tokens.refreshExpiresAt, next.now, session.id),
  ]);
  if (results[4]?.meta?.changes === 1) return "rotated";
  return Number(results[2]?.meta?.changes) > 0 ? "reused" : "invalid";
}

export async function revokeSessions(db: Database, filter: { userId?: number; sessionId?: string; deviceId?: string }, reason: string) {
  if (!filter.userId && !filter.deviceId) throw new Error("session_revocation_scope_required");
  await db.prepare(`UPDATE user_sessions_mb SET revoked_at = ?, revoke_reason = ?
    WHERE revoked_at IS NULL AND (? IS NULL OR user_id = ?) AND (? IS NULL OR id = ?)
      AND (? IS NULL OR device_row_id = (SELECT id FROM user_devices_mb WHERE device_id = ?))`)
    .bind(new Date().toISOString(), reason, filter.userId ?? null, filter.userId ?? null,
      filter.sessionId ?? null, filter.sessionId ?? null, filter.deviceId ?? null, filter.deviceId ?? null).run();
}

export async function listSessions(db: Database, filter: { userId?: number; deviceId?: string; currentId?: string }) {
  const now = new Date().toISOString();
  const result = await db.prepare(`SELECT s.id, d.device_id AS deviceId, u.uid, d.brand, d.model,
      s.created_at AS createdAt, s.last_used_at AS lastUsedAt, s.access_expires_at AS accessExpiresAt,
      s.refresh_expires_at AS refreshExpiresAt, s.absolute_expires_at AS absoluteExpiresAt,
      (s.id = ?) AS current, k.bound_at AS keyBoundAt
      ${SESSION_JOINS} WHERE s.revoked_at IS NULL AND s.refresh_expires_at > ? AND s.absolute_expires_at > ?
      AND (? IS NULL OR s.user_id = ?) AND (? IS NULL OR d.device_id = ?)
      ORDER BY s.last_used_at DESC, s.id LIMIT 100`)
    .bind(filter.currentId ?? "", now, now, filter.userId ?? null, filter.userId ?? null,
      filter.deviceId ?? null, filter.deviceId ?? null)
    .all<{ current: number }>();
  return result.results.map((row) => ({ ...row, current: Boolean(row.current) }));
}

export function authEvent(db: Database, event: string, userId: number | null, deviceId: string) {
  return db.prepare(`INSERT INTO auth_events_mb (event, user_id, device_id, occurred_at) VALUES (?, ?, ?, ?)`)
    .bind(event, userId, deviceId, new Date().toISOString()).run();
}
