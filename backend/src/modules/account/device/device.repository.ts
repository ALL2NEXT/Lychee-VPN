import type { Env } from "../../../infrastructure/runtime/env.ts";
import type { Database } from "../../../infrastructure/storage/contracts.ts";
import type { DeviceProfile, SubscriptionAccountStatus, UserIdentityType } from "../account.types.ts";
import type { DeviceContextRow, UserRow } from "../account.rows.ts";
import {
  normalizeAccountId,
  normalizeAndroidSdk,
  normalizeStoredUid,
  normalizeUserIdentityType,
} from "../account.domain.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { cleanText } from "../../../shared/values.ts";
import { observeRequestUser } from "../../../infrastructure/http/request.ts";
import { ensureUserSchema } from "../../../infrastructure/storage/user-schema.ts";

export async function resolveDeviceIdentity(env: Env, value: unknown) {
  const context = await readDeviceContext(env, value);
  if (!context || context.deviceBanned || !context.registered || context.userStatus !== "active" || context.userId <= 0) {
    return null;
  }
  observeRequestUser(env, context);
  return context;
}

export async function readDeviceContext(env: Env, value: unknown) {
  const deviceId = normalizeAccountId(value);
  if (!deviceId) return null;
  return readDeviceContextFromDb(await ensureUserSchema(env), deviceId);
}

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
    deviceId: normalizeAccountId(row.device_id),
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

export async function resolveAccountAccess(env: Env, deviceId: string): Promise<{
  accountStatus: SubscriptionAccountStatus;
  identityType: UserIdentityType;
  vipActive: boolean;
  appVersion: string;
  registered: boolean;
  deviceBlocked: boolean;
}> {
  // 未绑定正式账号的设备不能访问订阅，即使数据库中存在不完整的历史记录。
  const identity = await readDeviceContext(env, deviceId);
  if (!identity || !identity.registered || identity.userId <= 0) {
    return {
      accountStatus: "banned",
      identityType: "human",
      vipActive: false,
      appVersion: "",
      registered: false,
      deviceBlocked: Boolean(identity && identity.deviceBanned),
    };
  }
  const db = await ensureUserSchema(env);
  const row = await db.prepare(
    "SELECT status, email, identity_type, vip_expires_at FROM users_mb WHERE id = ?",
  ).bind(identity.userId).first<Pick<UserRow, "status" | "email" | "identity_type" | "vip_expires_at">>();
  if (!row || !cleanText(row.email) || !(row.status === "active" || row.status === "banned")) {
    return {
      accountStatus: "banned",
      identityType: "human",
      vipActive: false,
      appVersion: "",
      registered: false,
      deviceBlocked: identity.deviceBanned,
    };
  }
  observeRequestUser(env, identity);
  return {
    accountStatus: row.status === "banned" ? "banned" : "normal",
    identityType: normalizeUserIdentityType(row.identity_type),
    vipActive: Date.parse(cleanText(row.vip_expires_at)) > Date.now(),
    appVersion: cleanText(identity.appVersion),
    registered: true,
    deviceBlocked: identity.deviceBanned,
  };
}

export async function attachDeviceToUser(db: Database, userId: number, deviceId: string, profile: DeviceProfile, allowTransfer = false) {
  const brand = cleanText(profile && profile.brand).slice(0, 80);
  const model = cleanText(profile && profile.model).slice(0, 120);
  const androidVersion = cleanText(profile && profile.androidVersion).slice(0, 80);
  const androidSdk = normalizeAndroidSdk(profile && profile.androidSdk);
  const appVersion = cleanText(profile && profile.appVersion).slice(0, 40);
  const now = beijingTimestamp();
  const existing = await readDeviceContextFromDb(db, deviceId);
  if (existing && existing.deviceBanned) return false;
  const user = await db.prepare(
    "SELECT uid, status FROM users_mb WHERE id = ?",
  ).bind(userId).first<Pick<UserRow, "uid" | "status">>();
  if (!user || cleanText(user.status) !== "active") return false;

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

export async function syncUserDevice(
  env: Env,
  deviceId: string,
  profile: DeviceProfile,
) {
  const db = await ensureUserSchema(env);
  const existing = await readDeviceContextFromDb(db, deviceId);
  if (existing && (existing.deviceBanned || existing.userStatus === "banned")) {
    return existing;
  }
  if (existing && existing.userId > 0) {
    if (!existing.registered) return null;
    await attachDeviceToUser(db, existing.userId, deviceId, profile, false);
    return readDeviceContextFromDb(db, deviceId);
  }

  return null;
}
