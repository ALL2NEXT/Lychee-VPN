import type { Database } from "../../infrastructure/storage/contracts.ts";
import { normalizeDeviceProfile, type DeviceProfile } from "../device/index.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import type { DeviceKey } from "./auth-crypto.ts";
import type { Credentials } from "./session.repository.ts";

// Same-account password recovery can replace a lost key. A transfer to a different
// account requires the current device key. One key cannot claim several device IDs.
export const deviceBindingAllowed = `NOT EXISTS (
  SELECT 1 FROM user_devices_mb d LEFT JOIN auth_device_keys_mb k ON k.device_row_id = d.id
   WHERE d.device_id = ? AND (
     EXISTS (SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = d.id AND b.lifted_at IS NULL)
     OR (d.user_id IS NOT ? AND k.thumbprint IS NOT ? AND (d.user_id IS NOT NULL OR k.thumbprint IS NOT NULL))
   )
) AND NOT EXISTS (
  SELECT 1 FROM auth_device_keys_mb k JOIN user_devices_mb d ON k.device_row_id = d.id
   WHERE k.thumbprint = ? AND d.device_id <> ?
)`;

const deviceSlotsAvailable = `(
  SELECT count(DISTINCT s.device_row_id) FROM user_sessions_mb s JOIN user_devices_mb d ON d.id = s.device_row_id
  WHERE s.user_id = u.id AND d.user_id = u.id AND d.device_id <> ? AND s.revoked_at IS NULL
    AND s.refresh_expires_at > ? AND s.absolute_expires_at > ?
) < ?`;

export function readEnrollmentDevice(db: Database, deviceId: string, userId: number, key: DeviceKey, maximum: number) {
  const now = new Date().toISOString();
  return db.prepare(`SELECT
    ${deviceBindingAllowed} AS binding_allowed, ${deviceSlotsAvailable} AS slot_available,
    EXISTS (
      SELECT 1 FROM user_devices_mb d JOIN device_bans_mb b ON b.device_row_id = d.id
      WHERE d.device_id = ? AND b.lifted_at IS NULL
    ) AS device_banned
    FROM users_mb u WHERE u.id = ?`)
    .bind(deviceId, userId, key.thumbprint, key.thumbprint, deviceId, deviceId, now, now, maximum, deviceId, userId)
    .first<{ binding_allowed: number; slot_available: number; device_banned: number }>();
}

export function newSessionStatements(
  db: Database, deviceId: string, uid: string, proof: DeviceKey,
  sessionId: string, credentials: Credentials, event: "login_success" | "register_success",
) {
  const { accessHash, refreshHash, tokens, now } = credentials;
  return [
    db.prepare(`INSERT INTO auth_device_keys_mb (device_row_id, thumbprint, public_jwk, bound_at)
      SELECT d.id, ?, ?, ? FROM user_devices_mb d JOIN users_mb u ON u.id = d.user_id
      WHERE d.device_id = ? AND u.uid = ? AND changes() = 1
      ON CONFLICT(device_row_id) DO UPDATE SET
        thumbprint = excluded.thumbprint, public_jwk = excluded.public_jwk,
        bound_at = CASE WHEN thumbprint <> excluded.thumbprint THEN excluded.bound_at ELSE bound_at END`)
      .bind(proof.thumbprint, JSON.stringify(proof.jwk), now, deviceId, uid),
    db.prepare(`INSERT INTO user_sessions_mb (id, user_id, device_row_id, access_token_hash, refresh_token_hash,
        created_at, access_expires_at, refresh_expires_at, absolute_expires_at, last_used_at)
      SELECT ?, u.id, d.id, ?, ?, ?, ?, ?, ?, ? FROM user_devices_mb d JOIN users_mb u ON u.id = d.user_id
      WHERE d.device_id = ? AND u.uid = ? AND changes() = 1`)
      .bind(sessionId, accessHash, refreshHash, now, tokens.accessExpiresAt, tokens.refreshExpiresAt,
        tokens.absoluteExpiresAt, now, deviceId, uid),
    db.prepare(`UPDATE user_sessions_mb SET revoked_at = ?, revoke_reason = 'session_replaced'
      WHERE revoked_at IS NULL AND id <> ? AND device_row_id = (SELECT device_row_id FROM user_sessions_mb WHERE id = ?)`)
      .bind(now, sessionId, sessionId),
    db.prepare(`INSERT INTO auth_events_mb (user_id, device_id, session_id, event, occurred_at)
      SELECT user_id, ?, id, ?, ? FROM user_sessions_mb WHERE id = ?`)
      .bind(deviceId, event, now, sessionId),
  ];
}

export async function issueLoginSession(db: Database, input: {
  uid: string; userId: number; deviceId: string; storedHash: string; upgradedHash?: string;
  profile: DeviceProfile; proof: DeviceKey; sessionId: string; credentials: Credentials; maxDevices: number;
}) {
  const { uid, userId, deviceId, storedHash, upgradedHash, proof, sessionId, credentials, maxDevices } = input;
  const { brand, model, androidVersion, androidSdk, appVersion } = normalizeDeviceProfile(input.profile);
  const seenAt = beijingTimestamp();
  const statements = [
    db.prepare(`INSERT INTO user_devices_mb (user_id, device_id, brand, model, android_version, android_sdk,
        app_version, created_at, last_seen_at)
      SELECT u.id, ?, ?, ?, ?, ?, ?, ?, ? FROM users_mb u
      WHERE u.id = ? AND u.status = 'active' AND u.password_hash = ?
        AND ${deviceBindingAllowed} AND ${deviceSlotsAvailable}
      ON CONFLICT(device_id) DO UPDATE SET user_id = excluded.user_id,
        brand = COALESCE(NULLIF(excluded.brand, ''), brand), model = COALESCE(NULLIF(excluded.model, ''), model),
        android_version = COALESCE(NULLIF(excluded.android_version, ''), android_version),
        android_sdk = COALESCE(NULLIF(excluded.android_sdk, 0), android_sdk),
        app_version = COALESCE(NULLIF(excluded.app_version, ''), app_version), last_seen_at = excluded.last_seen_at`)
      .bind(deviceId, brand, model, androidVersion, androidSdk, appVersion, seenAt, seenAt,
        userId, storedHash, deviceId, userId, proof.thumbprint, proof.thumbprint, deviceId,
        deviceId, credentials.now, credentials.now, maxDevices),
    db.prepare(`INSERT INTO device_account_links_mb (device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
      SELECT d.id, d.user_id, ?, ?, ? FROM user_devices_mb d WHERE d.device_id = ? AND d.user_id = ? AND changes() = 1
      ON CONFLICT(device_row_id, user_uid) DO UPDATE SET user_id = excluded.user_id, last_bound_at = excluded.last_bound_at`)
      .bind(uid, seenAt, seenAt, deviceId, userId),
  ];
  if (upgradedHash) {
    statements.push(db.prepare(`UPDATE users_mb SET password_hash = ?
      WHERE id = ? AND password_hash = ? AND changes() = 1`).bind(upgradedHash, userId, storedHash));
  }
  const results = await db.batch([
    ...statements,
    ...newSessionStatements(db, deviceId, uid, proof, sessionId, credentials, "login_success"),
  ]);
  return results[statements.length + 1]?.meta?.changes === 1;
}
