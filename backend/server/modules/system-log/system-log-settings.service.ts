import type { Env } from "../../infrastructure/runtime/env.ts";
import type { SystemLogCategory } from "../../shared/observability.ts";
import type { SystemLogDetailKey, SystemLogRecordingSettings } from "./system-log.types.ts";
import {
  MAX_ENDPOINT_RECORDING_RULES, SYSTEM_LOG_CATEGORIES, SYSTEM_LOG_DETAIL_KEYS,
  normalizeEndpointRecordingRuleKey, validScheduleTime,
} from "./system-log-settings.domain.ts";
import {
  readSystemLogRecordingSettings, writeSystemLogCategorySetting, writeSystemLogDetailSetting,
  writeSystemLogEndpointRule, writeSystemLogEndpointSnapshot, writeSystemLogMasterSetting, writeSystemLogSchedule,
} from "./system-log-settings.repository.ts";

export { readSystemLogRecordingSettings };

const REQUEST_POLICY_TIMEOUT_MS = 1_000;

export async function readRequestLogSettings(env: Env, requestPath?: string) {
  if (!env.LOGS_DB) return null;
  let timeout: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      readSystemLogRecordingSettings(env, requestPath),
      new Promise<null>((resolve) => { timeout = setTimeout(() => resolve(null), REQUEST_POLICY_TIMEOUT_MS); }),
    ]);
  } catch {
    return null;
  } finally {
    clearTimeout(timeout);
  }
}

export function updateSystemLogSettings(env: Env, incoming: Record<string, unknown>) {
  for (const field of ["recordingEnabled", "detailsEnabled"] as const) {
    const enabled = incoming[field];
    if (enabled === undefined) continue;
    if (typeof enabled !== "boolean") throw new Error("invalid_system_log_recording_state");
    return writeSystemLogMasterSetting(env, field, enabled).then(() => readSystemLogRecordingSettings(env));
  }
  if (incoming.endpointRule !== undefined) return updateSystemLogEndpointRule(env, incoming.endpointRule, incoming.enabled);
  if (incoming.endpointRecording !== undefined) return updateSystemLogEndpointRecordingSettings(env, incoming.endpointRecording);
  if (incoming.schedule !== undefined) return updateSystemLogRecordingSchedule(env, incoming.schedule);
  if (incoming.detail !== undefined) return updateSystemLogDetailSetting(env, incoming.detail, incoming.enabled, incoming.category);
  return updateSystemLogRecordingSetting(env, incoming.category, incoming.enabled);
}

async function updateSystemLogRecordingSetting(
  env: Env,
  category: unknown,
  enabled: unknown,
): Promise<SystemLogRecordingSettings> {
  if (!SYSTEM_LOG_CATEGORIES.includes(category as SystemLogCategory)) {
    throw new Error("invalid_system_log_category");
  }
  if (typeof enabled !== "boolean") {
    throw new Error("invalid_system_log_recording_state");
  }
  await writeSystemLogCategorySetting(env, category as SystemLogCategory, enabled);
  const saved = await readSystemLogRecordingSettings(env);
  if (saved.categories[category as SystemLogCategory] !== enabled) throw new Error("system_log_settings_save_not_confirmed");
  return saved;
}

async function updateSystemLogDetailSetting(
  env: Env,
  key: unknown,
  enabled: unknown,
  rawCategory?: unknown,
): Promise<SystemLogRecordingSettings> {
  if (!SYSTEM_LOG_DETAIL_KEYS.includes(key as SystemLogDetailKey)) {
    throw new Error("invalid_system_log_detail");
  }
  if (typeof enabled !== "boolean") {
    throw new Error("invalid_system_log_recording_state");
  }
  const category = rawCategory === undefined ? "request" : rawCategory;
  if (!SYSTEM_LOG_CATEGORIES.includes(category as SystemLogCategory)) {
    throw new Error("invalid_system_log_category");
  }
  await writeSystemLogDetailSetting(env, category as SystemLogCategory, key as SystemLogDetailKey, enabled);
  const saved = await readSystemLogRecordingSettings(env);
  if (saved.details[category as SystemLogCategory][key as SystemLogDetailKey] !== enabled) {
    throw new Error("system_log_settings_save_not_confirmed");
  }
  return saved;
}

async function updateSystemLogEndpointRecordingSettings(
  env: Env,
  value: unknown,
): Promise<SystemLogRecordingSettings> {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    throw new Error("invalid_system_log_endpoint_recording_settings");
  }
  const entries = Object.entries(value);
  if (entries.length > MAX_ENDPOINT_RECORDING_RULES) {
    throw new Error("too_many_system_log_endpoint_recording_rules");
  }
  const endpointRecording: Record<string, boolean> = {};
  for (const [rawPath, enabled] of entries) {
    const key = normalizeEndpointRecordingRuleKey(rawPath);
    if (!key || typeof enabled !== "boolean") {
      throw new Error("invalid_system_log_endpoint_recording_rule");
    }
    endpointRecording[key] = enabled;
  }
  await writeSystemLogEndpointSnapshot(env, endpointRecording);
  const saved = await readSystemLogRecordingSettings(env);
  if (Object.entries(endpointRecording).some(([key, value]) => saved.endpointRecording[key] !== value)) {
    throw new Error("system_log_settings_save_not_confirmed");
  }
  return saved;
}

async function updateSystemLogEndpointRule(env: Env, rawKey: unknown, enabled: unknown) {
  const key = normalizeEndpointRecordingRuleKey(rawKey);
  if (!key) throw new Error("invalid_system_log_endpoint_recording_rule");
  if (typeof enabled !== "boolean") throw new Error("invalid_system_log_recording_state");
  await writeSystemLogEndpointRule(env, key, enabled);
  const saved = await readSystemLogRecordingSettings(env);
  if (saved.endpointRecording[key] !== enabled) throw new Error("system_log_settings_save_not_confirmed");
  return saved;
}

async function updateSystemLogRecordingSchedule(
  env: Env,
  value: unknown,
): Promise<SystemLogRecordingSettings> {
  if (!value || typeof value !== "object") {
    throw new Error("invalid_system_log_recording_schedule");
  }
  const schedule = value as Record<string, unknown>;
  if (typeof schedule.enabled !== "boolean" ||
    !validScheduleTime(schedule.startTime) || !validScheduleTime(schedule.endTime) ||
    schedule.startTime === schedule.endTime) {
    throw new Error("invalid_system_log_recording_schedule");
  }
  const next = { enabled: schedule.enabled, startTime: schedule.startTime, endTime: schedule.endTime };
  await writeSystemLogSchedule(env, next);
  const saved = await readSystemLogRecordingSettings(env);
  if (JSON.stringify(saved.schedule) !== JSON.stringify(next)) throw new Error("system_log_settings_save_not_confirmed");
  return saved;
}
