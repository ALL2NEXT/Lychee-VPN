import { isoTime } from "../../../shared/time.ts";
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
         LEFT JOIN device_history l ON l.user_id = u.id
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
               AND s.refresh_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
               AND s.absolute_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
           ) AS is_current,
           EXISTS (
             SELECT 1 FROM device_bans_mb b
             WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
           ) AS blocked
         FROM device_history l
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
      lastSeenAt: isoTime(row.last_seen_at),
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
      createdAt: isoTime(row.created_at),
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
      SELECT 1 FROM device_history ql
      JOIN user_devices_mb qd ON qd.id = ql.device_row_id
       WHERE qd.device_id = r.device_id
         AND instr(lower(ql.user_uid), lower(?)) > 0
    ))`;

function clientReportFilterBindings(filters: ClientReportFilters) {
  return [
    filters.status, filters.status,
    filters.findingCode, filters.findingCode,
    filters.q, filters.q, filters.q,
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
           ORDER BY rs.last_reported_at DESC, rs.id DESC LIMIT 1) AS latest_reported_at
       FROM filtered_devices f
       LEFT JOIN user_devices_mb d ON d.device_id = f.device_id
       ORDER BY latest_reported_at DESC, f.device_id DESC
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
    last_security_check_at: number | null;
    blocked: number;
    total_report_count: number;
    latest_reported_at: number | null;
  }>).results;
  const deviceIds = deviceRows.map((row) => row.device_id);
  if (deviceIds.length === 0) return { devices: [], totalCount };

  const packedDeviceIds = JSON.stringify(deviceIds);
  const detailResults = await db.batch([
    db.prepare(
      `SELECT device_id, id, finding_code, report_count, status,
              first_reported_at, last_reported_at, reviewed_at
         FROM client_security_reports_mb
        WHERE device_id IN (SELECT value FROM json_each(?))
        ORDER BY device_id, last_reported_at DESC, id DESC`,
    ).bind(packedDeviceIds),
    db.prepare(
      `SELECT d.device_id, u.uid, u.nickname, u.status
         FROM device_history l JOIN user_devices_mb d ON d.id=l.device_row_id
         JOIN users_mb u ON u.id=l.user_id
        WHERE d.device_id IN (SELECT value FROM json_each(?))
        ORDER BY d.device_id, u.uid`,
    ).bind(packedDeviceIds),
  ]);
  const findingRows = (detailResults[0] as DatabaseResult<{
    device_id: string;
    id: number;
    finding_code: string;
    report_count: number;
    status: string;
    first_reported_at: number;
    last_reported_at: number;
    reviewed_at: number | null;
  }>).results;
  const accountRows = (detailResults[1] as DatabaseResult<{
    device_id: string;
    uid: string;
    nickname: string;
    status: string;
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
      const accounts = accountsByDevice.get(row.device_id) || [];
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
        lastSecurityCheckAt: isoTime(row.last_security_check_at),
        blocked: Number(row.blocked) === 1,
        accounts: accounts.map((account) => ({
          uid: normalizeStoredUid(account.uid),
          nickname: cleanText(account.nickname),
          status: cleanText(account.status),
        })),
        findings: findings.map((finding) => ({
          reportId: Number(finding.id),
          findingCode: cleanText(finding.finding_code),
          reportCount: Number(finding.report_count) || 0,
          status: cleanText(finding.status),
          firstReportedAt: finding.first_reported_at == null ? "" : new Date(finding.first_reported_at).toISOString(),
          lastReportedAt: finding.last_reported_at == null ? "" : new Date(finding.last_reported_at).toISOString(),
          reviewedAt: finding.reviewed_at == null ? "" : new Date(finding.reviewed_at).toISOString(),
        })),
        totalReportCount: Number(row.total_report_count) || 0,
        latestReportedAt: row.latest_reported_at == null ? "" : new Date(row.latest_reported_at).toISOString(),
      };
    }),
  };
}

function clientReportUpsert(db: Database, deviceId: string, code: string, reportedAt: string) {
  return db.prepare(
    `INSERT INTO client_security_reports_mb (
           device_id, finding_code, first_reported_at, last_reported_at, report_count, status
         ) VALUES (?, ?, ?, ?, 1, 'pending')
         ON CONFLICT(device_id, finding_code) DO UPDATE SET
           last_reported_at = MAX(last_reported_at, excluded.last_reported_at),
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
           END RETURNING id`,
  ).bind(deviceId, code, Date.parse(reportedAt), Date.parse(reportedAt));
}

export async function recordOfficialSecurityAssessment(
  db: Database,
  deviceId: string,
  assessment: { status: "clean" | "flagged"; codes: string[] },
  checkedAt: string,
) {
  const statements = [db.prepare(
    `UPDATE user_devices_mb
        SET last_security_status = ?, last_security_check_at = ?
      WHERE device_id = ?`,
  ).bind(assessment.status, Date.parse(checkedAt), deviceId)];
  if (assessment.status === "flagged") {
    statements.push(...assessment.codes.map((code) => clientReportUpsert(db, deviceId, code, checkedAt)));
  }
  const rows = await db.batch<{id:number}>(statements);
  return rows.slice(1).map(row => row.results[0].id).sort((a,b) => a-b);
}

export async function readSubscriptionSecurityPolicy(db: Database): Promise<SecurityPolicySettings> {
  const row = await db.prepare(
    `SELECT subscription_security_mode, security_updated_at AS updated_at
       FROM app_settings_mb WHERE id = 1`,
  ).first<{ subscription_security_mode: string; updated_at: number }>();
  return {
    subscriptionSecurityMode: row?.subscription_security_mode === "require_clean" ? "require_clean" : "record_only",
    updatedAt: row?.updated_at ? isoTime(row.updated_at) : "",
  };
}

export async function writeSubscriptionSecurityPolicy(
  db: Database,
  mode: SubscriptionSecurityMode,
  updatedAt: string,
) {
  await db.prepare(
    `INSERT INTO app_settings_mb (id, subscription_security_mode, security_updated_at)
       VALUES (1, ?, ?)
       ON CONFLICT(id) DO UPDATE SET
         subscription_security_mode = excluded.subscription_security_mode,
         security_updated_at = excluded.security_updated_at`,
  ).bind(mode, Date.parse(updatedAt)).run();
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
  ).bind(Date.parse(reviewedAt), reportId).run();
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
      ).bind(Date.parse(reviewedAt), deviceId),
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
    ).bind(Date.parse(reviewedAt), deviceId).run();
    return { changedBanCount: 0, changedReportCount: Number(result.meta && result.meta.changes || 0) };
  }

  const results = await db.batch([
    db.prepare("UPDATE device_bans_mb SET lifted_at = ? WHERE device_row_id = ? AND lifted_at IS NULL")
      .bind(reviewedAt, deviceRowId),
    db.prepare(
      "UPDATE client_security_reports_mb SET status = 'dismissed', reviewed_at = ? " +
        "WHERE device_id = ? AND status = 'banned'",
    ).bind(Date.parse(reviewedAt), deviceId),
  ]);
  return {
    changedBanCount: Number(results[0].meta && results[0].meta.changes || 0),
    changedReportCount: Number(results[1].meta && results[1].meta.changes || 0),
  };
}
