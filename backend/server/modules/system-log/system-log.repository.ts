import type { Env } from "../../infrastructure/runtime/env.ts";
import type { Database } from "../../infrastructure/storage/contracts.ts";
import type { SystemLogCategory, SystemLogDraft, SystemLogHttpCapture } from "../../shared/observability.ts";
import type { SystemLogRecord } from "./system-log.types.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { logsDb, readLogRetentionDays } from "./system-log-settings.repository.ts";
import { truncate } from "../../infrastructure/runtime/observability.ts";
import { SYSTEM_LOG_CATEGORIES } from "./system-log-settings.domain.ts";

const MAX_LOG_DETAILS_LENGTH = 1600;

function normalizeDraft(entry: SystemLogDraft) {
  return {
    occurredAt: truncate(entry.occurredAt || beijingTimestamp(), 40),
    category: entry.category,
    logId: truncate(entry.logId || crypto.randomUUID(), 96),
    requestId: truncate(entry.requestId, 96),
    actor: truncate(entry.actor, 64),
    host: truncate(entry.host, 255),
    method: truncate(entry.method, 16).toUpperCase(),
    path: truncate(entry.path, 300),
    status: Number.isInteger(entry.status) ? Number(entry.status) : null,
    durationMs: Number.isFinite(entry.durationMs) ? Math.max(0, Math.round(Number(entry.durationMs))) : null,
    ip: truncate(entry.ip, 64),
    userUid: truncate(entry.userUid, 64),
    deviceId: truncate(entry.deviceId, 64),
    identitySource: ["login", "session", "registration"].includes(entry.identitySource ?? "")
      ? entry.identitySource : "",
    userAgent: truncate(entry.userAgent, 300),
    message: truncate(entry.message, 300),
    details: truncate(entry.details, MAX_LOG_DETAILS_LENGTH),
  };
}

function splitPayload(serialized: string) {
  const maximumCodeUnits = 64 * 1024;
  const parts: string[] = [];
  for (let start = 0; start < serialized.length;) {
    let end = Math.min(start + maximumCodeUnits, serialized.length);
    if (end < serialized.length) {
      const lastCodeUnit = serialized.charCodeAt(end - 1);
      if (lastCodeUnit >= 0xd800 && lastCodeUnit <= 0xdbff) end -= 1;
    }
    parts.push(serialized.slice(start, end));
    start = end;
  }
  return parts.length ? parts : [""];
}

export async function insertSystemLogEntries(db: Database, entries: SystemLogDraft[], detailsEnabled: boolean) {
  for (const entry of entries) {
    const value = normalizeDraft(entry);
    const statements = [db.prepare(
      `INSERT INTO system_logs_mb (
        log_id, host, occurred_at, category, request_id, actor, method, path,
        status, duration_ms, ip, user_agent, message, details,
        user_uid, device_id, identity_source
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
    ).bind(
      value.logId, value.host, value.occurredAt, value.category, value.requestId, value.actor,
      value.method, value.path, value.status, value.durationMs,
      value.ip, value.userAgent, value.message, value.details,
      value.userUid, value.deviceId, value.identitySource || "",
    )];
    if (detailsEnabled && entry.capture) {
      const parts = splitPayload(JSON.stringify(entry.capture));
      statements.push(...parts.map((content, index) => db.prepare(
        `INSERT INTO system_log_payload_parts_mb (log_id, occurred_at, part_index, part_count, content)
         VALUES (?, ?, ?, ?, ?)`,
      ).bind(value.logId, value.occurredAt, index, parts.length, content)));
    }
    await db.batch(statements);
  }
}

export async function readSystemLogPayload(env: Env, logId: unknown) {
  const id = truncate(logId, 96);
  if (!id) return { ok: true, payload: null as SystemLogHttpCapture | null };
  const db = logsDb(env);
  const result = await db.prepare(
    `SELECT part_index, part_count, content
     FROM system_log_payload_parts_mb
     WHERE log_id = ?
     ORDER BY part_index ASC`,
  ).bind(id).all<{ part_index: number; part_count: number; content: string }>();
  const rows = result.results || [];
  if (!rows.length) return { ok: true, payload: null as SystemLogHttpCapture | null };
  const expectedParts = Number(rows[0].part_count);
  if (!expectedParts || rows.length !== expectedParts ||
      rows.some((row, index) => row.part_index !== index || row.part_count !== expectedParts)) {
    return { ok: false, error: "system_log_payload_incomplete", payload: null as SystemLogHttpCapture | null };
  }
  try {
    const payload = JSON.parse(rows.map((row) => row.content).join("")) as SystemLogHttpCapture;
    return { ok: true, payload };
  } catch {
    return { ok: false, error: "system_log_payload_invalid", payload: null as SystemLogHttpCapture | null };
  }
}

export async function readSystemLogs(
  env: Env,
  filters: {
    category?: string;
    status?: string;
    startDate?: string;
    endDate?: string;
    query?: string;
    endpointPath?: string;
    endpointMethod?: string;
    includeEndpoints?: boolean;
    limit?: number;
    offset?: number;
  } = {},
) {
  const db = logsDb(env);
  const conditions: string[] = [];
  const bindings: (string | number)[] = [];
  const dateTimeRange = (value: string | undefined) => {
    if (!value) return null;
    if (/^\d{4}-\d{2}-\d{2}$/.test(value)) {
      const parsed = new Date(`${value}T00:00:00.000Z`);
      if (Number.isNaN(parsed.getTime()) || parsed.toISOString().slice(0, 10) !== value) return null;
      return { start: `${value}T00:00:00+08:00`, end: nextDate(value) };
    }
    if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value)) return null;
    const parsed = new Date(`${value}:00.000Z`);
    if (Number.isNaN(parsed.getTime()) || parsed.toISOString().slice(0, 16) !== value) return null;
    const nextMinute = new Date(parsed.getTime() + 60_000).toISOString().slice(0, 16);
    return { start: `${value}:00+08:00`, end: `${nextMinute}:00+08:00` };
  };
  const nextDate = (value: string) => {
    const date = new Date(`${value}T00:00:00.000Z`);
    date.setUTCDate(date.getUTCDate() + 1);
    return `${date.toISOString().slice(0, 10)}T00:00:00+08:00`;
  };
  const categories: SystemLogCategory[] = ["request", "outbound"];
  const endpointPath = truncate(filters.endpointPath, 300);
  const endpointMethod = truncate(filters.endpointMethod, 16).toUpperCase();
  if (categories.includes(filters.category as SystemLogCategory)) {
    conditions.push("category = ?");
    bindings.push(filters.category as string);
  } else if (endpointPath) {
    conditions.push("category = ?");
    bindings.push("request");
  } else {
    conditions.push("category IN ('request', 'outbound')");
  }
  if (endpointPath) {
    const endpointPathSegments = endpointPath.split("/");
    const hasTemplateSegment = endpointPathSegments.some((segment) =>
      /^:[A-Za-z][A-Za-z0-9_]*$/.test(segment)
    );
    if (hasTemplateSegment) {
      const likePattern = endpointPathSegments.map((segment) =>
        /^:[A-Za-z][A-Za-z0-9_]*$/.test(segment)
          ? "%"
          : segment.replace(/[!%_]/g, (character) => `!${character}`)
      ).join("/");
      conditions.push("path LIKE ? ESCAPE '!' AND (length(path) - length(replace(path, '/', ''))) = ?");
      bindings.push(likePattern, (endpointPath.match(/\//g) || []).length);
    } else {
      conditions.push("path = ?");
      bindings.push(endpointPath);
    }
    if (endpointMethod) {
      conditions.push("method = ?");
      bindings.push(endpointMethod);
    }
  }
  const statusRanges: Record<string, [number, number]> = {
    success: [200, 299],
    redirect: [300, 399],
    "client-error": [400, 499],
    "server-error": [500, 599],
  };
  if (filters.status === "none") {
    conditions.push("status IS NULL");
  } else if (filters.status && statusRanges[filters.status]) {
    const [minimum, maximum] = statusRanges[filters.status];
    conditions.push("status BETWEEN ? AND ?");
    bindings.push(minimum, maximum);
  }
  const startRange = dateTimeRange(filters.startDate);
  const endRange = dateTimeRange(filters.endDate);
  if (startRange) {
    conditions.push("occurred_at >= ?");
    bindings.push(startRange.start);
  }
  if (endRange) {
    conditions.push("occurred_at < ?");
    bindings.push(endRange.end);
  }
  const query = truncate(filters.query, 100);
  if (query) {
    conditions.push("(message LIKE ? OR path LIKE ? OR details LIKE ? OR ip LIKE ? OR request_id LIKE ? OR user_agent LIKE ? OR user_uid LIKE ? OR device_id LIKE ?)");
    const pattern = `%${query}%`;
    bindings.push(pattern, pattern, pattern, pattern, pattern, pattern, pattern, pattern);
  }
  const where = conditions.length ? `WHERE ${conditions.join(" AND ")}` : "";
  const limit = Math.min(200, Math.max(1, Math.floor(Number(filters.limit) || 100)));
  const offset = Math.min(20000, Math.max(0, Math.floor(Number(filters.offset) || 0)));
  const endpointConditions = ["category IN ('request', 'outbound')"];
  const endpointBindings: string[] = [];
  if (startRange) {
    endpointConditions.push("occurred_at >= ?");
    endpointBindings.push(startRange.start);
  }
  if (endRange) {
    endpointConditions.push("occurred_at < ?");
    endpointBindings.push(endRange.end);
  }
  if (filters.includeEndpoints && !startRange && !endRange) {
    endpointConditions.push("occurred_at >= ?");
    endpointBindings.push(beijingTimestamp(new Date(Date.now() - (await readLogRetentionDays(env)) * 86_400_000)));
  }
  const endpointRowsPromise = filters.includeEndpoints
    ? db.prepare(
      `SELECT category, method, path, COUNT(*) AS request_count
       FROM system_logs_mb WHERE ${endpointConditions.join(" AND ")}
       GROUP BY category, method, path
       ORDER BY category ASC, request_count DESC, method ASC, path ASC`,
    ).bind(...endpointBindings).all<Record<string, unknown>>()
    : Promise.resolve(null);
  const [count, rows, endpointRows] = await Promise.all([
    db.prepare(`SELECT COUNT(*) AS total FROM system_logs_mb ${where}`)
      .bind(...bindings).first<{ total: number }>(),
    db.prepare(
      `SELECT id, log_id, host, occurred_at, category, request_id, actor, method, path,
        status, duration_ms, ip, user_agent, message, details, user_uid, device_id, identity_source
       FROM system_logs_mb ${where}
       ORDER BY occurred_at DESC, id DESC LIMIT ? OFFSET ?`,
    ).bind(...bindings, limit, offset).all<Record<string, unknown>>(),
    endpointRowsPromise,
  ]);
  const records: SystemLogRecord[] = (rows.results || []).map((row) => ({
    id: Number(row.id),
    logId: String(row.log_id || ""),
    host: String(row.host || ""),
    occurredAt: String(row.occurred_at || ""),
    category: row.category as SystemLogCategory,
    requestId: String(row.request_id || ""),
    actor: String(row.actor || ""),
    method: String(row.method || ""),
    path: String(row.path || ""),
    status: row.status == null ? null : Number(row.status),
    durationMs: row.duration_ms == null ? null : Number(row.duration_ms),
    ip: String(row.ip || ""),
    userUid: String(row.user_uid || ""),
    deviceId: String(row.device_id || ""),
    identitySource: String(row.identity_source || ""),
    userAgent: String(row.user_agent || ""),
    message: String(row.message || ""),
    details: String(row.details || ""),
  }));
  const endpointsByCategory: Record<SystemLogCategory, { method: string; path: string; requestCount: number }[]> = {
    request: [],
    outbound: [],
  };
  (endpointRows?.results || []).forEach((row) => {
    const category = row.category === "outbound" ? "outbound" : "request";
    endpointsByCategory[category].push({
      method: String(row.method || "").toUpperCase(),
      path: String(row.path || ""),
      requestCount: Number(row.request_count) || 0,
    });
  });
  const selectedEndpointCategory = categories.includes(filters.category as SystemLogCategory)
    ? filters.category as SystemLogCategory
    : "request";
  return {
    ok: true,
    total: Number(count?.total) || 0,
    limit,
    offset,
    records,
    endpoints: endpointsByCategory[selectedEndpointCategory],
    endpointsByCategory,
  };
}

export async function deleteSystemLogs(env: Env, rawIds: unknown) {
  if (!Array.isArray(rawIds) || rawIds.length < 1 || rawIds.length > 50 ||
    !rawIds.every((id) => typeof id === "number" && Number.isSafeInteger(id) && id > 0)) {
    throw new Error("invalid_system_log_ids");
  }
  const ids = [...new Set(rawIds as number[])];
  const placeholders = ids.map(() => "?").join(", ");
  const db = logsDb(env);
  return deleteLogRows(db, `DELETE FROM system_logs_mb WHERE id IN (${placeholders})`, ids);
}

export async function deleteAllSystemLogs(env: Env) {
  return deleteLogRows(logsDb(env), "DELETE FROM system_logs_mb");
}

async function deleteLogRows(db: Database, sql: string, values: (string | number)[] = []) {
  const statement = db.prepare(sql);
  const [, count] = await db.batch<{ deleted: number }>([
    values.length ? statement.bind(...values) : statement,
    db.prepare("SELECT changes() AS deleted"),
  ]);
  return count.results[0]?.deleted ?? 0;
}

export async function pruneSystemLogs(env: Env) {
  const db = logsDb(env);
  const days = await readLogRetentionDays(env);
  const cutoff = beijingTimestamp(new Date(Date.now() - days * 86_400_000));
  return deleteLogRows(db, "DELETE FROM system_logs_mb WHERE occurred_at < ?", [cutoff]);
}
