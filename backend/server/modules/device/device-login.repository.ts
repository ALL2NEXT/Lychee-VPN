import { isoTime } from "../../shared/time.ts";
import type { Database } from "../../infrastructure/storage/contracts.ts";
import { cleanText } from "../../shared/values.ts";
import { normalizeAndroidSdk, normalizeDeviceId } from "./device.domain.ts";
import type { AccountDeviceInfo } from "./device.types.ts";

interface ActiveDeviceRow {
  id: number;
  device_id: string;
  brand: string | null;
  model: string | null;
  android_version: string | null;
  android_sdk: number | null;
  app_version: string | null;
  login_at: string;
  last_active_at: string;
  last_seen_at: number | null;
  is_current_device: number;
}

export async function readActiveSessionDevices(
  db: Database,
  userId: number,
  currentDeviceRowId: number,
  now: string,
): Promise<AccountDeviceInfo[]> {
  const rows = await db.prepare(
    `SELECT d.id, d.device_id, d.brand, d.model, d.android_version, d.android_sdk, d.app_version,
       strftime('%Y-%m-%dT%H:%M:%fZ', s.created_at/1000.0,'unixepoch') AS login_at,
       strftime('%Y-%m-%dT%H:%M:%fZ', s.last_used_at/1000.0,'unixepoch') AS last_active_at,
       d.last_seen_at,
       CASE WHEN d.id = ? THEN 1 ELSE 0 END AS is_current_device
     FROM user_devices_mb d
     JOIN user_sessions_mb s ON s.device_row_id = d.id
     JOIN users_mb u ON u.id = s.user_id AND u.status = 'active'
       AND s.revoked_at IS NULL
       AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
     WHERE s.user_id = ? AND u.email IS NOT NULL AND trim(u.email) <> ''
       AND NOT EXISTS (
         SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
       )`,
  ).bind(currentDeviceRowId, now, now, userId)
    .all<ActiveDeviceRow>();
  return rows.results.map((row) => ({
    id: Number(row.id),
    deviceId: normalizeDeviceId(row.device_id),
    brand: cleanText(row.brand),
    model: cleanText(row.model),
    androidVersion: cleanText(row.android_version),
    androidSdk: normalizeAndroidSdk(row.android_sdk),
    appVersion: cleanText(row.app_version),
    loginAt: cleanText(row.login_at),
    lastActiveAt: cleanText(row.last_active_at),
    lastSeenAt: isoTime(row.last_seen_at),
    isCurrentDevice: Number(row.is_current_device) === 1,
  }));
}

export async function revokeDeviceSessions(
  db: Database,
  userId: number,
  deviceRowId: number,
  now: string,
  reason: string,
) {
  const result = await db.prepare(
    `UPDATE user_sessions_mb SET revoked_at = CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER), revoke_reason = ?
     WHERE user_id = ? AND device_row_id = ? AND revoked_at IS NULL
       AND refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND EXISTS (SELECT 1 FROM user_devices_mb d WHERE d.id = ?)`,
  ).bind(now, reason, userId, deviceRowId, now, now, deviceRowId).run();
  return Number(result.meta?.changes) || 0;
}

export async function revokeAccountSessions(
  db: Database,
  userId: number,
  now: string,
  reason: string,
) {
  const result = await db.prepare(
    `UPDATE user_sessions_mb SET revoked_at = CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER), revoke_reason = ?
     WHERE user_id = ? AND revoked_at IS NULL
       AND refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND EXISTS (SELECT 1 FROM user_devices_mb d
                   WHERE d.id = user_sessions_mb.device_row_id)` ,
  ).bind(now, reason, userId, now, now).run();
  return Number(result.meta?.changes) || 0;
}
