import type { Database } from "../../infrastructure/storage/contracts.ts";
import { normalizeStoredUid } from "../../shared/identifiers.ts";
import { cleanText } from "../../shared/values.ts";
import { normalizeAndroidSdk, normalizeDeviceId } from "./device.domain.ts";
import type { DeviceInventoryRow, DeviceRelationRow } from "./device.rows.ts";

export async function readDeviceRelations(db: Database, limit: number) {
  const query = await db.prepare(
    `SELECT
         l.user_id,
         l.user_uid AS account_uid,
         u.nickname AS account_nickname,
         u.status AS account_status,
         d.device_id,
         d.brand,
         d.model,
         d.android_version,
         d.android_sdk,
         d.app_version,
         l.first_bound_at,
         l.last_bound_at,
         d.last_seen_at,
         CASE WHEN d.user_id = l.user_id THEN 1 ELSE 0 END AS is_current,
         EXISTS (
           SELECT 1 FROM device_bans_mb b
           WHERE b.device_row_id = d.id AND b.lifted_at IS NULL
         ) AS blocked
       FROM device_account_links_mb l
       JOIN user_devices_mb d ON d.id = l.device_row_id
       LEFT JOIN users_mb u ON u.id = l.user_id
       ORDER BY l.last_bound_at DESC, l.device_row_id DESC
       LIMIT ?`,
  ).bind(limit).all<DeviceRelationRow>();
  return (query.results || []).map((row) => ({
    accountUid: normalizeStoredUid(row.account_uid),
    accountNickname: cleanText(row.account_nickname),
    accountStatus: cleanText(row.account_status) || "deleted",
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
  }));
}

export async function readDeviceInventory(db: Database, limit: number) {
  const query = await db.prepare(
    `WITH link_stats AS (
         SELECT
           device_row_id,
           COUNT(*) AS historical_account_count,
           GROUP_CONCAT(user_uid) AS linked_uids
         FROM device_account_links_mb
         GROUP BY device_row_id
       ), active_bans AS (
         SELECT
           device_row_id,
           COUNT(*) AS active_ban_count,
           GROUP_CONCAT(source_uid || ':' || reason) AS active_bans
         FROM device_bans_mb
         WHERE lifted_at IS NULL
         GROUP BY device_row_id
       )
       SELECT
         d.device_id,
         d.brand,
         d.model,
         d.android_version,
         d.android_sdk,
         d.app_version,
         d.created_at,
         d.last_seen_at,
         u.uid AS current_uid,
         u.status AS current_account_status,
         COALESCE(l.historical_account_count, 0) AS historical_account_count,
         COALESCE(l.linked_uids, '') AS linked_uids,
         COALESCE(b.active_ban_count, 0) AS active_ban_count,
         COALESCE(b.active_bans, '') AS active_bans
       FROM user_devices_mb d
       LEFT JOIN users_mb u ON u.id = d.user_id
       LEFT JOIN link_stats l ON l.device_row_id = d.id
       LEFT JOIN active_bans b ON b.device_row_id = d.id
       ORDER BY d.last_seen_at DESC, d.id DESC
       LIMIT ?`,
  ).bind(limit).all<DeviceInventoryRow>();
  return (query.results || []).map((row) => ({
    deviceId: normalizeDeviceId(row.device_id),
    currentUid: normalizeStoredUid(row.current_uid) || null,
    currentAccountStatus: cleanText(row.current_account_status) || null,
    blocked: Number(row.active_ban_count) > 0,
    activeBanCount: Number(row.active_ban_count) || 0,
    activeBans: cleanText(row.active_bans).split(",").filter(Boolean),
    historicalAccountCount: Number(row.historical_account_count) || 0,
    linkedUids: cleanText(row.linked_uids).split(",").filter(Boolean),
    brand: cleanText(row.brand),
    model: cleanText(row.model),
    androidVersion: cleanText(row.android_version),
    androidSdk: normalizeAndroidSdk(row.android_sdk),
    appVersion: cleanText(row.app_version),
    createdAt: cleanText(row.created_at),
    lastSeenAt: cleanText(row.last_seen_at),
  }));
}
