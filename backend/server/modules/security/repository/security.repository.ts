import type { Database, DatabaseResult } from "../../../infrastructure/storage/contracts.ts";
import { normalizeStoredUid } from "../../../shared/identifiers.ts";
import { cleanText } from "../../../shared/values.ts";
import { describeAccountIdentity } from "../../account/index.ts";
import { normalizeAndroidSdk, normalizeDeviceId } from "../../device/index.ts";
import type { SecurityDevice, SecurityAccountRow, SecurityDeviceRow } from "./security.types.ts";

export async function readSecurityAccounts(db: Database) {
  const results = await db.batch([
    db.prepare(
      `SELECT
           u.id,
           u.uid,
           u.nickname,
           u.status,
           u.email,
           u.created_at,
           COUNT(DISTINCT l.device_row_id) AS historical_device_count,
           COUNT(DISTINCT CASE WHEN b.device_row_id IS NOT NULL AND b.lifted_at IS NULL
             THEN l.device_row_id END)
             AS banned_device_count
         FROM users_mb u
         LEFT JOIN device_account_links_mb l ON l.user_id = u.id
         LEFT JOIN device_bans_mb b
           ON b.device_row_id = l.device_row_id
          AND b.lifted_at IS NULL
         GROUP BY u.id
         ORDER BY u.created_at DESC`,
    ),
    db.prepare(
      `SELECT
           l.user_id,
           l.user_uid,
           l.first_bound_at,
           l.last_bound_at,
           d.device_id,
           d.brand,
           d.model,
           d.android_version,
           d.android_sdk,
           d.app_version,
           d.last_seen_at,
           EXISTS (
             SELECT 1 FROM user_sessions_mb s
             WHERE s.device_row_id = d.id AND s.user_id = l.user_id AND s.revoked_at IS NULL
               AND julianday(s.refresh_expires_at) > julianday('now')
               AND julianday(s.absolute_expires_at) > julianday('now')
           ) AS is_current,
           EXISTS (
             SELECT 1 FROM device_bans_mb b
             WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
           ) AS blocked
         FROM device_account_links_mb l
         JOIN user_devices_mb d ON d.id = l.device_row_id
         WHERE l.user_id IS NOT NULL
         ORDER BY l.last_bound_at DESC, d.id DESC`,
    ),
  ]);
  const accountResult = results[0] as DatabaseResult<SecurityAccountRow>;
  const deviceResult = results[1] as DatabaseResult<SecurityDeviceRow>;
  const devicesByUser = new Map<number, SecurityDevice[]>();
  for (const row of deviceResult.results) {
    const userId = Number(row.user_id);
    const devices = devicesByUser.get(userId) || [];
    devices.push({
      deviceId: normalizeDeviceId(row.device_id),
      brand: cleanText(row.brand),
      model: cleanText(row.model),
      androidVersion: cleanText(row.android_version),
      androidSdk: normalizeAndroidSdk(row.android_sdk),
      appVersion: cleanText(row.app_version),
      current: Number(row.is_current) === 1,
      blocked: Number(row.blocked) === 1,
      firstBoundAt: cleanText(row.first_bound_at),
      lastBoundAt: cleanText(row.last_bound_at),
      lastSeenAt: cleanText(row.last_seen_at),
    });
    devicesByUser.set(userId, devices);
  }
  return accountResult.results.map((row) => {
    const user = describeAccountIdentity(row);
    return {
      uid: user.uid,
      nickname: user.nickname,
      email: user.email,
      accountType: user.accountType,
      createdAt: cleanText(row.created_at),
      historicalDeviceCount: Number(row.historical_device_count) || 0,
      bannedDeviceCount: Number(row.banned_device_count) || 0,
      devices: devicesByUser.get(Number(row.id)) || [],
    };
  });
}

export async function readClientReports(db: Database) {
  const query = await db.prepare(
    `SELECT
         r.id,
         r.device_id,
         r.finding_code,
         r.first_reported_at,
         r.last_reported_at,
         r.report_count,
         d.brand,
         d.model,
         d.android_version,
         d.android_sdk,
         d.app_version,
         u.uid,
         u.nickname,
         EXISTS (
           SELECT 1 FROM device_bans_mb b
           WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
         ) AS blocked,
         r.status
       FROM client_security_reports_mb r
       LEFT JOIN user_devices_mb d ON d.device_id = r.device_id
       LEFT JOIN users_mb u ON u.id = (
         SELECT s.user_id FROM user_sessions_mb s
         WHERE s.device_row_id = d.id AND s.revoked_at IS NULL
           AND julianday(s.refresh_expires_at) > julianday('now')
           AND julianday(s.absolute_expires_at) > julianday('now')
         ORDER BY s.last_used_at DESC, s.id DESC LIMIT 1
       )
       WHERE r.status IN ('pending', 'banned')
       ORDER BY r.last_reported_at DESC, r.id DESC
       LIMIT 500`,
  ).all<{
    id: number;
    device_id: string;
    finding_code: string;
    first_reported_at: string;
    last_reported_at: string;
    report_count: number;
    brand: string | null;
    model: string | null;
    android_version: string | null;
    android_sdk: number | null;
    app_version: string | null;
    uid: string | null;
    nickname: string | null;
    blocked: number;
    status: string;
  }>();
  return (query.results || []).map((row) => ({
    id: Number(row.id),
    deviceId: normalizeDeviceId(row.device_id),
    findingCode: cleanText(row.finding_code),
    firstReportedAt: cleanText(row.first_reported_at),
    lastReportedAt: cleanText(row.last_reported_at),
    reportCount: Number(row.report_count) || 0,
    brand: cleanText(row.brand),
    model: cleanText(row.model),
    androidVersion: cleanText(row.android_version),
    androidSdk: normalizeAndroidSdk(row.android_sdk),
    appVersion: cleanText(row.app_version),
    uid: normalizeStoredUid(row.uid) || null,
    nickname: cleanText(row.nickname),
    blocked: Number(row.blocked) === 1,
    status: cleanText(row.status),
  }));
}

export async function writeClientReport(db: Database, userId: number, deviceId: string, codes: string[], reportedAt: string) {
  await db.batch([
    db.prepare("UPDATE users_mb SET identity_type = 'bot' WHERE id = ?")
      .bind(userId),
    ...codes.map((code) => db.prepare(
      `INSERT INTO client_security_reports_mb (
             device_id, finding_code, first_reported_at, last_reported_at, report_count, status
           ) VALUES (?, ?, ?, ?, 1, 'pending')
           ON CONFLICT(device_id, finding_code) DO UPDATE SET
             last_reported_at = excluded.last_reported_at,
             report_count = MIN(client_security_reports_mb.report_count + 1, 1000000000),
             status = CASE
               WHEN client_security_reports_mb.status = 'banned' THEN 'banned'
               ELSE 'pending'
             END,
             reviewed_at = CASE
               WHEN client_security_reports_mb.status = 'banned'
                 THEN client_security_reports_mb.reviewed_at
               ELSE NULL
             END`,
    ).bind(deviceId, code, reportedAt, reportedAt)),
  ]);
}

export async function writeManagedDeviceBans(db: Database, deviceIds: string[], action: "ban" | "unban", changedAt: string) {
  let changedDeviceCount = 0;
  if (action === "ban") {
    const results = await db.batch(deviceIds.map((deviceId) => db.prepare(
      `INSERT INTO device_bans_mb
           (device_row_id, source_uid, reason, banned_at, lifted_at)
         SELECT id, 'admin_device_management', 'admin_device_ban', ?, NULL
         FROM user_devices_mb WHERE device_id = ?
         ON CONFLICT(device_row_id, source_uid, reason) DO UPDATE SET
           banned_at = excluded.banned_at,
           lifted_at = NULL`,
    ).bind(changedAt, deviceId)));
    changedDeviceCount = results.reduce((count, result) =>
      count + Number(result.meta && result.meta.changes || 0), 0);
  } else {
    const result = await db.prepare(
      `UPDATE device_bans_mb SET lifted_at = ?
         WHERE source_uid = 'admin_device_management'
           AND reason = 'admin_device_ban'
           AND lifted_at IS NULL
           AND device_row_id IN (
             SELECT id FROM user_devices_mb
             WHERE device_id IN (SELECT value FROM json_each(?))
           )`,
    ).bind(changedAt, JSON.stringify(deviceIds)).run();
    changedDeviceCount = Number(result.meta && result.meta.changes || 0);
  }
  return changedDeviceCount;
}

export function findSecurityReport(db: Database, reportId: number) {
  return db.prepare(
    "SELECT device_id, status, finding_code FROM client_security_reports_mb WHERE id = ?",
  ).bind(reportId).first<{ device_id: string; status: string; finding_code: string }>();
}

export function findReportedDevice(db: Database, deviceId: string) {
  return db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?")
    .bind(deviceId).first<{ id: number }>();
}

export async function liftReportBan(db: Database, deviceRowId: number, deviceId: string, reviewedAt: string) {
  await db.batch([
    db.prepare(
      "UPDATE device_bans_mb SET lifted_at = ? " +
        "WHERE device_row_id = ? AND source_uid = 'native_security_review' " +
        "AND reason = 'client_security_report' AND lifted_at IS NULL",
    ).bind(reviewedAt, deviceRowId),
    db.prepare(
      "UPDATE client_security_reports_mb SET status = 'dismissed', reviewed_at = ? " +
        "WHERE device_id = ? AND status = 'banned'",
    ).bind(reviewedAt, deviceId),
  ]);
}

export async function dismissReport(
  db: Database, reportId: number, deviceId: string, reviewedAt: string, isBlacklistedPackage: boolean,
) {
  const dismissReport = isBlacklistedPackage
    ? db.prepare(
      "UPDATE client_security_reports_mb SET status = 'dismissed', reviewed_at = ? " +
        "WHERE device_id = ? AND status = 'pending' " +
        "AND substr(finding_code, 1, length('blacklisted_package:')) = 'blacklisted_package:'",
    ).bind(reviewedAt, deviceId)
    : db.prepare(
      "UPDATE client_security_reports_mb SET status = 'dismissed', reviewed_at = ? " +
        "WHERE id = ? AND status = 'pending'",
    ).bind(reviewedAt, reportId);
  await dismissReport.run();
}

export async function banReportedDevice(
  db: Database, reportId: number, deviceRowId: number, deviceId: string, reviewedAt: string, isBlacklistedPackage: boolean,
) {
  const markReportReviewed = isBlacklistedPackage
    ? db.prepare(
      "UPDATE client_security_reports_mb SET status = 'banned', reviewed_at = ? " +
        "WHERE device_id = ? AND status = 'pending' " +
        "AND substr(finding_code, 1, length('blacklisted_package:')) = 'blacklisted_package:'",
    ).bind(reviewedAt, deviceId)
    : db.prepare(
      "UPDATE client_security_reports_mb SET status = 'banned', reviewed_at = ? " +
        "WHERE id = ? AND status = 'pending'",
    ).bind(reviewedAt, reportId);
  await db.batch([
    db.prepare(
      `INSERT INTO device_bans_mb (device_row_id, source_uid, reason, banned_at, lifted_at)
         VALUES (?, 'native_security_review', 'client_security_report', ?, NULL)
         ON CONFLICT(device_row_id, source_uid, reason) DO UPDATE SET
           banned_at = excluded.banned_at,
           lifted_at = NULL`,
    ).bind(deviceRowId, reviewedAt),
    markReportReviewed,
  ]);
}
