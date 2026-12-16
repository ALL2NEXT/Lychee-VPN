import type { Database } from "../../infrastructure/storage/contracts.ts";
import type { issueTokens } from "./session.domain.ts";

type IssuedTokens = Awaited<ReturnType<typeof issueTokens>>;

export interface SessionRow {
  id: string;
  user_id: number;
  device_row_id: number;
  access_expires_at: number;
  refresh_expires_at: number;
  absolute_expires_at: number;
  last_used_at: number;
  revoked_at: number | null;
  uid: string;
  status: string;
  identity_type: "human" | "bot";
  vip_expires_at: number | null;
  device_id: string;
  app_version: string;
  device_banned: number;
}

export interface LoginDeviceChallengeRow {
  challenge_hash: string;
  user_id: number;
  device_id: string;
  password_hash: string;
  created_at: string;
  expires_at: string;
  used_at: number | null;
  session_snapshot: string;
}

export function insertLoginDeviceChallenge(
  db: Database,
  hash: string,
  userId: number,
  deviceId: string,
  passwordHash: string,
  createdAt: string,
  expiresAt: string,
  requirePreviousUpdate = false,
  snapshotAt = createdAt,
) {
  const previousUpdateGuard = requirePreviousUpdate ? "AND changes() > 0" : "";
  return db.prepare(
    `INSERT INTO login_device_challenges_mb
       (challenge_hash, user_id, device_id, password_hash, created_at, expires_at, session_snapshot)
     SELECT ?, u.id, ?, ?, ?, ?, COALESCE((
       SELECT json_group_array(json_object('deviceRowId', d.id, 'sessionId', s.id))
       FROM user_sessions_mb s JOIN user_devices_mb d ON d.id = s.device_row_id
       WHERE s.user_id = u.id AND s.revoked_at IS NULL
         AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
         AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
         AND NOT EXISTS (
           SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
         )
     ), '[]') FROM users_mb u
     WHERE u.id = ? AND u.status = 'active' AND u.password_hash = ?
       ${previousUpdateGuard}
       AND NOT EXISTS (
         SELECT 1 FROM user_devices_mb d JOIN device_bans_mb b ON b.device_row_id = d.id
         WHERE d.device_id = ? AND b.lifted_at IS NULL
       )
     RETURNING challenge_hash`,
  ).bind(hash, deviceId, passwordHash, Date.parse(createdAt), Date.parse(expiresAt), snapshotAt, snapshotAt,
    userId, passwordHash, deviceId);
}

export function invalidateLoginDeviceChallenge(
  db: Database,
  hash: string,
  userId: number,
  deviceId: string,
  passwordHash: string,
  now: string,
  consumptionId: string,
) {
  return db.prepare(
    `UPDATE login_device_challenges_mb SET used_at = ?, consumption_id = ?
     WHERE challenge_hash = ? AND user_id = ? AND device_id = ? AND password_hash = ?
       AND used_at IS NULL AND expires_at > ?
       AND EXISTS (
         SELECT 1 FROM users_mb u WHERE u.id = login_device_challenges_mb.user_id
           AND u.status = 'active' AND u.password_hash = login_device_challenges_mb.password_hash
       )
       AND NOT EXISTS (
         SELECT 1 FROM user_devices_mb d JOIN device_bans_mb b ON b.device_row_id = d.id
         WHERE d.device_id = login_device_challenges_mb.device_id AND b.lifted_at IS NULL
       )
     RETURNING challenge_hash`,
  ).bind(Date.parse(now), consumptionId, hash, userId, deviceId, passwordHash, Date.parse(now));
}

export function findLoginDeviceChallenge(db: Database, hash: string) {
  return db.prepare(
    `SELECT challenge_hash, user_id, device_id, password_hash,
       strftime('%Y-%m-%dT%H:%M:%fZ',created_at/1000.0,'unixepoch') AS created_at,
       strftime('%Y-%m-%dT%H:%M:%fZ',expires_at/1000.0,'unixepoch') AS expires_at, used_at, session_snapshot
     FROM login_device_challenges_mb WHERE challenge_hash = ?`,
  ).bind(hash).first<LoginDeviceChallengeRow>();
}

// 与设备绑定一起加入数据库批次；绑定失败时不得签发 Session。
export function sessionInsert(db: Database, id: string, uid: string, deviceId: string, now: string, issue: IssuedTokens) {
  return db.prepare(
    `INSERT INTO user_sessions_mb (id, user_id, device_row_id, access_token_hash, refresh_token_hash,
        created_at, access_expires_at, refresh_expires_at, absolute_expires_at, last_used_at)
     SELECT ?, u.id, d.id, ?, ?, ?, ?, ?, ?, ?
     FROM users_mb u JOIN user_devices_mb d ON d.device_id = ?
     WHERE u.uid = ? AND u.status = 'active' AND changes() > 0
       AND NOT EXISTS (SELECT 1 FROM device_bans_mb WHERE device_row_id = d.id AND lifted_at IS NULL)
     RETURNING user_id`,
  ).bind(id, issue.accessHash, issue.refreshHash, Date.parse(now), Date.parse(issue.accessExpiresAt),
    Date.parse(issue.tokens.refreshExpiresAt), Date.parse(issue.tokens.absoluteExpiresAt), Date.parse(now), deviceId, uid);
}

export function findSession(db: Database, type: "access" | "refresh", hash: string) {
  const column = type === "access" ? "access_token_hash" : "refresh_token_hash";
  return db.prepare(
    `SELECT s.id, s.user_id, s.device_row_id, s.access_expires_at, s.refresh_expires_at,
       s.absolute_expires_at, s.last_used_at, s.revoked_at,
       u.uid, u.status, u.identity_type, u.vip_expires_at, d.device_id,
       d.app_version,
       EXISTS (SELECT 1 FROM device_bans_mb WHERE device_row_id = d.id AND lifted_at IS NULL) AS device_banned
     FROM user_sessions_mb s
     JOIN users_mb u ON u.id = s.user_id
     JOIN user_devices_mb d ON d.id = s.device_row_id
     WHERE s.${column} = ? AND u.email IS NOT NULL AND trim(u.email) <> ''`,
  ).bind(hash).first<SessionRow>();
}

export async function rotateSession(db: Database, id: string, oldHash: string, now: string, issue: IssuedTokens) {
  // The refresh-history trigger records OLD.refresh_token_hash in this same write.
  const rotated = await db.prepare(
    `UPDATE user_sessions_mb SET access_token_hash = ?, refresh_token_hash = ?, access_expires_at = ?,
       refresh_expires_at = ?, last_used_at = ?
     WHERE id = ? AND refresh_token_hash = ? AND revoked_at IS NULL
       AND refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND EXISTS (SELECT 1 FROM users_mb u JOIN user_devices_mb d ON d.id = user_sessions_mb.device_row_id
                   WHERE u.id = user_sessions_mb.user_id
                     AND u.status = 'active'
                     AND NOT EXISTS (SELECT 1 FROM device_bans_mb WHERE device_row_id = d.id AND lifted_at IS NULL))
     RETURNING id`,
  ).bind(issue.accessHash, issue.refreshHash, Date.parse(issue.accessExpiresAt), Date.parse(issue.tokens.refreshExpiresAt),
    Date.parse(now), id, oldHash, now, now).first<string>("id");
  return rotated !== null;
}

export function findRefreshHistory(db: Database, hash: string) {
  return db.prepare("SELECT session_id FROM user_session_refresh_history_mb WHERE token_hash = ?")
    .bind(hash).first<string>("session_id");
}

export function revoke(db: Database, id: string, now: string, reason: string) {
  return db.prepare(
    "UPDATE user_sessions_mb SET revoked_at = ?, revoke_reason = ? WHERE id = ? AND revoked_at IS NULL",
  ).bind(Date.parse(now), reason, id).run();
}

export function touchLastUse(db: Database, id: string, now: string, oldest: string) {
  return db.prepare(
    "UPDATE user_sessions_mb SET last_used_at = ? WHERE id = ? AND last_used_at <= ? AND revoked_at IS NULL",
  ).bind(Date.parse(now), id, Date.parse(oldest)).run();
}

export async function recordRateLimit(db: Database, key: string, start: number, end: number, limit: number) {
  const count = await db.prepare(
    `INSERT INTO api_rate_limits_mb (bucket_key, window_start, hit_count, expires_at) VALUES (?, ?, 1, ?)
     ON CONFLICT(bucket_key, window_start) DO UPDATE SET hit_count = hit_count + 1 WHERE hit_count < ?
     RETURNING hit_count`,
  ).bind(key, start, end, limit).first<number>("hit_count");
  return count !== null;
}

export async function pruneSessions(db: Database, now: number) {
  await db.batch([
    db.prepare("DELETE FROM user_sessions_mb WHERE absolute_expires_at <= ? OR refresh_expires_at <= ?")
      .bind(now, now),
    db.prepare("DELETE FROM login_device_challenges_mb WHERE expires_at <= ?").bind(now),
    db.prepare("DELETE FROM api_rate_limits_mb WHERE expires_at <= ?").bind(now),
  ]);
}
