import { normalizeAndroidSdk } from "../../device/index.ts";
import { normalizeStoredUid, normalizeUid } from "../../../shared/identifiers.ts";
import type { Database } from "../../../infrastructure/storage/contracts.ts";
import type { Env } from "../../../infrastructure/runtime/env.ts";
import type { AccountType, PublicAccount, User } from "../types/account.types.ts";
import type { AccountRow, TrafficFields, UserRow } from "./account.rows.ts";
import {
  describeAccountIdentity,
  isFormalAccount,
  normalizeUserIdentityType,
  normalizeUserReference,
} from "../domain/account.domain.ts";
import { bytesToMegabytes } from "../../../shared/traffic-bytes.ts";
import { isoTime, usagePeriodKeys } from "../../../shared/time.ts";
import { cleanText } from "../../../shared/values.ts";
import { usersDb } from "../../../infrastructure/storage/user-schema.ts";

const ACCOUNT_DEVICE_ROW_ID_SQL = `COALESCE(
  (SELECT s.device_row_id FROM user_sessions_mb s
   WHERE s.user_id = u.id AND s.revoked_at IS NULL
     AND s.refresh_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
     AND s.absolute_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
   ORDER BY s.last_used_at DESC, s.id DESC LIMIT 1),
  (SELECT l.device_row_id FROM device_history l
   WHERE l.user_id = u.id ORDER BY l.last_bound_at DESC, l.device_row_id DESC LIMIT 1)
)`;

export async function resolveUserIdentity(env: Env, reference: unknown) {
  const normalized = normalizeUserReference(reference);
  if (!normalized) return null;
  const db = usersDb(env);
  let row = null;
  if (normalizeUid(normalized)) {
    row = await db.prepare("SELECT id AS user_id, uid FROM users_mb WHERE uid = ?")
      .bind(normalized).first<{ user_id: number; uid: string }>();
  } else {
    row = await db.prepare(
      `SELECT u.id AS user_id, u.uid FROM user_sessions_mb s
       JOIN users_mb u ON u.id = s.user_id
       JOIN user_devices_mb d ON d.id = s.device_row_id
       WHERE d.device_id = ? AND s.revoked_at IS NULL
         AND s.access_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
       ORDER BY s.last_used_at DESC, s.id DESC LIMIT 1`,
    ).bind(normalized).first<{ user_id: number; uid: string }>();
    if (!row) {
      row = await db.prepare(
        `SELECT u.id AS user_id, u.uid FROM device_history l
         JOIN users_mb u ON u.id = l.user_id AND u.uid = l.user_uid
         JOIN user_devices_mb d ON d.id = l.device_row_id
         WHERE d.device_id = ? ORDER BY l.last_bound_at DESC, l.device_row_id DESC LIMIT 1`,
      ).bind(normalized).first<{ user_id: number; uid: string }>();
    }
  }
  return row
    ? { userId: Number(row.user_id), uid: normalizeStoredUid(row.uid) }
    : null;
}

export async function readUser(env: Env, userId: number) {
  const db = usersDb(env);
  const normalizedUserId = Number(userId);
  if (!Number.isInteger(normalizedUserId) || normalizedUserId <= 0) return null;
  const row = await db.prepare(
    `SELECT u.*, d.brand AS device_brand, d.model AS device_model,
       d.android_version AS device_android_version, d.android_sdk AS device_android_sdk,
       d.app_version AS device_app_version
     FROM users_mb u LEFT JOIN user_devices_mb d ON d.id = ${ACCOUNT_DEVICE_ROW_ID_SQL}
     WHERE u.id = ?`,
  ).bind(normalizedUserId).first<UserRow>();
  return row ? rowToUser(row) : null;
}

export async function readUserWithTraffic(env: Env, userId: number, now = new Date()) {
  const db = usersDb(env);
  const normalizedUserId = Number(userId);
  if (!Number.isInteger(normalizedUserId) || normalizedUserId <= 0) return null;
  const { day, month } = usagePeriodKeys(now);
  const row = await db.prepare(
    `SELECT
       u.*,
       d.brand AS device_brand,
       d.model AS device_model,
       d.android_version AS device_android_version,
       d.android_sdk AS device_android_sdk,
       d.app_version AS device_app_version,
       COALESCE(SUM(CASE WHEN r.usage_day = ? THEN r.upload_bytes ELSE 0 END), 0)
         AS today_upload_bytes,
       COALESCE(SUM(CASE WHEN r.usage_day = ? THEN r.download_bytes ELSE 0 END), 0)
         AS today_download_bytes,
       COALESCE(SUM(CASE WHEN substr(r.usage_day, 1, 7) = ? THEN r.upload_bytes ELSE 0 END), 0)
         AS month_upload_bytes,
       COALESCE(SUM(CASE WHEN substr(r.usage_day, 1, 7) = ? THEN r.download_bytes ELSE 0 END), 0)
         AS month_download_bytes,
       COALESCE(SUM(r.upload_bytes), 0) AS total_upload_bytes,
       COALESCE(SUM(r.download_bytes), 0) AS total_download_bytes,
       MAX(r.reported_at) AS last_report_at
     FROM users_mb u
     LEFT JOIN user_devices_mb d ON d.id = ${ACCOUNT_DEVICE_ROW_ID_SQL}
     LEFT JOIN user_usage_mb r ON r.user_id = u.id
     WHERE u.id = ?
     GROUP BY u.id`,
  ).bind(day, day, month, month, normalizedUserId).first<UserRow>();
  if (!row) return null;
  return {
    ...rowToUser(row),
    traffic: accountTrafficFromRow(row),
  };
}

function accountTrafficFromRow(row: Partial<TrafficFields>) {
  const period = (uploadValue: unknown, downloadValue: unknown) => {
    const uploadBytes = safeTrafficBytes(uploadValue);
    const downloadBytes = safeTrafficBytes(downloadValue);
    return {
      uploadBytes,
      downloadBytes,
      totalBytes: safeTrafficBytes(uploadBytes + downloadBytes),
    };
  };
  return {
    today: period(row.today_upload_bytes, row.today_download_bytes),
    month: period(row.month_upload_bytes, row.month_download_bytes),
    total: period(row.total_upload_bytes, row.total_download_bytes),
    lastReportAt: isoTime(row.last_report_at) || null,
  };
}

function safeTrafficBytes(value: unknown) {
  const bytes = Number(value);
  if (!Number.isFinite(bytes) || bytes <= 0) return 0;
  return Math.min(Math.round(bytes), Number.MAX_SAFE_INTEGER);
}

function rowToUser(row: AccountRow): User {
  return {
    ...describeAccountIdentity(row),
    brand: cleanText(row.device_brand ?? row.brand),
    model: cleanText(row.device_model ?? row.model),
    androidVersion: cleanText(row.device_android_version ?? row.android_version),
    androidSdk: normalizeAndroidSdk(row.device_android_sdk ?? row.android_sdk),
    appVersion: cleanText(row.device_app_version ?? row.app_version),
    createdAt: isoTime(row.created_at),
    vipExpiresAt: isoTime(row.vip_expires_at) || null,
    vipActive: (row.vip_expires_at ?? 0) > Date.now(),
  };
}

export function publicAccount(user: User | null): PublicAccount {
  if (!user) throw new Error("account_not_found");
  if (!isFormalAccount(user)) throw new Error("account_not_found");
  const accountType: AccountType = user.accountType === "banned" || user.deviceBlocked
    ? "banned" : "formal";
  const account: PublicAccount = {
    uid: user.uid,
    nickname: user.nickname,
    accountType,
    email: cleanText(user.email),
    brand: user.brand,
    model: user.model,
    androidVersion: user.androidVersion,
    androidSdk: normalizeAndroidSdk(user.androidSdk),
    appVersion: user.appVersion,
    deviceBlocked: Boolean(user.deviceBlocked),
    vipActive: user.vipActive,
    vipExpiresAt: user.vipExpiresAt,
  };
  if (user.traffic) account.traffic = user.traffic;
  return account;
}

export function publicAdminUser(row: UserRow) {
  const todayUpload = bytesToMegabytes(row.today_upload_bytes);
  const todayDownload = bytesToMegabytes(row.today_download_bytes);
  const monthUpload = bytesToMegabytes(row.month_upload_bytes);
  const monthDownload = bytesToMegabytes(row.month_download_bytes);
  const totalUpload = bytesToMegabytes(row.total_upload_bytes);
  const totalDownload = bytesToMegabytes(row.total_download_bytes);
  return {
    ...publicAccount(rowToUser(row)),
    identityType: normalizeUserIdentityType(row.identity_type),
    createdAt: isoTime(row.created_at),
    lastReportAt: isoTime(row.last_report_at) || null,
    totalUploadMb: totalUpload,
    totalDownloadMb: totalDownload,
    totalMb: totalUpload + totalDownload,
    activeToday: Number(row.active_today) === 1,
    activeThisMonth: Number(row.active_this_month) === 1,
    today: {
      uploadMb: todayUpload,
      downloadMb: todayDownload,
      totalMb: todayUpload + todayDownload,
    },
    month: {
      uploadMb: monthUpload,
      downloadMb: monthDownload,
      totalMb: monthUpload + monthDownload,
    },
  };
}

export function readLoginCredentials(db: Database, email: string) {
  return db.prepare("SELECT id, uid, status, email, password_hash FROM users_mb WHERE email = ?")
    .bind(email).first<Pick<UserRow, "id" | "uid" | "status" | "email" | "password_hash">>();
}

export function readLoginCredentialsById(db: Database, userId: number) {
  return db.prepare("SELECT id, uid, status, email, password_hash FROM users_mb WHERE id = ?")
    .bind(userId).first<Pick<UserRow, "id" | "uid" | "status" | "email" | "password_hash">>();
}

export function readStoredPassword(db: Database, userId: number) {
  return db.prepare("SELECT email, password_hash FROM users_mb WHERE id = ?")
    .bind(userId).first<Pick<UserRow, "email" | "password_hash">>();
}

export async function deleteUser(db: Database, userId: number) {
  const result = await db.prepare("DELETE FROM users_mb WHERE id = ?").bind(userId).run();
  return Number(result.meta?.changes) > 0;
}

export async function replacePassword(db: Database, userId: number, sessionId: string, oldHash: string, newHash: string) {
  const result = await db.prepare(`UPDATE users_mb SET password_hash=? WHERE id=? AND password_hash=? AND status='active'
    AND EXISTS (SELECT 1 FROM user_sessions_mb WHERE id=? AND user_id=users_mb.id AND revoked_at IS NULL
      AND access_expires_at>? AND refresh_expires_at>? AND absolute_expires_at>?) RETURNING id`)
    .bind(newHash,userId,oldHash,sessionId,Date.now(),Date.now(),Date.now()).first<number>("id");
  return result === userId;
}

export async function deleteAuthenticatedUser(db: Database, userId: number, passwordHash: string, sessionId: string) {
  const result = await db.prepare(`DELETE FROM users_mb WHERE id = ? AND password_hash = ?
    AND EXISTS (SELECT 1 FROM user_sessions_mb WHERE id = ? AND user_id = users_mb.id AND revoked_at IS NULL)`)
    .bind(userId, passwordHash, sessionId).run();
  return Boolean(result.meta) && !(Number(result.meta?.changes) < 1);
}

export async function updateNickname(db: Database, userId: number, nickname: string) {
  const result = await db.prepare("UPDATE users_mb SET nickname = ? WHERE id = ?").bind(nickname, userId).run();
  return Boolean(result.meta) && !(Number(result.meta?.changes) < 1);
}
