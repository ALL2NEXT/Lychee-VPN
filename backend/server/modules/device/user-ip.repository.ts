import { beijingTimestamp } from "../../shared/time.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import type { RequestUserIdentity } from "../../shared/observability.ts";
import { normalizeStoredUid } from "../../shared/identifiers.ts";
import { normalizeDeviceId } from "./device.domain.ts";
import { normalizeClientIp } from "../../infrastructure/http/client-ip.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";

interface UserIpRelationRow {
  parent_key: string;
  child_count: number;
  group_user_count: number;
  group_device_count: number;
  group_ip_count: number;
  group_request_count: number;
  group_subscription_count: number;
  group_login_count: number;
  group_first_seen_at: string;
  group_last_seen_at: string;
  user_uid: string;
  device_id: string;
  ip: string;
  nickname: string | null;
  account_status: string | null;
  first_seen_at: string;
  last_seen_at: string;
  request_count: number;
  subscription_count: number;
  login_count: number;
}

export async function recordUserIpRelation(
  env: Env,
  identity: RequestUserIdentity | null,
  request: { ip: string; occurredAt: string; isSubscription: boolean; status: number },
) {
  // Successful requests with an authenticated account and its currently bound device only.
  if (!env.USERS_DB || !identity || request.status < 200 || request.status >= 300) return;
  const ip = normalizeClientIp(request.ip);
  const uid = normalizeStoredUid(identity.uid);
  const deviceId = normalizeDeviceId(identity.deviceId);
  const eventTime = new Date(request.occurredAt);
  if (!ip || !uid || !deviceId || !Number.isInteger(identity.userId) || identity.userId <= 0 ||
      !Number.isFinite(eventTime.getTime())) return;
  const time = eventTime.getTime();
  try {
    const db = usersDb(env);
    await db.batch([
      db.prepare(`INSERT INTO ip_addresses_mb(ip,ip_type,first_seen_at,last_seen_at) VALUES(?,?,?,?)
        ON CONFLICT(ip) DO UPDATE SET first_seen_at=MIN(first_seen_at,excluded.first_seen_at),
        last_seen_at=MAX(last_seen_at,excluded.last_seen_at)`).bind(ip, ip.includes(":") ? 6 : 4, time, time),
      db.prepare(`INSERT INTO account_device_ip_relations_mb
        (user_id,device_id,ip_id,first_seen_at,last_seen_at,request_count,login_count,subscription_count)
        SELECT u.id,d.id,a.id,?,?,1,?,? FROM users_mb u JOIN user_devices_mb d ON d.device_id=?
        JOIN ip_addresses_mb a ON a.ip=? WHERE u.id=? AND u.uid=?
          AND EXISTS (SELECT 1 FROM user_sessions_mb s WHERE s.user_id=u.id AND s.device_row_id=d.id
            AND (? IS NULL OR s.id=?))
        ON CONFLICT(user_id,device_id,ip_id) DO UPDATE SET
        first_seen_at=MIN(first_seen_at,excluded.first_seen_at),last_seen_at=MAX(last_seen_at,excluded.last_seen_at),
        request_count=request_count+1,login_count=login_count+excluded.login_count,
        subscription_count=subscription_count+excluded.subscription_count`)
        .bind(time,time,Number(identity.source === "login"),Number(request.isSubscription),
          deviceId,ip,identity.userId,uid,identity.sessionId ?? null,identity.sessionId ?? null),
    ]);
  } catch {
    console.error(JSON.stringify({ message: "user_ip_link_write_failed" }));
  }
}

export async function readUserIpRelations(
  env: Env,
  filters: {
    ip?: string;
    uid?: string;
    deviceId?: string;
    q?: string;
    direction?: string;
    limit?: number;
    offset?: number;
  } = {},
) {
  const ip = normalizeClientIp(filters.ip);
  const uid = normalizeStoredUid(filters.uid);
  const deviceId = normalizeDeviceId(filters.deviceId);
  const search = typeof filters.q === "string" ? filters.q.trim().slice(0, 100) : "";
  const direction = filters.direction === "user" || filters.direction === "device" ? filters.direction : "ip";
  const parentColumn = direction === "user" ? "user_uid" : direction === "device" ? "device_id" : "ip";
  if (filters.ip?.trim() && !ip) throw new Error("invalid_ip");
  if (filters.uid?.trim() && !uid) throw new Error("invalid_uid");
  if (filters.deviceId?.trim() && !deviceId) throw new Error("invalid_device_id");
  const limit = Number.isFinite(filters.limit)
    ? Math.min(200, Math.max(1, Math.floor(filters.limit!))) : 50;
  const offset = Number.isFinite(filters.offset)
    ? Math.min(1_000_000, Math.max(0, Math.floor(filters.offset!))) : 0;
  const conditions: string[] = [];
  const bindings: string[] = [];
  if (ip) {
    conditions.push("ip = ?");
    bindings.push(ip);
  }
  if (uid) {
    conditions.push("user_uid = ?");
    bindings.push(uid);
  }
  if (deviceId) {
    conditions.push("device_id = ?");
    bindings.push(deviceId);
  }
  if (search) {
    const escapedSearch = search.replace(/[\\%_]/g, (character) => `\\${character}`);
    const searchConditions = [
      "user_uid LIKE ? ESCAPE '\\' COLLATE NOCASE",
      "user_uid IN (SELECT uid FROM users_mb WHERE nickname LIKE ? ESCAPE '\\' COLLATE NOCASE)",
      "device_id LIKE ? ESCAPE '\\' COLLATE NOCASE",
    ];
    const normalizedSearchIp = normalizeClientIp(search);
    if (normalizedSearchIp) {
      searchConditions.unshift("ip = ?");
      bindings.push(normalizedSearchIp);
    }
    conditions.push(`(${searchConditions.join(" OR ")})`);
    bindings.push(`%${escapedSearch}%`, `%${escapedSearch}%`, `%${escapedSearch}%`);
  }
  const eligibleLinks = `eligible_links AS (
    SELECT user_uid, device_id, ip, first_seen_at, last_seen_at,
      request_count, subscription_count, login_count
    FROM relation_details
    ${conditions.length ? `WHERE ${conditions.join(" AND ")}` : ""}
  )`;
  const parentGroups = `parent_groups AS (
    SELECT ${parentColumn} AS parent_key, COUNT(*) AS child_count,
      COUNT(DISTINCT user_uid) AS group_user_count,
      COUNT(DISTINCT device_id) AS group_device_count,
      COUNT(DISTINCT ip) AS group_ip_count,
      SUM(request_count) AS group_request_count,
      SUM(subscription_count) AS group_subscription_count,
      SUM(login_count) AS group_login_count,
      MIN(first_seen_at) AS group_first_seen_at,
      MAX(last_seen_at) AS group_last_seen_at
    FROM eligible_links
    GROUP BY ${parentColumn}
  )`;
  const db = usersDb(env);
  const results = await db.batch([
    db.prepare(
      `WITH ${eligibleLinks}, ${parentGroups}
       SELECT COUNT(*) AS group_count,
         (SELECT COUNT(*) FROM eligible_links) AS relation_count,
         (SELECT COUNT(DISTINCT ip) FROM eligible_links) AS ip_count,
         (SELECT COUNT(DISTINCT user_uid) FROM eligible_links) AS user_count,
         (SELECT COUNT(DISTINCT device_id) FROM eligible_links) AS device_count,
         (SELECT COALESCE(SUM(request_count), 0) FROM eligible_links) AS request_count,
         (SELECT COALESCE(SUM(subscription_count), 0) FROM eligible_links) AS subscription_count,
         (SELECT COALESCE(SUM(login_count), 0) FROM eligible_links) AS login_count
       FROM parent_groups`,
    ).bind(...bindings),
    db.prepare(
      `WITH ${eligibleLinks}, ${parentGroups}, page_groups AS (
         SELECT parent_key, child_count, group_request_count, group_subscription_count,
           group_login_count, group_first_seen_at, group_last_seen_at,
           group_user_count, group_device_count, group_ip_count
         FROM parent_groups
         ORDER BY group_last_seen_at DESC, parent_key ASC LIMIT ? OFFSET ?
       )
       SELECT page_groups.parent_key, page_groups.child_count,
         page_groups.group_request_count, page_groups.group_subscription_count,
         page_groups.group_login_count, page_groups.group_first_seen_at,
         page_groups.group_last_seen_at, page_groups.group_user_count,
         page_groups.group_device_count, page_groups.group_ip_count,
         links.ip, links.user_uid, links.device_id,
         users_mb.nickname, users_mb.status AS account_status,
         links.first_seen_at, links.last_seen_at,
         links.request_count, links.subscription_count, links.login_count
       FROM page_groups
       JOIN eligible_links links ON links.${parentColumn} = page_groups.parent_key
       LEFT JOIN users_mb ON users_mb.uid = links.user_uid
       ORDER BY page_groups.group_last_seen_at DESC, page_groups.parent_key ASC,
         links.request_count DESC, links.last_seen_at DESC,
         links.user_uid ASC, links.device_id ASC, links.ip ASC`,
    ).bind(...bindings, limit, offset),
  ]);
  const stats = results[0].results?.[0] as Record<string, number | null> | undefined;
  const rows = results[1].results as unknown as UserIpRelationRow[] | undefined;
  const groups = new Map<string, {
    key: string;
    ip: string;
    userUid: string;
    deviceId: string;
    nickname: string;
    accountStatus: string;
    childCount: number;
    relationCount: number;
    userCount: number;
    deviceCount: number;
    ipCount: number;
    requestCount: number;
    subscriptionCount: number;
    loginCount: number;
    firstSeenAt: string;
    lastSeenAt: string;
    relations: Array<Record<string, string | number>>;
  }>();
  for (const row of rows || []) {
    let group = groups.get(row.parent_key);
    if (!group) {
      group = {
        key: row.parent_key,
        ip: direction === "ip" ? row.parent_key : "",
        userUid: direction === "user" ? row.parent_key : "",
        deviceId: direction === "device" ? row.parent_key : "",
        nickname: direction === "user" ? row.nickname || "" : "",
        accountStatus: direction === "user" ? row.account_status || "deleted" : "",
        childCount: Number(row.child_count) || 0,
        relationCount: Number(row.child_count) || 0,
        userCount: Number(row.group_user_count) || 0,
        deviceCount: Number(row.group_device_count) || 0,
        ipCount: Number(row.group_ip_count) || 0,
        requestCount: Number(row.group_request_count) || 0,
        subscriptionCount: Number(row.group_subscription_count) || 0,
        loginCount: Number(row.group_login_count) || 0,
        firstSeenAt: row.group_first_seen_at,
        lastSeenAt: row.group_last_seen_at,
        relations: [],
      };
      groups.set(row.parent_key, group);
    }
    group.relations.push({
      ip: row.ip,
      userUid: row.user_uid,
      nickname: row.nickname || "",
      accountStatus: row.account_status || "deleted",
      deviceId: row.device_id,
      firstSeenAt: row.first_seen_at,
      lastSeenAt: row.last_seen_at,
      requestCount: Number(row.request_count),
      subscriptionCount: Number(row.subscription_count),
      loginCount: Number(row.login_count),
    });
  }
  const relations = Array.from(groups.values()).flatMap((group) => group.relations);
  return {
    ok: true,
    direction,
    total: Number(stats?.group_count) || 0,
    limit,
    offset,
    stats: {
      relationCount: Number(stats?.relation_count) || 0,
      userCount: Number(stats?.user_count) || 0,
      deviceCount: Number(stats?.device_count) || 0,
      ipCount: Number(stats?.ip_count) || 0,
      requestCount: Number(stats?.request_count) || 0,
      subscriptionCount: Number(stats?.subscription_count) || 0,
      loginCount: Number(stats?.login_count) || 0,
    },
    groups: Array.from(groups.values()),
    relations,
    generatedAt: beijingTimestamp(),
  };
}

export async function pruneUserIpRelations(env: Env, now = Date.now()) {
  if (!env.USERS_DB) return;
  const db = usersDb(env);
  const day = 86_400_000;
  await db.batch([
    db.prepare("DELETE FROM account_device_ip_relations_mb WHERE last_seen_at < ?").bind(now - 365 * day),
    db.prepare("DELETE FROM ip_addresses_mb WHERE NOT EXISTS (SELECT 1 FROM account_device_ip_relations_mb WHERE ip_id=ip_addresses_mb.id)"),
  ]);
}
