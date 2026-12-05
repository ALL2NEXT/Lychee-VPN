import type { Database } from "../../../infrastructure/storage/contracts.ts";
import { deviceBindingAllowed, newSessionStatements } from "../../auth/index.ts";
import type { normalizeDeviceProfile } from "../../device/index.ts";

export async function emailExists(db: Database, email: string) {
  return Boolean(await db.prepare("SELECT id FROM users_mb WHERE email = ?").bind(email).first<{ id: number }>());
}

const activeEmailCode = "email = ? AND purpose = 'register' AND code_hash = ? AND expires_at > unixepoch()";

export async function emailCodeAvailable(db: Database, email: string, codeHash: string) {
  return Boolean(await db.prepare(`SELECT 1 FROM auth_email_codes_mb WHERE ${activeEmailCode}`).bind(email, codeHash).first());
}

export async function canRegisterDevice(db: Database, deviceId: string, thumbprint: string) {
  const row = await db.prepare(`SELECT ${deviceBindingAllowed} AS allowed`)
    .bind(deviceId, null, thumbprint, thumbprint, deviceId).first<{ allowed: number }>();
  return row?.allowed === 1;
}

// User creation, code redemption and both device records share one atomic batch.
export async function insertRegistration(
  db: Database,
  input: {
    uid: string;
    nickname: string;
    email: string;
    passwordHash: string;
    now: string;
    registrationIp: string;
    registrationCode: string;
    deviceId: string;
    profile: ReturnType<typeof normalizeDeviceProfile>;
    codeHash: string;
    proof: Parameters<typeof newSessionStatements>[3];
    sessionId: string;
    credentials: Parameters<typeof newSessionStatements>[5];
  },
) {
  const { uid, nickname, email, passwordHash, now, registrationIp, registrationCode, deviceId, profile,
    codeHash, proof, sessionId, credentials } = input;
  const statements = [
    db.prepare(
      `INSERT INTO users_mb (uid, nickname, email, password_hash, identity_type, created_at, registration_ip)
           SELECT ?, ?, ?, ?, 'human', ?, ?
           WHERE (? IS NULL OR EXISTS (
             SELECT 1 FROM registration_codes_mb WHERE code = ? AND use_count < max_uses
           ))
           AND EXISTS (SELECT 1 FROM auth_email_codes_mb WHERE ${activeEmailCode})
           AND ${deviceBindingAllowed}
           AND NOT EXISTS (
             SELECT 1 FROM user_devices_mb d JOIN users_mb u ON u.id = d.user_id
             WHERE d.device_id = ? AND u.status = 'banned'
           )`,
    ).bind(uid, nickname, email, passwordHash, now, registrationIp,
      registrationCode || null, registrationCode || null, email, codeHash,
      deviceId, null, proof.thumbprint, proof.thumbprint, deviceId, deviceId),
  ];
  if (registrationCode) {
    statements.push(db.prepare(
      `INSERT INTO registration_code_usages_mb (registration_code_id, use_number, user_id, uid, used_at)
           SELECT c.id, c.use_count + 1, u.id, u.uid, ?
           FROM registration_codes_mb c JOIN users_mb u ON u.uid = ?
           WHERE c.code = ? AND c.use_count < c.max_uses AND changes() > 0`,
    ).bind(now, uid, registrationCode));
  }
  statements.push(
    db.prepare(
      `INSERT INTO user_devices_mb
             (user_id, device_id, brand, model, android_version, android_sdk, app_version, created_at, last_seen_at)
           SELECT id, ?, ?, ?, ?, ?, ?, ?, ? FROM users_mb WHERE uid = ?
           ON CONFLICT(device_id) DO UPDATE SET
             user_id = excluded.user_id,
             brand = CASE WHEN excluded.brand <> '' THEN excluded.brand ELSE brand END,
             model = CASE WHEN excluded.model <> '' THEN excluded.model ELSE model END,
             android_version = CASE WHEN excluded.android_version <> '' THEN excluded.android_version ELSE android_version END,
             android_sdk = CASE WHEN excluded.android_sdk > 0 THEN excluded.android_sdk ELSE android_sdk END,
             app_version = CASE WHEN excluded.app_version <> '' THEN excluded.app_version ELSE app_version END,
             last_seen_at = excluded.last_seen_at
           WHERE NOT EXISTS (
             SELECT 1 FROM device_bans_mb b
             WHERE b.device_row_id = user_devices_mb.id AND b.lifted_at IS NULL
           )`,
    ).bind(deviceId, profile.brand, profile.model, profile.androidVersion, profile.androidSdk, profile.appVersion, now, now, uid),
    db.prepare(
      `INSERT INTO device_account_links_mb (device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
           SELECT d.id, u.id, u.uid, ?, ? FROM user_devices_mb d
           JOIN users_mb u ON u.id = d.user_id WHERE d.device_id = ? AND u.uid = ?
           ON CONFLICT(device_row_id, user_uid) DO UPDATE SET
             user_id = excluded.user_id, last_bound_at = excluded.last_bound_at`,
    ).bind(now, now, deviceId, uid),
    db.prepare(`INSERT INTO auth_verified_emails_mb (user_id, email, verified_at)
      SELECT id, email, ? FROM users_mb WHERE uid = ?`).bind(credentials.now, uid),
    // The insert above checked expiry atomically. Avoid a second expiry check across a clock tick.
    db.prepare(`DELETE FROM auth_email_codes_mb WHERE email = ? AND purpose = 'register' AND code_hash = ? AND changes() = 1`)
      .bind(email, codeHash),
    ...newSessionStatements(db, deviceId, uid, proof, sessionId, credentials, "register_success"),
  );
  const results = await db.batch(statements);
  return Number(results[0]?.meta?.changes || 0);
}
