import type { Database } from "../../infrastructure/storage/contracts.ts";
import { normalizeStoredUid } from "../../shared/identifiers.ts";
import { cleanText } from "../../shared/values.ts";
import type { GrowthSample, TrafficSample, ActivitySample } from "./analytics.types.ts";

export async function readGrowthSamples(db: Database, lastDay: string) {
  const query = await db.prepare(
    `SELECT created_day AS dateKey, COUNT(*) AS newUsers
       FROM users_mb
       WHERE created_day <> '' AND created_day <= ?
       GROUP BY created_day
       ORDER BY created_day ASC`,
  ).bind(lastDay).all<GrowthSample>();
  return query.results || [];
}

export async function readTrafficSamples(db: Database, startDate: string, endDate: string) {
  const filters = [];
  const filterValues = [];
  if (startDate) {
    filters.push("usage_day >= ?");
    filterValues.push(startDate);
  }
  if (endDate) {
    filters.push("usage_day <= ?");
    filterValues.push(endDate);
  }
  const trafficStatement = db.prepare(
    `SELECT usage_day AS dateKey,
              SUM(upload_bytes) AS uploadBytes,
              SUM(download_bytes) AS downloadBytes
       FROM user_usage_mb
       ${filters.length > 0 ? `WHERE ${filters.join(" AND ")}` : ""}
       GROUP BY usage_day
       ORDER BY usage_day ASC`,
  );
  const query = filterValues.length > 0
    ? await trafficStatement.bind(...filterValues).all<TrafficSample>()
    : await trafficStatement.all<TrafficSample>();
  return query.results || [];
}

export async function readActivitySamples(db: Database, startDate: string, endDate: string) {
  const filters = [];
  const filterValues = [];
  if (startDate) {
    filters.push("usage_day >= ?");
    filterValues.push(startDate);
  }
  if (endDate) {
    filters.push("usage_day <= ?");
    filterValues.push(endDate);
  }
  const activityStatement = db.prepare(
    `SELECT usage_day AS dateKey, user_id
       FROM user_usage_mb
       WHERE user_id IS NOT NULL
         ${filters.length > 0 ? `AND ${filters.join(" AND ")}` : ""}
       GROUP BY usage_day, user_id
       ORDER BY usage_day ASC`,
  );
  const query = filterValues.length > 0
    ? await activityStatement.bind(...filterValues).all<ActivitySample>()
    : await activityStatement.all<ActivitySample>();
  return query.results || [];
}

export async function readDashboardProfiles(db: Database) {
  const query = await db.prepare(
    `SELECT
         u.uid,
         COALESCE(d.brand, '') AS brand,
         COALESCE(d.android_version, '') AS android_version,
         COALESCE(d.app_version, '') AS app_version
       FROM users_mb u
       LEFT JOIN user_devices_mb d ON d.id = (
         SELECT s.device_row_id FROM user_sessions_mb s
         WHERE s.user_id = u.id AND s.revoked_at IS NULL
           AND s.refresh_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
           AND s.absolute_expires_at > CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
         ORDER BY s.last_used_at DESC, s.id DESC LIMIT 1
       )
       ORDER BY u.created_at DESC`,
  ).all<{ uid: string; brand: string; android_version: string; app_version: string }>();
  return (query.results || []).map((row) => ({
      uid: normalizeStoredUid(row.uid),
      brand: cleanText(row.brand),
      androidVersion: cleanText(row.android_version),
      appVersion: cleanText(row.app_version),
  }));
}
