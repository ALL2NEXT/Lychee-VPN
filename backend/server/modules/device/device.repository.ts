import type { Database } from "../../infrastructure/storage/contracts.ts";
import { normalizeStoredUid } from "../../shared/identifiers.ts";
import { cleanText } from "../../shared/values.ts";
import { normalizeAndroidSdk, normalizeDeviceId } from "./device.domain.ts";
import type { AccountDeviceRow, DeviceContextRow } from "./device.rows.ts";
import type { AccountDeviceInfo, NormalizedDeviceProfile } from "./device.types.ts";

export async function readDeviceContextFromDb(db: Database, deviceId: string) {
  const row = await db.prepare(
    `SELECT
       d.id AS device_row_id,
       d.device_id,
       d.user_id,
       d.brand,
       d.model,
       d.android_version,
       d.android_sdk,
       d.app_version,
       u.uid,
       u.status AS user_status,
       CASE WHEN u.email IS NOT NULL AND trim(u.email) <> '' THEN 1 ELSE 0 END AS user_registered,
       EXISTS (
         SELECT 1 FROM device_bans_mb b
         WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
       ) AS device_banned,
       COALESCE((
         SELECT b.reason FROM device_bans_mb b
         WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
         ORDER BY b.banned_at DESC LIMIT 1
       ), '') AS block_reason
     FROM user_devices_mb d
     LEFT JOIN users_mb u ON u.id = d.user_id
     WHERE d.device_id = ?`,
  ).bind(deviceId).first<DeviceContextRow>();
  if (!row) return null;
  const userId = Number(row.user_id);
  return {
    deviceRowId: Number(row.device_row_id),
    deviceId: normalizeDeviceId(row.device_id),
    deviceBanned: Number(row.device_banned) === 1,
    blockReason: cleanText(row.block_reason),
    userId: Number.isInteger(userId) && userId > 0 ? userId : 0,
    uid: normalizeStoredUid(row.uid),
    userStatus: cleanText(row.user_status),
    registered: Number(row.user_registered) === 1,
    brand: cleanText(row.brand),
    model: cleanText(row.model),
    androidVersion: cleanText(row.android_version),
    androidSdk: normalizeAndroidSdk(row.android_sdk),
    appVersion: cleanText(row.app_version),
  };
}

export async function readAccountDevices(
  db: Database,
  userId: number,
  currentDeviceId: string,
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
       CASE WHEN d.device_id = ? THEN 1 ELSE 0 END AS is_current_device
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
  ).bind(currentDeviceId, userId).all<AccountDeviceRow>();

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

export function readBindingAccount(db: Database, userId: number) {
  return db.prepare("SELECT uid, status FROM users_mb WHERE id = ?")
    .bind(userId).first<{ uid: string; status: string }>();
}

export async function writeDeviceBinding(
  db: Database, userId: number, deviceId: string, profile: NormalizedDeviceProfile,
  now: string, allowTransfer: boolean,
) {
  const { brand, model, androidVersion, androidSdk, appVersion } = profile;
  const results = await db.batch([
    db.prepare(
      "INSERT INTO user_devices_mb " +
        "(user_id, device_id, brand, model, android_version, android_sdk, app_version, " +
        "created_at, last_seen_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) " +
        "ON CONFLICT(device_id) DO UPDATE SET " +
        "user_id = excluded.user_id, " +
        "brand = CASE WHEN excluded.brand <> '' THEN excluded.brand ELSE brand END, " +
        "model = CASE WHEN excluded.model <> '' THEN excluded.model ELSE model END, " +
        "android_version = CASE WHEN excluded.android_version <> '' " +
          "THEN excluded.android_version ELSE android_version END, " +
        "android_sdk = CASE WHEN excluded.android_sdk > 0 " +
          "THEN excluded.android_sdk ELSE android_sdk END, " +
        "app_version = CASE WHEN excluded.app_version <> '' " +
          "THEN excluded.app_version ELSE app_version END, " +
        "last_seen_at = excluded.last_seen_at " +
        "WHERE (? = 1 OR user_devices_mb.user_id IS NULL OR " +
          "user_devices_mb.user_id = excluded.user_id) " +
        "AND NOT EXISTS (" +
          "SELECT 1 FROM device_bans_mb b " +
          "WHERE b.device_row_id = user_devices_mb.id AND b.lifted_at IS NULL" +
        ")",
    ).bind(
      userId,
      deviceId,
      brand,
      model,
      androidVersion,
      androidSdk,
      appVersion,
      now,
      now,
      allowTransfer ? 1 : 0,
    ),
    db.prepare(
      `INSERT INTO device_account_links_mb
       (device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
       SELECT d.id, u.id, u.uid, ?, ?
       FROM user_devices_mb d JOIN users_mb u ON u.id = d.user_id
       WHERE d.device_id = ? AND u.id = ?
         AND NOT EXISTS (
           SELECT 1 FROM device_bans_mb b
           WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
         )
       ON CONFLICT(device_row_id, user_uid) DO UPDATE SET
         user_id = excluded.user_id,
         last_bound_at = excluded.last_bound_at`,
    ).bind(now, now, deviceId, userId),
  ]);
  return Number(results[0] && results[0].meta && results[0].meta.changes) > 0 &&
    Number(results[1] && results[1].meta && results[1].meta.changes) > 0;
}
