import type { Database, DatabaseResult } from "../../../infrastructure/storage/contracts.ts";
import { normalizeStoredUid } from "../../../shared/identifiers.ts";
import { cleanText } from "../../../shared/values.ts";
import { describeAccountIdentity } from "../../account/index.ts";
import { normalizeAndroidSdk, normalizeDeviceId } from "../../device/index.ts";
import type { SubscriptionSecurityMode } from "../domain/security.domain.ts";
import type {
  ClientReportFilters, SecurityAccountRow, SecurityDevice, SecurityDeviceRow,
  SecurityPolicySettings,
} from "./security.types.ts";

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

const CLIENT_REPORT_FILTER = `
  (? = '' OR EXISTS (
    SELECT 1 FROM client_security_reports_mb rs
     WHERE rs.device_id = r.device_id AND rs.status = ?
  ))
  AND (? = '' OR EXISTS (
    SELECT 1 FROM client_security_reports_mb rf
     WHERE rf.device_id = r.device_id AND rf.finding_code = ?
  ))
  AND (? = '' OR instr(lower(r.device_id), lower(?)) > 0
    OR EXISTS (
      SELECT 1 FROM client_security_reports_mb rq
      JOIN users_mb qu ON qu.uid = rq.user_uid
       WHERE rq.device_id = r.device_id
         AND instr(lower(qu.uid), lower(?)) > 0
    )
    OR EXISTS (
      SELECT 1 FROM device_account_links_mb ql
      JOIN user_devices_mb qd ON qd.id = ql.device_row_id
       WHERE qd.device_id = r.device_id
         AND instr(lower(ql.user_uid), lower(?)) > 0
    ))`;

function clientReportFilterBindings(filters: ClientReportFilters) {
  return [
    filters.status, filters.status,
    filters.findingCode, filters.findingCode,
    filters.q, filters.q, filters.q, filters.q,
  ];
}

export async function readClientReports(db: Database, filters: ClientReportFilters) {
  const filterBindings = clientReportFilterBindings(filters);
  const results = await db.batch([
    db.prepare(
      `WITH filtered_devices AS (
         SELECT DISTINCT r.device_id
           FROM client_security_reports_mb r
          WHERE ${CLIENT_REPORT_FILTER}
       )
       SELECT COUNT(*) AS total_count FROM filtered_devices`,
    ).bind(...filterBindings),
    db.prepare(
      `WITH filtered_devices AS (
         SELECT DISTINCT r.device_id
           FROM client_security_reports_mb r
          WHERE ${CLIENT_REPORT_FILTER}
       )
       SELECT
         f.device_id,
         d.brand,
         d.model,
         d.android_version,
         d.android_sdk,
         d.app_version,
         d.last_security_status,
         d.last_security_check_at,
         EXISTS (
           SELECT 1 FROM device_bans_mb b
            WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
         ) AS blocked,
         (SELECT COALESCE(SUM(rs.report_count), 0)
            FROM client_security_reports_mb rs WHERE rs.device_id = f.device_id) AS total_report_count,
         (SELECT rs.last_reported_at
            FROM client_security_reports_mb rs
           WHERE rs.device_id = f.device_id
           ORDER BY julianday(rs.last_reported_at) DESC, rs.id DESC LIMIT 1) AS latest_reported_at
       FROM filtered_devices f
       LEFT JOIN user_devices_mb d ON d.device_id = f.device_id
       ORDER BY julianday(latest_reported_at) DESC, f.device_id DESC
       LIMIT ? OFFSET ?`,
    ).bind(...filterBindings, filters.limit, filters.offset),
  ]);
  const totalCount = Number((results[0] as DatabaseResult<{ total_count: number }>).results[0]?.total_count) || 0;
  const deviceRows = (results[1] as DatabaseResult<{
    device_id: string;
    brand: string | null;
    model: string | null;
    android_version: string | null;
    android_sdk: number | null;
    app_version: string | null;
    last_security_status: string | null;
    last_security_check_at: string | null;
    blocked: number;
    total_report_count: number;
    latest_reported_at: string | null;
  }>).results;
  const deviceIds = deviceRows.map((row) => row.device_id);
  if (deviceIds.length === 0) return { devices: [], totalCount };

  const packedDeviceIds = JSON.stringify(deviceIds);
  const detailResults = await db.batch([
    db.prepare(
      `SELECT device_id, id, user_uid, finding_code, report_count, status,
              first_reported_at, last_reported_at, reviewed_at
         FROM client_security_reports_mb
        WHERE device_id IN (SELECT value FROM json_each(?))
        ORDER BY device_id, julianday(last_reported_at) DESC, id DESC`,
    ).bind(packedDeviceIds),
    db.prepare(
      `SELECT device_id, uid, nickname, status, MAX(is_report_user) AS is_report_user
         FROM (
           SELECT r.device_id, u.uid, u.nickname, u.status, 1 AS is_report_user
             FROM client_security_reports_mb r
             JOIN users_mb u ON u.uid = r.user_uid
            WHERE r.device_id IN (SELECT value FROM json_each(?))
           UNION ALL
           SELECT d.device_id, u.uid, u.nickname, u.status, 0 AS is_report_user
             FROM device_account_links_mb l
             JOIN user_devices_mb d ON d.id = l.device_row_id
             JOIN users_mb u ON u.uid = l.user_uid
            WHERE d.device_id IN (SELECT value FROM json_each(?))
         ) identities
        GROUP BY device_id, uid
        ORDER BY device_id, is_report_user DESC, uid`,
    ).bind(packedDeviceIds, packedDeviceIds),
  ]);
  const findingRows = (detailResults[0] as DatabaseResult<{
    device_id: string;
    id: number;
    user_uid: string | null;
    finding_code: string;
    report_count: number;
    status: string;
    first_reported_at: string;
    last_reported_at: string;
    reviewed_at: string | null;
  }>).results;
  const accountRows = (detailResults[1] as DatabaseResult<{
    device_id: string;
    uid: string;
    nickname: string;
    status: string;
    is_report_user: number;
  }>).results;
  const findingsByDevice = new Map<string, typeof findingRows>();
  for (const row of findingRows) {
    const findings = findingsByDevice.get(row.device_id) || [];
    findings.push(row);
    findingsByDevice.set(row.device_id, findings);
  }
  const accountsByDevice = new Map<string, typeof accountRows>();
  for (const row of accountRows) {
    const accounts = accountsByDevice.get(row.device_id) || [];
    accounts.push(row);
    accountsByDevice.set(row.device_id, accounts);
  }

  return {
    totalCount,
    devices: deviceRows.map((row) => {
      const findings = findingsByDevice.get(row.device_id) || [];
      const reportUserUids = Array.from(new Set(findings
        .map((finding) => normalizeStoredUid(finding.user_uid) || "")
        .filter(Boolean)));
      const accounts = accountsByDevice.get(row.device_id) || [];
      const latestFinding = findings.find((finding) => finding.user_uid) || null;
      return {
        deviceId: normalizeDeviceId(row.device_id),
        brand: cleanText(row.brand),
        model: cleanText(row.model),
        androidVersion: cleanText(row.android_version),
        androidSdk: normalizeAndroidSdk(row.android_sdk),
        appVersion: cleanText(row.app_version),
        lastSecurityStatus: row.last_security_status === "clean" || row.last_security_status === "flagged"
          ? row.last_security_status
          : "unknown",
        lastSecurityCheckAt: cleanText(row.last_security_check_at),
        blocked: Number(row.blocked) === 1,
        userUid: normalizeStoredUid(latestFinding?.user_uid) || null,
        reportUserUids,
        accounts: accounts.map((account) => ({
          uid: normalizeStoredUid(account.uid),
          nickname: cleanText(account.nickname),
          status: cleanText(account.status),
          reported: Number(account.is_report_user) === 1,
        })),
        findings: findings.map((finding) => ({
          reportId: Number(finding.id),
          userUid: normalizeStoredUid(finding.user_uid) || null,
          findingCode: cleanText(finding.finding_code),
          reportCount: Number(finding.report_count) || 0,
          status: cleanText(finding.status),
          firstReportedAt: cleanText(finding.first_reported_at),
          lastReportedAt: cleanText(finding.last_reported_at),
          reviewedAt: cleanText(finding.reviewed_at),
        })),
        totalReportCount: Number(row.total_report_count) || 0,
        latestReportedAt: cleanText(row.latest_reported_at),
      };
    }),
  };
}

function clientReportUpsert(db: Database, userUid: string, deviceId: string, code: string, reportedAt: string) {
  return db.prepare(
    `INSERT INTO client_security_reports_mb (
           device_id, user_uid, finding_code, first_reported_at, last_reported_at, report_count, status
         ) VALUES (?, ?, ?, ?, ?, 1, 'pending')
         ON CONFLICT(device_id, finding_code) DO UPDATE SET
           user_uid = excluded.user_uid,
           last_reported_at = excluded.last_reported_at,
           report_count = MIN(client_security_reports_mb.report_count + 1, 1000000000),
           status = CASE
             WHEN client_security_reports_mb.status IN ('banned', 'dismissed')
               THEN client_security_reports_mb.status
             ELSE 'pending'
           END,
           reviewed_at = CASE
             WHEN client_security_reports_mb.status IN ('banned', 'dismissed')
               THEN client_security_reports_mb.reviewed_at
             ELSE NULL
           END`,
  ).bind(deviceId, userUid, code, reportedAt, reportedAt);
}

export async function recordOfficialSecurityAssessment(
  db: Database,
  userUid: string,
  deviceId: string,
  assessment: { status: "clean" | "flagged"; codes: string[] },
  checkedAt: string,
) {
  const statements = [db.prepare(
    `UPDATE user_devices_mb
        SET last_security_status = ?, last_security_check_at = ?
      WHERE device_id = ?`,
  ).bind(assessment.status, checkedAt, deviceId)];
  if (assessment.status === "flagged") {
    statements.push(...assessment.codes.map((code) => clientReportUpsert(db, userUid, deviceId, code, checkedAt)));
  }
  await db.batch(statements);
}

export async function readSubscriptionSecurityPolicy(db: Database): Promise<SecurityPolicySettings> {
  const row = await db.prepare(
    `SELECT subscription_security_mode, updated_at
       FROM security_policy_settings_mb WHERE id = 1`,
  ).first<{ subscription_security_mode: string; updated_at: string }>();
  return {
    subscriptionSecurityMode: row?.subscription_security_mode === "require_clean" ? "require_clean" : "record_only",
    updatedAt: cleanText(row?.updated_at),
  };
}

export async function writeSubscriptionSecurityPolicy(
  db: Database,
  mode: SubscriptionSecurityMode,
  updatedAt: string,
) {
  await db.prepare(
    `INSERT INTO security_policy_settings_mb (id, subscription_security_mode, updated_at)
       VALUES (1, ?, ?)
       ON CONFLICT(id) DO UPDATE SET
         subscription_security_mode = excluded.subscription_security_mode,
         updated_at = excluded.updated_at`,
  ).bind(mode, updatedAt).run();
  return { subscriptionSecurityMode: mode, updatedAt } satisfies SecurityPolicySettings;
}

export async function readOfficialSourceDeviceState(db: Database, deviceId: string) {
  const row = await db.prepare(
    `SELECT d.id,
            EXISTS (SELECT 1 FROM device_bans_mb b
                     WHERE b.device_row_id = d.id AND b.lifted_at IS NULL) AS blocked,
            EXISTS (SELECT 1 FROM client_security_reports_mb r
                     WHERE r.device_id = d.device_id AND r.status = 'pending') AS has_pending_findings
       FROM user_devices_mb d WHERE d.device_id = ?`,
  ).bind(deviceId).first<{ id: number; blocked: number; has_pending_findings: number }>();
  return row ? {
    exists: true,
    blocked: Number(row.blocked) === 1,
    hasPendingFindings: Number(row.has_pending_findings) === 1,
  } : { exists: false, blocked: false, hasPendingFindings: false };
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

export async function dismissReport(db: Database, reportId: number, reviewedAt: string) {
  const result = await db.prepare(
    "UPDATE client_security_reports_mb SET status = 'dismissed', reviewed_at = ? " +
      "WHERE id = ? AND status = 'pending'",
  ).bind(reviewedAt, reportId).run();
  return Number(result.meta && result.meta.changes || 0);
}

export async function reviewDeviceClientReports(
  db: Database,
  deviceRowId: number,
  deviceId: string,
  action: "ban" | "dismiss" | "unban",
  reviewedAt: string,
) {
  if (action === "ban") {
    const results = await db.batch([
      db.prepare(
        `INSERT INTO device_bans_mb (device_row_id, source_uid, reason, banned_at, lifted_at)
           VALUES (?, 'native_security_review', 'client_security_report', ?, NULL)
           ON CONFLICT(device_row_id, source_uid, reason) DO UPDATE SET
             banned_at = excluded.banned_at,
             lifted_at = NULL`,
      ).bind(deviceRowId, reviewedAt),
      db.prepare(
        "UPDATE client_security_reports_mb SET status = 'banned', reviewed_at = ? " +
          "WHERE device_id = ? AND status = 'pending'",
      ).bind(reviewedAt, deviceId),
    ]);
    return {
      changedBanCount: Number(results[0].meta && results[0].meta.changes || 0),
      changedReportCount: Number(results[1].meta && results[1].meta.changes || 0),
    };
  }

  if (action === "dismiss") {
    const result = await db.prepare(
      "UPDATE client_security_reports_mb SET status = 'dismissed', reviewed_at = ? " +
        "WHERE device_id = ? AND status = 'pending'",
    ).bind(reviewedAt, deviceId).run();
    return { changedBanCount: 0, changedReportCount: Number(result.meta && result.meta.changes || 0) };
  }

  const results = await db.batch([
    db.prepare("UPDATE device_bans_mb SET lifted_at = ? WHERE device_row_id = ? AND lifted_at IS NULL")
      .bind(reviewedAt, deviceRowId),
    db.prepare(
      "UPDATE client_security_reports_mb SET status = 'dismissed', reviewed_at = ? " +
        "WHERE device_id = ? AND status = 'banned'",
    ).bind(reviewedAt, deviceId),
  ]);
  return {
    changedBanCount: Number(results[0].meta && results[0].meta.changes || 0),
    changedReportCount: Number(results[1].meta && results[1].meta.changes || 0),
  };
}
