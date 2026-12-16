import { isoTime } from "../../../shared/time.ts";
import type { Database } from "../../../infrastructure/storage/contracts.ts";
import { cleanText } from "../../../shared/values.ts";
import { bytesToMegabytes } from "../../../shared/traffic-bytes.ts";

export interface AdminUserListCursor {
  createdAt: string;
  id: number;
}

export interface AdminUserListFilters {
  limit: number;
  status: "active" | "banned" | "";
  identityType: "human" | "bot" | "";
  q: string;
  cursor: AdminUserListCursor | null;
  now: string;
}

interface AdminUserListRow {
  id: number;
  uid: string;
  nickname: string;
  email: string | null;
  status: string;
  identity_type: string;
  created_at: number;
  vip_expires_at: number | null;
  active_session_count: number;
  device_limit: number | null;
  total_bytes: number;
}

interface AdminUserCountRow {
  total: number;
}

export async function readAdminUserList(db: Database, filters: AdminUserListFilters) {
  const conditions: string[] = [];
  const filterValues: Array<string | number> = [];
  if (filters.status) {
    conditions.push("u.status = ?");
    filterValues.push(filters.status);
  }
  if (filters.identityType) {
    conditions.push("u.identity_type = ?");
    filterValues.push(filters.identityType);
  }
  if (filters.q) {
    const escaped = filters.q.replace(/[\\%_]/g, (character) => `\\${character}`);
    conditions.push(`(u.uid LIKE ? ESCAPE '\\' COLLATE NOCASE
      OR u.nickname LIKE ? ESCAPE '\\' COLLATE NOCASE
      OR u.email LIKE ? ESCAPE '\\' COLLATE NOCASE)`);
    filterValues.push(`%${escaped}%`, `%${escaped}%`, `%${escaped}%`);
  }
  const countConditions = [...conditions];
  const countValues = [...filterValues];
  if (filters.cursor) {
    conditions.push("(u.created_at < ? OR (u.created_at = ? AND u.id < ?))");
    filterValues.push(Date.parse(filters.cursor.createdAt), Date.parse(filters.cursor.createdAt), filters.cursor.id);
  }
  const where = conditions.length ? `WHERE ${conditions.join(" AND ")}` : "";
  const countWhere = countConditions.length ? `WHERE ${countConditions.join(" AND ")}` : "";
  const [count, query] = await db.batch<AdminUserCountRow | AdminUserListRow>([
    db.prepare(`SELECT COUNT(*) AS total FROM users_mb u ${countWhere}`).bind(...countValues),
    db.prepare(
      `SELECT u.id, u.uid, u.nickname, u.email, u.status, u.identity_type, u.created_at,
         u.vip_expires_at,
         (SELECT COUNT(DISTINCT s.device_row_id) FROM user_sessions_mb s
          JOIN user_devices_mb d ON d.id = s.device_row_id
          WHERE s.user_id = u.id AND s.revoked_at IS NULL
            AND s.refresh_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
            AND s.absolute_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
            AND NOT EXISTS (SELECT 1 FROM device_bans_mb b
              WHERE b.device_row_id = d.id AND b.lifted_at IS NULL)) AS active_session_count,
         CASE WHEN p.enabled = 0 THEN NULL
           WHEN o.max_devices IS NOT NULL THEN o.max_devices
           WHEN u.vip_expires_at IS NOT NULL AND u.vip_expires_at > CAST(ROUND((julianday(?)-2440587.5)*86400000) AS INTEGER)
             THEN p.vip_max_devices
           ELSE p.standard_max_devices END AS device_limit,
         COALESCE((SELECT SUM(r.upload_bytes + r.download_bytes)
           FROM user_usage_mb r WHERE r.user_id = u.id), 0) AS total_bytes
       FROM users_mb u
       LEFT JOIN app_settings_mb p ON p.id = 1
       LEFT JOIN user_device_login_limits_mb o ON o.user_id = u.id
       ${where}
       ORDER BY u.created_at DESC, u.id DESC
       LIMIT ?`,
    ).bind(filters.now, filters.now, filters.now, ...filterValues, filters.limit + 1),
  ]);
  const countRow = count.results?.[0] as AdminUserCountRow | undefined;
  const queryRows = (query.results || []) as AdminUserListRow[];
  const totalCount = Number(countRow?.total) || 0;
  const rows = queryRows.slice(0, filters.limit);
  const users = rows.map((row) => ({
    uid: cleanText(row.uid),
    nickname: cleanText(row.nickname),
    email: cleanText(row.email),
    status: cleanText(row.status),
    accountType: row.status === "banned" ? "banned" : "formal",
    identityType: row.identity_type === "bot" ? "bot" : "human",
    createdAt: isoTime(row.created_at),
    vipExpiresAt: isoTime(row.vip_expires_at) || null,
    vipActive: Boolean(row.vip_expires_at && row.vip_expires_at > Date.parse(filters.now)),
    activeSessionCount: Number(row.active_session_count) || 0,
    deviceLimit: row.device_limit === null ? null : Number(row.device_limit),
    totalBytes: Number(row.total_bytes) || 0,
    totalMb: bytesToMegabytes(row.total_bytes),
  }));
  return {
    users,
    totalCount,
    hasMore: queryRows.length > filters.limit,
    last: rows.at(-1) ? { createdAt: isoTime(rows.at(-1)!.created_at), id: Number(rows.at(-1)!.id) } : null,
  };
}

export async function readAdminUserIpRelations(db: Database, uid: string) {
  const query = await db.prepare(
    `SELECT ip, device_id, request_count, subscription_count, login_count, first_seen_at, last_seen_at
     FROM relation_details WHERE user_uid = ?
     ORDER BY last_seen_at DESC, ip ASC, device_id ASC`,
  ).bind(uid).all<{
    ip: string;
    device_id: string;
    request_count: number;
    subscription_count: number;
    login_count: number;
    first_seen_at: string;
    last_seen_at: string;
  }>();
  return (query.results || []).map((row) => ({
    ip: cleanText(row.ip),
    deviceId: cleanText(row.device_id),
    requestCount: Number(row.request_count) || 0,
    subscriptionCount: Number(row.subscription_count) || 0,
    loginCount: Number(row.login_count) || 0,
    firstSeenAt: cleanText(row.first_seen_at),
    lastSeenAt: cleanText(row.last_seen_at),
  }));
}

export async function updateUsersStatus(db: Database, accountIds: string[], status: string) {
  const result = await db.prepare(
    `UPDATE users_mb SET status = ? WHERE uid IN (SELECT value FROM json_each(?))`,
  ).bind(status, JSON.stringify(accountIds)).run();
  return Number(result.meta?.changes) || 0;
}

export async function deleteUsers(db: Database, accountIds: string[]) {
  const result = await db.prepare(
    `DELETE FROM users_mb WHERE uid IN (SELECT value FROM json_each(?))`,
  ).bind(JSON.stringify(accountIds)).run();
  return Number(result.meta?.changes) || 0;
}

export async function updateUserStatus(db: Database, userId: number, status: string) {
  const result = await db.prepare("UPDATE users_mb SET status = ? WHERE id = ?").bind(status, userId).run();
  return Boolean(result.meta) && !(Number(result.meta?.changes) < 1);
}

export async function writeUserAndDevicePatch(
  db: Database,
  userId: number,
  user: { nickname?: string; identityType?: string },
  device: { brand?: string; model?: string; androidVersion?: string; appVersion?: string },
) {
  const userColumns = { nickname: "nickname", identityType: "identity_type" } as const;
  const deviceColumns = { brand: "brand", model: "model", androidVersion: "android_version", appVersion: "app_version" } as const;
  const userFields = Object.entries(user) as [keyof typeof userColumns, string][];
  const deviceFields = Object.entries(device) as [keyof typeof deviceColumns, string][];
  const statements = [];
  if (userFields.length) {
    const assignments = userFields.map(([key]) => `${userColumns[key]} = ?`);
    statements.push(db.prepare(`UPDATE users_mb SET ${assignments.join(", ")} WHERE id = ?`)
      .bind(...userFields.map(([, value]) => value), userId));
  }
  if (deviceFields.length) {
    const assignments = deviceFields.map(([key]) => `${deviceColumns[key]} = ?`);
    statements.push(db.prepare(
      `UPDATE user_devices_mb SET ${assignments.join(", ")}
         WHERE id = (
           SELECT COALESCE(
             (SELECT s.device_row_id FROM user_sessions_mb s
              WHERE s.user_id = ? AND s.revoked_at IS NULL
                AND s.refresh_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
                AND s.absolute_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
              ORDER BY s.last_used_at DESC, s.id DESC LIMIT 1),
             (SELECT l.device_row_id FROM device_history l
              WHERE l.user_id = ? ORDER BY l.last_bound_at DESC, l.device_row_id DESC LIMIT 1)
           )
         )`,
    ).bind(...deviceFields.map(([, value]) => value), userId, userId));
  }
  const result = await db.batch(statements);
  return result.reduce((total, item) => total + Number(item?.meta?.changes || 0), 0);
}
