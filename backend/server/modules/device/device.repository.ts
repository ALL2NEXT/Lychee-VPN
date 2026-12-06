import type { Database, PreparedStatement } from "../../infrastructure/storage/contracts.ts";
import { cleanText } from "../../shared/values.ts";
import { normalizeAndroidSdk } from "./device.domain.ts";
import type { AccountDeviceRow } from "./device.rows.ts";
import type { AccountDeviceInfo, NormalizedDeviceProfile } from "./device.types.ts";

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

export async function readAccountDevices(
  db: Database,
  userId: number,
  currentDeviceRowId: number,
): Promise<AccountDeviceInfo[]> {
  const result = await db.prepare(
    `SELECT
       d.id,
       d.brand,
       d.model,
       d.android_version,
       d.android_sdk,
       d.app_version,
       d.last_seen_at,
       CASE WHEN d.id = ? THEN 1 ELSE 0 END AS is_current_device
     FROM user_devices_mb d
     JOIN users_mb u ON u.id = d.user_id
     WHERE d.user_id = ?
       AND u.status = 'active'
       AND u.email IS NOT NULL AND trim(u.email) <> ''
       AND NOT EXISTS (
         SELECT 1 FROM device_bans_mb b
         WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
       )
     ORDER BY is_current_device DESC, d.last_seen_at DESC, d.id DESC`,
  ).bind(currentDeviceRowId, userId).all<AccountDeviceRow>();

  return result.results.map((row) => ({
    id: Number(row.id),
    brand: cleanText(row.brand),
    model: cleanText(row.model),
    androidVersion: cleanText(row.android_version),
    androidSdk: normalizeAndroidSdk(row.android_sdk),
    appVersion: cleanText(row.app_version),
    lastSeenAt: cleanText(row.last_seen_at),
    isCurrentDevice: Number(row.is_current_device) === 1,
  }));
}

export async function writeLoginBinding(
  db: Database, userId: number, deviceId: string, profile: NormalizedDeviceProfile,
  now: string, verifiedPasswordHash: string, sessionInsert: PreparedStatement,
) {
  const { brand, model, androidVersion, androidSdk, appVersion } = profile;
  const [, , issued] = await db.batch<{ user_id: number }>([
    db.prepare(
      `INSERT INTO user_devices_mb
       (user_id, device_id, brand, model, android_version, android_sdk, app_version, created_at, last_seen_at)
       SELECT id, ?, ?, ?, ?, ?, ?, ?, ? FROM users_mb WHERE id = ? AND status = 'active' AND password_hash = ?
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
    ).bind(deviceId, brand, model, androidVersion, androidSdk, appVersion, now, now, userId, verifiedPasswordHash),
    recordDeviceLink(db, userId, deviceId, now),
    sessionInsert,
  ]);
  return issued.results.length === 1;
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
