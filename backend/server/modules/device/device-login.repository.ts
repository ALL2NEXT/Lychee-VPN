import { isoTime } from "../../shared/time.ts";
import type { Database, PreparedStatement } from "../../infrastructure/storage/contracts.ts";
import { cleanText } from "../../shared/values.ts";
import { normalizeAndroidSdk, normalizeDeviceId } from "./device.domain.ts";
import type { AccountDeviceInfo, DeviceLoginPolicy, DeviceLoginQuota } from "./device.types.ts";

interface DeviceLoginPolicyRow {
  enabled: number;
  standard_max_devices: number;
  vip_max_devices: number;
  updated_at: number;
}

interface DeviceLoginQuotaRow extends DeviceLoginPolicyRow {
  user_max_devices: number | null;
  vip_expires_at: number | null;
  current_devices: number;
  target_has_session: number;
}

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

const ACTIVE_DEVICE_COUNT_SQL = `
  SELECT COUNT(DISTINCT s.device_row_id)
  FROM user_sessions_mb s
  JOIN user_devices_mb d ON d.id = s.device_row_id
  WHERE s.user_id = u.id
    AND s.revoked_at IS NULL
    AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
    AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
    AND NOT EXISTS (
      SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
    )`;

const EFFECTIVE_LIMIT_SQL = `CASE
  WHEN p.enabled = 0 THEN NULL
  WHEN o.max_devices IS NOT NULL THEN o.max_devices
  WHEN u.vip_expires_at IS NOT NULL AND u.vip_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
    THEN p.vip_max_devices
  ELSE p.standard_max_devices
END`;

export async function readDeviceLoginPolicy(db: Database): Promise<DeviceLoginPolicy> {
  const row = await db.prepare(
    `SELECT enabled, standard_max_devices, vip_max_devices, device_updated_at AS updated_at
     FROM app_settings_mb WHERE id = 1`,
  ).first<DeviceLoginPolicyRow>();
  if (!row) throw new Error("device_login_policy_missing");
  return {
    enabled: Number(row.enabled) === 1,
    standardMaxDevices: Number(row.standard_max_devices),
    vipMaxDevices: Number(row.vip_max_devices),
  };
}

export async function writeDeviceLoginPolicy(db: Database, policy: DeviceLoginPolicy, now: string) {
  const result = await db.prepare(
    `UPDATE app_settings_mb SET enabled = ?, standard_max_devices = ?, vip_max_devices = ?, device_updated_at = ?
     WHERE id = 1`,
  ).bind(policy.enabled, policy.standardMaxDevices, policy.vipMaxDevices, Date.parse(now)).run();
  return Number(result.meta?.changes) === 1;
}

export async function writeUserDeviceLimitOverride(
  db: Database,
  userId: number,
  maxDevices: number | null,
  now: string,
) {
  if (maxDevices === null) {
    return db.prepare("DELETE FROM user_device_login_limits_mb WHERE user_id = ?").bind(userId).run();
  }
  return db.prepare(
    `INSERT INTO user_device_login_limits_mb (user_id, max_devices, updated_at)
     SELECT id, ?, ? FROM users_mb WHERE id = ?
     ON CONFLICT(user_id) DO UPDATE SET max_devices = excluded.max_devices, updated_at = excluded.updated_at`,
  ).bind(maxDevices, now, userId).run();
}

export async function readUserDeviceLimitOverride(db: Database, userId: number) {
  const row = await db.prepare(
    "SELECT max_devices FROM user_device_login_limits_mb WHERE user_id = ?",
  ).bind(userId).first<{ max_devices: number }>();
  return row ? Number(row.max_devices) : null;
}

export async function readDeviceLoginQuota(
  db: Database,
  userId: number,
  targetDeviceId: string,
  now: string,
): Promise<DeviceLoginQuota> {
  const row = await db.prepare(
    `SELECT p.enabled, p.standard_max_devices, p.vip_max_devices, p.device_updated_at AS updated_at,
       o.max_devices AS user_max_devices, u.vip_expires_at,
       (${ACTIVE_DEVICE_COUNT_SQL}) AS current_devices,
       CASE WHEN ? <> '' AND EXISTS (
         SELECT 1 FROM user_devices_mb target
         JOIN user_sessions_mb target_session ON target_session.device_row_id = target.id
         WHERE target.device_id = ? AND target_session.user_id = u.id
           AND target_session.revoked_at IS NULL
           AND target_session.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
           AND target_session.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
           AND NOT EXISTS (
             SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = target.id AND b.lifted_at IS NULL
           )
       ) THEN 1 ELSE 0 END AS target_has_session
     FROM users_mb u
     JOIN app_settings_mb p ON p.id = 1
     LEFT JOIN user_device_login_limits_mb o ON o.user_id = u.id
     WHERE u.id = ?`,
  ).bind(now, now, targetDeviceId, targetDeviceId, now, now, userId)
    .first<DeviceLoginQuotaRow>();
  if (!row) throw new Error("account_not_found");
  const enabled = Number(row.enabled) === 1;
  const override = row.user_max_devices === null ? null : Number(row.user_max_devices);
  const vipActive = row.vip_expires_at !== null && row.vip_expires_at > Date.parse(now);
  const maxDevices = !enabled
    ? null
    : override ?? (vipActive ? Number(row.vip_max_devices) : Number(row.standard_max_devices));
  const currentDevices = Math.max(0, Number(row.current_devices) || 0);
  const targetHasSession = Number(row.target_has_session) === 1;
  return {
    enabled,
    currentDevices,
    maxDevices,
    requiredSignOutCount: maxDevices === null || targetHasSession
      ? 0
      : Math.max(0, currentDevices + 1 - maxDevices),
  };
}

export async function readActiveSessionDevices(
  db: Database,
  userId: number,
  currentDeviceRowId: number,
  now: string,
  excludedDeviceId = "",
): Promise<AccountDeviceInfo[]> {
  const excludedClause = excludedDeviceId ? "AND d.device_id <> ?" : "";
  const rows = await db.prepare(
    `SELECT d.id, d.device_id, d.brand, d.model, d.android_version, d.android_sdk, d.app_version,
       strftime('%Y-%m-%dT%H:%M:%fZ', MAX(s.created_at)/1000.0,'unixepoch') AS login_at,
       strftime('%Y-%m-%dT%H:%M:%fZ', MAX(s.last_used_at)/1000.0,'unixepoch') AS last_active_at,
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
       ) ${excludedClause}
     GROUP BY d.id
     ORDER BY is_current_device DESC, last_active_at DESC, d.id DESC`,
  ).bind(currentDeviceRowId, now, now, userId, ...(excludedDeviceId ? [excludedDeviceId] : []))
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
  reason = "remote_logout",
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

export async function revokeOtherDeviceSessions(
  db: Database,
  userId: number,
  currentDeviceRowId: number,
  now: string,
  reason = "remote_logout",
) {
  const result = await db.prepare(
    `UPDATE user_sessions_mb SET revoked_at = CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER), revoke_reason = ?
     WHERE user_id = ? AND device_row_id <> ? AND revoked_at IS NULL
       AND refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND EXISTS (SELECT 1 FROM user_devices_mb d
                   WHERE d.id = user_sessions_mb.device_row_id)` ,
  ).bind(now, reason, userId, currentDeviceRowId, now, now).run();
  return Number(result.meta?.changes) || 0;
}

export function consumeLoginDeviceChallenge(
  db: Database,
  input: {
    challengeHash: string;
    userId: number;
    deviceId: string;
    passwordHash: string;
    selectedDeviceRowIds: number[];
    now: string;
    consumptionId: string;
  },
): PreparedStatement {
  const selected = JSON.stringify(input.selectedDeviceRowIds);
  return db.prepare(
    `UPDATE login_device_challenges_mb SET used_at = ?, consumption_id = ?
     WHERE challenge_hash = ? AND user_id = ? AND device_id = ? AND password_hash = ?
       AND used_at IS NULL AND expires_at > ?
       AND EXISTS (
         SELECT 1 FROM users_mb u WHERE u.id = login_device_challenges_mb.user_id
           AND u.status = 'active' AND u.password_hash = login_device_challenges_mb.password_hash
       )
       AND NOT EXISTS (
         SELECT 1 FROM user_devices_mb target JOIN device_bans_mb b ON b.device_row_id = target.id
         WHERE target.device_id = login_device_challenges_mb.device_id AND b.lifted_at IS NULL
       )
       AND (
         SELECT COUNT(DISTINCT d.id)
         FROM json_each(?) chosen
         JOIN user_devices_mb d ON d.id = CAST(chosen.value AS INTEGER)
         JOIN user_sessions_mb s ON s.device_row_id = d.id AND s.user_id = login_device_challenges_mb.user_id
         JOIN json_each(login_device_challenges_mb.session_snapshot) snapshot
           ON CAST(json_extract(snapshot.value, '$.deviceRowId') AS INTEGER) = d.id
           AND json_extract(snapshot.value, '$.sessionId') = s.id
         WHERE s.user_id = login_device_challenges_mb.user_id
           AND d.device_id <> login_device_challenges_mb.device_id
           AND s.revoked_at IS NULL
           AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
           AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
           AND NOT EXISTS (
             SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
           )
       ) = json_array_length(?)
       AND (
         EXISTS (SELECT 1 FROM app_settings_mb WHERE id = 1 AND enabled = 0)
         OR EXISTS (
           SELECT 1 FROM user_devices_mb target
           JOIN user_sessions_mb s ON s.device_row_id = target.id AND s.user_id = login_device_challenges_mb.user_id
           WHERE target.device_id = login_device_challenges_mb.device_id
             AND s.revoked_at IS NULL
             AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
             AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
             AND NOT EXISTS (
               SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = target.id AND b.lifted_at IS NULL
             )
         )
         OR (
           (
             SELECT COUNT(DISTINCT s.device_row_id)
             FROM user_sessions_mb s JOIN user_devices_mb d ON d.id = s.device_row_id
             WHERE s.user_id = login_device_challenges_mb.user_id
               AND s.revoked_at IS NULL
               AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
               AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
               AND NOT EXISTS (
                 SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
               )
           ) - (
             SELECT COUNT(DISTINCT d.id)
             FROM json_each(?) chosen
             JOIN user_devices_mb d ON d.id = CAST(chosen.value AS INTEGER)
             JOIN user_sessions_mb s ON s.device_row_id = d.id AND s.user_id = login_device_challenges_mb.user_id
             JOIN json_each(login_device_challenges_mb.session_snapshot) snapshot
               ON CAST(json_extract(snapshot.value, '$.deviceRowId') AS INTEGER) = d.id
               AND json_extract(snapshot.value, '$.sessionId') = s.id
             WHERE s.user_id = login_device_challenges_mb.user_id
               AND d.device_id <> login_device_challenges_mb.device_id
               AND s.revoked_at IS NULL
               AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
               AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
               AND NOT EXISTS (
                 SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
               )
           ) + 1 <= (
             SELECT CASE
               WHEN p.enabled = 0 THEN NULL
               WHEN o.max_devices IS NOT NULL THEN o.max_devices
               WHEN u.vip_expires_at IS NOT NULL AND u.vip_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
                 THEN p.vip_max_devices
               ELSE p.standard_max_devices
             END
             FROM users_mb u JOIN app_settings_mb p ON p.id = 1
             LEFT JOIN user_device_login_limits_mb o ON o.user_id = u.id
             WHERE u.id = login_device_challenges_mb.user_id
           )
         )
       )
     RETURNING challenge_hash`,
  ).bind(
    Date.parse(input.now), input.consumptionId, input.challengeHash, input.userId, input.deviceId, input.passwordHash, Date.parse(input.now),
    selected, input.now, input.now, selected,
    input.now, input.now, input.now, input.now, selected, input.now, input.now, input.now,
  );
}

export function revokeSelectedChallengeDevices(
  db: Database,
  input: { userId: number; selectedDeviceRowIds: number[]; challengeHash: string; now: string; consumptionId: string },
): PreparedStatement {
  return db.prepare(
    `UPDATE user_sessions_mb SET revoked_at = CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER), revoke_reason = 'device_limit_replaced'
     WHERE user_id = ? AND revoked_at IS NULL
       AND device_row_id IN (SELECT CAST(value AS INTEGER) FROM json_each(?))
       AND refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
       AND changes() > 0
       AND EXISTS (
         SELECT 1 FROM login_device_challenges_mb c
         WHERE c.challenge_hash = ? AND c.user_id = ? AND c.consumption_id = ?
           AND EXISTS (
             SELECT 1 FROM json_each(c.session_snapshot) snapshot
             WHERE CAST(json_extract(snapshot.value, '$.deviceRowId') AS INTEGER) = user_sessions_mb.device_row_id
               AND json_extract(snapshot.value, '$.sessionId') = user_sessions_mb.id
           )
       )`,
  ).bind(input.now, input.userId, JSON.stringify(input.selectedDeviceRowIds), input.now, input.now,
    input.challengeHash, input.userId, input.consumptionId);
}

export function loginCapacityAllowsSql() {
  return `(
    EXISTS (SELECT 1 FROM app_settings_mb p WHERE p.id = 1 AND p.enabled = 0)
    OR EXISTS (
      SELECT 1 FROM user_devices_mb target
      JOIN user_sessions_mb s ON s.device_row_id = target.id AND s.user_id = users_mb.id
      WHERE target.device_id = ?
        AND s.revoked_at IS NULL
        AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
        AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
        AND NOT EXISTS (
          SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = target.id AND b.lifted_at IS NULL
        )
    )
    OR (
      SELECT COUNT(DISTINCT s.device_row_id)
      FROM user_sessions_mb s JOIN user_devices_mb d ON d.id = s.device_row_id
      WHERE s.user_id = users_mb.id
        AND s.revoked_at IS NULL
        AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
        AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
        AND NOT EXISTS (
          SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
        )
    ) < (
      SELECT CASE
        WHEN p.enabled = 0 THEN NULL
        WHEN o.max_devices IS NOT NULL THEN o.max_devices
        WHEN users_mb.vip_expires_at IS NOT NULL AND users_mb.vip_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
          THEN p.vip_max_devices
        ELSE p.standard_max_devices
      END
      FROM app_settings_mb p
      LEFT JOIN user_device_login_limits_mb o ON o.user_id = users_mb.id
      WHERE p.id = 1
    )
  )`;
}

export function mapDeviceLoginPolicy(policy: DeviceLoginPolicy) {
  return {
    enabled: policy.enabled,
    standardMaxDevices: policy.standardMaxDevices,
    vipMaxDevices: policy.vipMaxDevices,
  };
}

export function quotaForAdmin(quota: DeviceLoginQuota) {
  return {
    enabled: quota.enabled,
    currentDevices: quota.currentDevices,
    maxDevices: quota.maxDevices,
  };
}
