import type { Database, PreparedStatement } from "../../infrastructure/storage/contracts.ts";
import type { NormalizedDeviceProfile } from "./device.types.ts";
import { loginCapacityAllowsSql } from "./device-login.repository.ts";

export async function readDeviceBindingStatus(db: Database, deviceId: string) {
  const row = await db.prepare(
    `SELECT
       u.status AS user_status,
       EXISTS (
         SELECT 1 FROM device_bans_mb b
         WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
       ) AS device_banned
     FROM user_devices_mb d
     LEFT JOIN users_mb u ON u.id = d.user_id
     WHERE d.device_id = ?`,
  ).bind(deviceId).first<{ user_status: string | null; device_banned: number }>();
  return {
    deviceBanned: row?.device_banned === 1,
    accountBanned: row?.user_status === "banned",
  };
}

export async function writeLoginBinding(
  db: Database, userId: number, deviceId: string, profile: NormalizedDeviceProfile,
  now: string, verifiedPasswordHash: string, sessionInsert: PreparedStatement,
  options: {
    beforeStatements?: PreparedStatement[];
    challengeGuard?: { hash: string; usedAt: string };
  } = {},
) {
  const { brand, model, androidVersion, androidSdk, appVersion } = profile;
  const challengeGuardSql = options.challengeGuard
    ? `AND EXISTS (
         SELECT 1 FROM login_device_challenges_mb c
         WHERE c.challenge_hash = ? AND c.used_at = ? AND c.user_id = users_mb.id AND c.device_id = ?
       )`
    : "";
  const challengeValues = options.challengeGuard
    ? [options.challengeGuard.hash, options.challengeGuard.usedAt, deviceId]
    : [];
  const bindDevice = db.prepare(
    `INSERT INTO user_devices_mb
       (user_id, device_id, brand, model, android_version, android_sdk, app_version, created_at, last_seen_at)
     SELECT id, ?, ?, ?, ?, ?, ?, ?, ? FROM users_mb
     WHERE id = ? AND status = 'active' AND password_hash = ?
       AND NOT EXISTS (
         SELECT 1 FROM user_devices_mb target JOIN device_bans_mb b ON b.device_row_id = target.id
         WHERE target.device_id = ? AND b.lifted_at IS NULL
       )
       AND ${loginCapacityAllowsSql()}
       ${challengeGuardSql}
     ON CONFLICT(device_id) DO UPDATE SET
       user_id = excluded.user_id,
       brand = COALESCE(NULLIF(excluded.brand, ''), brand),
       model = COALESCE(NULLIF(excluded.model, ''), model),
       android_version = COALESCE(NULLIF(excluded.android_version, ''), android_version),
       android_sdk = COALESCE(NULLIF(excluded.android_sdk, 0), android_sdk),
       app_version = COALESCE(NULLIF(excluded.app_version, ''), app_version),
       last_seen_at = excluded.last_seen_at
     WHERE NOT EXISTS (
       SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = user_devices_mb.id AND b.lifted_at IS NULL
     )`,
  ).bind(
    deviceId, brand, model, androidVersion, androidSdk, appVersion, now, now,
    userId, verifiedPasswordHash, deviceId,
    deviceId, now, now, now, now, now,
    ...challengeValues,
  );
  const results = await db.batch<{ user_id: number }>([
    ...(options.beforeStatements || []),
    bindDevice,
    recordDeviceLink(db, userId, deviceId, now),
    sessionInsert,
  ]);
  return results.at(-1)?.results.length === 1;
}

export async function updateBoundDevice(
  db: Database, userId: number, deviceRowId: number, deviceId: string, profile: NormalizedDeviceProfile, now: string,
) {
  const { brand, model, androidVersion, androidSdk, appVersion } = profile;
  const [updated] = await db.batch([
    db.prepare(
      `UPDATE user_devices_mb SET brand = COALESCE(NULLIF(?, ''), brand), model = COALESCE(NULLIF(?, ''), model),
         android_version = COALESCE(NULLIF(?, ''), android_version), android_sdk = COALESCE(NULLIF(?, 0), android_sdk),
         app_version = COALESCE(NULLIF(?, ''), app_version), last_seen_at = ?
       WHERE id = ? AND user_id = ?
         AND EXISTS (SELECT 1 FROM users_mb WHERE id = ? AND status = 'active')
         AND NOT EXISTS (SELECT 1 FROM device_bans_mb WHERE device_row_id = ? AND lifted_at IS NULL)`,
    ).bind(brand, model, androidVersion, androidSdk, appVersion, now, deviceRowId, userId, userId, deviceRowId),
    recordDeviceLink(db, userId, deviceId, now),
  ]);
  return Number(updated.meta?.changes) > 0;
}

function recordDeviceLink(db: Database, userId: number, deviceId: string, now: string) {
  return db.prepare(
    `INSERT INTO device_account_links_mb (device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
     SELECT d.id, u.id, u.uid, ?, ? FROM user_devices_mb d JOIN users_mb u ON u.id = d.user_id
     WHERE d.device_id = ? AND u.id = ? AND changes() > 0
     ON CONFLICT(device_row_id, user_uid) DO UPDATE SET user_id = excluded.user_id, last_bound_at = excluded.last_bound_at`,
  ).bind(now, now, deviceId, userId);
}
