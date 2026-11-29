import type { UserRow } from "../account/account.rows.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { observeRequestUser, readJsonObject } from "../../infrastructure/http/request.ts";
import {
  defaultNickname,
  normalizeAndroidSdk,
  randomPublicUid,
  normalizeAccountId,
  normalizeAccountEmail,
  normalizeAccountPassword,
  hashAccountPassword,
} from "../account/account.domain.ts";
import { normalizeRegistrationCode } from "./registration.domain.ts";
import { normalizeClientIp } from "../../infrastructure/http/client-ip.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { readState } from "../subscription/state.repository.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { readDeviceContextFromDb, syncUserDevice } from "../account/device/device.repository.ts";
import { readUserWithTraffic, publicAccount } from "../account/account.repository.ts";
import { cleanText } from "../../shared/values.ts";

export async function handleRegistration(path: string, request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeAccountId(body && body.deviceId);
  if (!deviceId) return json({ ok: false, error: "invalid_device_id" }, 400);

  if (path === "/api/account/sync" || (!body?.email && !body?.password)) {
    const identity = await syncUserDevice(env, deviceId, body || {});
    if (identity?.userStatus === "banned") return json({ ok: false, error: "account_banned" }, 403);
    if (identity?.deviceBanned) return json({ ok: false, error: "device_banned", deviceBlocked: true }, 403);
    if (!identity || identity.userId <= 0) return json({ ok: false, error: "account_not_found" }, 404);
    const user = await readUserWithTraffic(env, identity.userId);
    if (!user || !cleanText(user.email)) return json({ ok: false, error: "account_not_found" }, 404);
    user.deviceBlocked = identity.deviceBanned;
    observeRequestUser(env, identity);
    return json({ ok: true, account: publicAccount(user), deviceBlocked: identity.deviceBanned });
  }

  const email = normalizeAccountEmail(body?.email);
  const password = normalizeAccountPassword(body?.password);
  const rawCode = cleanText(body?.registrationCode);
  const registrationCode = normalizeRegistrationCode(rawCode);
  if (!email || !password) return json({ ok: false, error: "invalid_registration_credentials" }, 400);
  if (rawCode && !registrationCode) return json({ ok: false, error: "invalid_registration_code" }, 400);

  const db = await ensureUserSchema(env);
  const currentDevice = await readDeviceContextFromDb(db, deviceId);
  if (currentDevice?.userStatus === "banned") return json({ ok: false, error: "account_banned" }, 403);
  if (currentDevice?.deviceBanned) return json({ ok: false, error: "device_banned" }, 403);
  const state = await readState(env);
  if (!state.settings.registrationEnabled) return json({ ok: false, error: "registration_disabled" }, 409);
  if (state.settings.requireAdminRegistrationCode && !registrationCode) {
    return json({ ok: false, error: "registration_code_required" }, 400);
  }
  const emailOwner = await db.prepare("SELECT id FROM users_mb WHERE email = ?")
    .bind(email).first<Pick<UserRow, "id">>();
  if (emailOwner) return json({ ok: false, error: "email_already_bound" }, 409);

  const uid = randomPublicUid();
  const now = beijingTimestamp();
  const passwordHash = await hashAccountPassword(password);
  const registrationIp = normalizeClientIp(request.headers.get("CF-Connecting-IP") || "");
  const statements = [
    db.prepare(
      `INSERT INTO users_mb (uid, nickname, email, password_hash, identity_type, created_at, registration_ip)
           SELECT ?, ?, ?, ?, 'human', ?, ?
           WHERE (? IS NULL OR EXISTS (
             SELECT 1 FROM registration_codes_mb WHERE code = ? AND use_count < max_uses
           ))
           AND NOT EXISTS (
             SELECT 1 FROM user_devices_mb d JOIN device_bans_mb b ON b.device_row_id = d.id
             WHERE d.device_id = ? AND b.lifted_at IS NULL
           )
           AND NOT EXISTS (
             SELECT 1 FROM user_devices_mb d JOIN users_mb u ON u.id = d.user_id
             WHERE d.device_id = ? AND u.status = 'banned'
           )`,
    ).bind(uid, defaultNickname(uid), email, passwordHash, now, registrationIp,
      registrationCode || null, registrationCode || null, deviceId, deviceId),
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
    ).bind(deviceId, cleanText(body?.brand).slice(0, 80), cleanText(body?.model).slice(0, 120),
      cleanText(body?.androidVersion).slice(0, 80), normalizeAndroidSdk(body?.androidSdk),
      cleanText(body?.appVersion).slice(0, 40), now, now, uid),
    db.prepare(
      `INSERT INTO device_account_links_mb (device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
           SELECT d.id, u.id, u.uid, ?, ? FROM user_devices_mb d
           JOIN users_mb u ON u.id = d.user_id WHERE d.device_id = ? AND u.uid = ?
           ON CONFLICT(device_row_id, user_uid) DO UPDATE SET
             user_id = excluded.user_id, last_bound_at = excluded.last_bound_at`,
    ).bind(now, now, deviceId, uid),
  );
  let results;
  try {
    results = await db.batch(statements);
  } catch (error) {
    const existingEmail = await db.prepare("SELECT id FROM users_mb WHERE email = ?")
      .bind(email).first<Pick<UserRow, "id">>();
    if (existingEmail) return json({ ok: false, error: "email_already_bound" }, 409);
    throw error;
  }
  if (Number(results[0]?.meta?.changes || 0) < 1) {
    const latestDevice = await readDeviceContextFromDb(db, deviceId);
    if (latestDevice?.deviceBanned) return json({ ok: false, error: "device_banned" }, 403);
    if (latestDevice?.userStatus === "banned") return json({ ok: false, error: "account_banned" }, 403);
    return json({ ok: false, error: "invalid_registration_code" }, 409);
  }
  const identity = await readDeviceContextFromDb(db, deviceId);
  if (!identity || identity.uid !== uid) throw new Error("account_create_failed");
  observeRequestUser(env, identity);
  return json({ ok: true, account: publicAccount(await readUserWithTraffic(env, identity.userId)) });
}
