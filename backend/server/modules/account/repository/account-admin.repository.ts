import type { Database } from "../../../infrastructure/storage/contracts.ts";
import { cleanText } from "../../../shared/values.ts";
import type { UserRow } from "./account.rows.ts";
import { publicAdminUser } from "./account.repository.ts";

export async function readAdminUserList(db: Database, day: string, month: string) {
  const [query, ipQuery] = await Promise.all([
    db.prepare(`WITH usage_stats AS (
      SELECT
        user_id,
        SUM(CASE WHEN usage_day = ? THEN upload_bytes ELSE 0 END) AS today_upload_bytes,
        SUM(CASE WHEN usage_day = ? THEN download_bytes ELSE 0 END) AS today_download_bytes,
        MAX(CASE WHEN usage_day = ? THEN 1 ELSE 0 END) AS active_today,
        SUM(CASE WHEN substr(usage_day, 1, 7) = ? THEN upload_bytes ELSE 0 END) AS month_upload_bytes,
        SUM(CASE WHEN substr(usage_day, 1, 7) = ? THEN download_bytes ELSE 0 END) AS month_download_bytes,
        MAX(CASE WHEN substr(usage_day, 1, 7) = ? THEN 1 ELSE 0 END) AS active_this_month,
        MAX(ended_at) AS last_report_at,
        SUM(upload_bytes) AS total_upload_bytes,
        SUM(download_bytes) AS total_download_bytes
      FROM user_usage_mb
      GROUP BY user_id
    )
    SELECT
      u.*,
      EXISTS (SELECT 1 FROM auth_verified_emails_mb v WHERE v.user_id = u.id AND v.email = u.email) AS email_verified,
      d.brand AS device_brand,
      d.model AS device_model,
      d.android_version AS device_android_version,
      d.android_sdk AS device_android_sdk,
      d.app_version AS device_app_version,
      COALESCE(s.today_upload_bytes, 0) AS today_upload_bytes,
      COALESCE(s.today_download_bytes, 0) AS today_download_bytes,
      COALESCE(s.active_today, 0) AS active_today,
      COALESCE(s.month_upload_bytes, 0) AS month_upload_bytes,
      COALESCE(s.month_download_bytes, 0) AS month_download_bytes,
      COALESCE(s.active_this_month, 0) AS active_this_month,
      s.last_report_at AS last_report_at,
      COALESCE(s.total_upload_bytes, 0) AS total_upload_bytes,
      COALESCE(s.total_download_bytes, 0) AS total_download_bytes
      FROM users_mb u
      LEFT JOIN user_devices_mb d ON d.id = (
        SELECT id FROM user_devices_mb WHERE user_id = u.id
        ORDER BY last_seen_at DESC, id DESC LIMIT 1
      )
      LEFT JOIN usage_stats s ON s.user_id = u.id
      ORDER BY u.created_at DESC`).bind(day, day, day, month, month, month).all<UserRow>(),
    db.prepare(
      `SELECT user_id, ip FROM user_ip_links_mb
         WHERE user_id IS NOT NULL
         ORDER BY user_id ASC, last_seen_at DESC, ip ASC`,
    ).all<{ user_id: number; ip: string }>(),
  ]);
  const ipsByUser = new Map<number, string[]>();
  for (const row of ipQuery.results || []) {
    const userId = Number(row.user_id);
    const ip = cleanText(row.ip);
    if (!Number.isSafeInteger(userId) || userId < 1 || !ip) continue;
    const ips = ipsByUser.get(userId) || [];
    ips.push(ip);
    ipsByUser.set(userId, ips);
  }
  return (query.results || []).map((row) => {
    const associatedIps = ipsByUser.get(Number(row.id)) || [];
    return {
      ...publicAdminUser(row),
      registrationIp: cleanText(row.registration_ip),
      associatedIps,
      associatedIpCount: associatedIps.length,
    };
  });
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
           SELECT id FROM user_devices_mb WHERE user_id = ?
           ORDER BY last_seen_at DESC, id DESC LIMIT 1
         )`,
    ).bind(...deviceFields.map(([, value]) => value), userId));
  }
  const result = await db.batch(statements);
  return result.reduce((total, item) => total + Number(item?.meta?.changes || 0), 0);
}
