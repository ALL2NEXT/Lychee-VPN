import type { Env } from "../../infrastructure/runtime/env.ts";
import type { SystemLogCategory } from "../../shared/observability.ts";
import type { SystemLogDetailKey, SystemLogRecordingSettings } from "./system-log.types.ts";
import {
  MAX_ENDPOINT_RECORDING_RULES, SYSTEM_LOG_CATEGORIES, SYSTEM_LOG_DETAIL_KEYS,
  normalizeEndpointRecordingRuleKey, validScheduleTime,
} from "./system-log-settings.domain.ts";
import {
  readSystemLogRecordingSettings, writeSystemLogCategorySetting, writeSystemLogDetailSetting,
  writeSystemLogEndpointRule, writeSystemLogEndpointSnapshot, writeSystemLogSchedule,
} from "./system-log-settings.repository.ts";

export { readSystemLogRecordingSettings };

export function updateSystemLogSettings(env: Env, incoming: Record<string, unknown>) {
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
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  await writeSystemLogCategorySetting(env.CONFIG, category as SystemLogCategory, enabled);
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
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  await writeSystemLogDetailSetting(env.CONFIG, category as SystemLogCategory, key as SystemLogDetailKey, enabled);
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
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  await writeSystemLogEndpointSnapshot(env.CONFIG, endpointRecording);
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
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  await writeSystemLogEndpointRule(env.CONFIG, key, enabled);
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
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  const next = { enabled: schedule.enabled, startTime: schedule.startTime, endTime: schedule.endTime };
  await writeSystemLogSchedule(env.CONFIG, next);
  const saved = await readSystemLogRecordingSettings(env);
  if (JSON.stringify(saved.schedule) !== JSON.stringify(next)) throw new Error("system_log_settings_save_not_confirmed");
  return saved;
}
