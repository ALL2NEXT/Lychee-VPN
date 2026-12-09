import type { Env } from "../../infrastructure/runtime/env.ts";
import type { SystemLogCategory } from "../../shared/observability.ts";
import { MAX_ENDPOINT_RECORDING_RULES, systemLogEndpointKey } from "./system-log-settings.domain.ts";
import type { SystemLogDetailKey, SystemLogRecordingSettings } from "./system-log.types.ts";

const detailColumns = {
  requestUrl: "request_url",
  requestHeaders: "request_headers",
  requestBody: "request_body",
  responseHeaders: "response_headers",
  responseBody: "response_body",
} satisfies Record<SystemLogDetailKey, string>;
const pathSegments = (path: string) => path.split("/").filter(Boolean);

interface PolicyRow {
  recording_enabled: number;
  details_enabled: number;
  schedule_enabled: number;
  start_time: string;
  end_time: string;
}

type CategoryRow = { category: SystemLogCategory; enabled: number } & Record<typeof detailColumns[SystemLogDetailKey], number>;

export function logsDb(env: Env) {
  if (!env.LOGS_DB) throw new Error("Missing database LOGS_DB");
  return env.LOGS_DB;
}

export async function readSystemLogRecordingSettings(env: Env, requestPath?: string): Promise<SystemLogRecordingSettings> {
  const db = logsDb(env);
  const rules = `SELECT rule_key, enabled
    FROM system_log_endpoint_rules_mb`;
  const [policy, categories, endpointRules] = await db.batch([
    db.prepare(`SELECT recording_enabled, details_enabled, schedule_enabled, start_time, end_time
      FROM system_log_settings_mb WHERE id = 1`),
    db.prepare(`SELECT category, enabled, request_url, request_headers, request_body,
      response_headers, response_body FROM system_log_categories_mb
      WHERE category IN ('request', 'outbound')`),
    requestPath === undefined
      ? db.prepare(`${rules} ORDER BY rule_order, rule_key LIMIT ${MAX_ENDPOINT_RECORDING_RULES}`)
      : requestEndpointRules(env, requestPath),
  ]);
  const row = policy.results[0] as PolicyRow | undefined;
  const directional = new Map((categories.results as CategoryRow[]).map((entry) => [entry.category, entry]));
  const request = directional.get("request");
  const outbound = directional.get("outbound");
  if (!row || !request || !outbound) throw new Error("system_log_settings_missing");
  const detailFlags = (entry: CategoryRow) => ({
    requestUrl: entry.request_url === 1,
    requestHeaders: entry.request_headers === 1,
    requestBody: entry.request_body === 1,
    responseHeaders: entry.response_headers === 1,
    responseBody: entry.response_body === 1,
  });
  return {
    recordingEnabled: row.recording_enabled === 1,
    detailsEnabled: row.details_enabled === 1,
    categories: { request: request.enabled === 1, outbound: outbound.enabled === 1 },
    details: { request: detailFlags(request), outbound: detailFlags(outbound) },
    schedule: { enabled: row.schedule_enabled === 1, startTime: row.start_time, endTime: row.end_time },
    endpointRecording: Object.fromEntries((endpointRules.results as { rule_key: string; enabled: number }[])
      .map((rule) => [rule.rule_key, rule.enabled === 1])),
  };
}

function requestEndpointRules(env: Env, path: string) {
  const key = systemLogEndpointKey("request", path);
  return logsDb(env).prepare(
    `SELECT rule_key, enabled FROM (
      SELECT rule_key, enabled, rule_order FROM system_log_endpoint_rules_mb WHERE rule_key = ?
      UNION ALL
      SELECT rule_key, enabled, rule_order FROM system_log_endpoint_rules_mb
        WHERE category = 'request' AND template_segments = ? AND rule_key <> ?
      UNION ALL
      SELECT rule_key, enabled, rule_order FROM system_log_endpoint_rules_mb
        WHERE category = 'outbound' AND EXISTS (
          SELECT 1 FROM system_log_categories_mb WHERE category = 'outbound' AND enabled = 1
        )
    ) ORDER BY rule_order, rule_key LIMIT ${MAX_ENDPOINT_RECORDING_RULES}`,
  ).bind(key, pathSegments(path).length, key);
}

export async function readLogRetentionDays(env: Env) {
  const days = await logsDb(env).prepare("SELECT retention_days FROM system_log_settings_mb WHERE id = 1")
    .first<number>("retention_days");
  if (!days) throw new Error("system_log_settings_missing");
  return days;
}

export function writeSystemLogMasterSetting(env: Env, setting: "recordingEnabled" | "detailsEnabled", enabled: boolean) {
  const column = setting === "recordingEnabled" ? "recording_enabled" : "details_enabled";
  return logsDb(env).prepare(`UPDATE system_log_settings_mb SET ${column} = ? WHERE id = 1`)
    .bind(Number(enabled)).run();
}

export function writeSystemLogCategorySetting(env: Env, category: SystemLogCategory, enabled: boolean) {
  return logsDb(env).prepare("UPDATE system_log_categories_mb SET enabled = ? WHERE category = ?")
    .bind(Number(enabled), category).run();
}

export function writeSystemLogDetailSetting(env: Env, category: SystemLogCategory, detail: SystemLogDetailKey, enabled: boolean) {
  const column = detailColumns[detail];
  return logsDb(env).prepare(`UPDATE system_log_categories_mb SET ${column} = ? WHERE category = ?`)
    .bind(Number(enabled), category).run();
}

export function writeSystemLogSchedule(env: Env, schedule: SystemLogRecordingSettings["schedule"]) {
  return logsDb(env).prepare(`UPDATE system_log_settings_mb SET schedule_enabled = ?, start_time = ?, end_time = ?
    WHERE id = 1`).bind(Number(schedule.enabled), schedule.startTime, schedule.endTime).run();
}

function ruleValues(key: string, enabled: boolean) {
  const separator = key.indexOf(":");
  const category = key.slice(0, separator);
  const segments = pathSegments(key.slice(separator + 1));
  const templateSegments = segments.some((segment) => /^:[A-Za-z][A-Za-z0-9_]*$/.test(segment))
    ? segments.length : null;
  return { key, category, enabled: Number(enabled), templateSegments };
}

export async function writeSystemLogEndpointRule(env: Env, key: string, enabled: boolean) {
  const { category, templateSegments } = ruleValues(key, enabled);
  const result = await logsDb(env).prepare(
    `INSERT INTO system_log_endpoint_rules_mb (rule_key, category, enabled, template_segments, rule_order)
     SELECT ?, ?, ?, ?, COALESCE((SELECT MAX(rule_order) + 1 FROM system_log_endpoint_rules_mb), 0)
     WHERE EXISTS (SELECT 1 FROM system_log_endpoint_rules_mb WHERE rule_key = ?)
        OR (SELECT COUNT(*) FROM system_log_endpoint_rules_mb) < ?
     ON CONFLICT(rule_key) DO UPDATE SET enabled = excluded.enabled`,
  ).bind(key, category, Number(enabled), templateSegments, key, MAX_ENDPOINT_RECORDING_RULES).run();
  if (!result.meta?.changes) throw new Error("too_many_system_log_endpoint_recording_rules");
}

function endpointSnapshotStatements(env: Env, rules: Record<string, boolean>) {
  const db = logsDb(env);
  const rows = Object.entries(rules).map(([key, enabled]) => ruleValues(key, enabled));
  return [
    db.prepare(`DELETE FROM system_log_endpoint_rules_mb WHERE rule_key NOT IN (SELECT value FROM json_each(?))`)
      .bind(JSON.stringify(Object.keys(rules))),
    db.prepare(
      `INSERT INTO system_log_endpoint_rules_mb (rule_key, category, enabled, template_segments, rule_order)
       SELECT value ->> '$.key', value ->> '$.category', value ->> '$.enabled',
          value ->> '$.templateSegments', key FROM json_each(?) WHERE true
       ON CONFLICT(rule_key) DO UPDATE SET enabled = excluded.enabled, rule_order = excluded.rule_order
       WHERE enabled <> excluded.enabled OR rule_order <> excluded.rule_order`,
    ).bind(JSON.stringify(rows)),
  ];
}

export async function writeSystemLogEndpointSnapshot(env: Env, rules: Record<string, boolean>) {
  await logsDb(env).batch(endpointSnapshotStatements(env, rules));
}

export async function importSystemLogSettings(env: Env, settings: SystemLogRecordingSettings) {
  const db = logsDb(env);
  await db.batch([
    db.prepare(`UPDATE system_log_settings_mb SET recording_enabled = ?, details_enabled = ?, schedule_enabled = ?,
      start_time = ?, end_time = ? WHERE id = 1`)
      .bind(Number(settings.recordingEnabled), Number(settings.detailsEnabled), Number(settings.schedule.enabled),
        settings.schedule.startTime, settings.schedule.endTime),
    ...(["request", "outbound"] as const).map((category) => {
      const details = settings.details[category];
      return db.prepare(`UPDATE system_log_categories_mb SET enabled = ?, request_url = ?, request_headers = ?,
        request_body = ?, response_headers = ?, response_body = ? WHERE category = ?`)
        .bind(Number(settings.categories[category]), Number(details.requestUrl), Number(details.requestHeaders),
          Number(details.requestBody), Number(details.responseHeaders), Number(details.responseBody), category);
    }),
    ...endpointSnapshotStatements(env, settings.endpointRecording),
  ]);
}
