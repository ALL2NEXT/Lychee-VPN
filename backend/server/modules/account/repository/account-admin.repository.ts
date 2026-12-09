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
      `SELECT user_uid, ip, COUNT(DISTINCT device_id) AS device_count,
          SUM(request_count) AS request_count,
          SUM(subscription_count) AS subscription_count,
          SUM(login_count) AS login_count,
          MIN(first_seen_at) AS first_seen_at,
          MAX(last_seen_at) AS last_seen_at
       FROM account_device_ip_stats_mb
       GROUP BY user_uid, ip
       ORDER BY user_uid ASC, last_seen_at DESC, ip ASC`,
    ).all<{
      user_uid: string;
      ip: string;
      device_count: number;
      request_count: number;
      subscription_count: number;
      login_count: number;
      first_seen_at: string;
      last_seen_at: string;
    }>(),
  ]);
  const relationsByUser = new Map<string, Array<Record<string, string | number>>>();
  for (const row of ipQuery.results || []) {
    const userUid = cleanText(row.user_uid);
    const ip = cleanText(row.ip);
    if (!userUid || !ip) continue;
    const relations = relationsByUser.get(userUid) || [];
    relations.push({
      ip,
      deviceCount: Number(row.device_count) || 0,
      requestCount: Number(row.request_count) || 0,
      subscriptionCount: Number(row.subscription_count) || 0,
      loginCount: Number(row.login_count) || 0,
      firstSeenAt: cleanText(row.first_seen_at),
      lastSeenAt: cleanText(row.last_seen_at),
    });
    relationsByUser.set(userUid, relations);
  }
  return (query.results || []).map((row) => {
    const associatedIpDetails = relationsByUser.get(cleanText(row.uid)) || [];
    const associatedIps = associatedIpDetails.map((relation) => String(relation.ip));
    return {
      ...publicAdminUser(row),
      registrationIp: cleanText(row.registration_ip),
      associatedIps,
      associatedIpCount: associatedIps.length,
      associatedIpDetails,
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
