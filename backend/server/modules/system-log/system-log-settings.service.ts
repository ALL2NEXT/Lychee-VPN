import type { Env } from "../../infrastructure/runtime/env.ts";
import type { SystemLogCategory } from "../../shared/observability.ts";
import type { SystemLogDetailKey, SystemLogRecordingSettings } from "./system-log.types.ts";
import {
  MAX_ENDPOINT_RECORDING_RULES, SYSTEM_LOG_CATEGORIES, SYSTEM_LOG_DETAIL_KEYS,
  normalizeEndpointRecordingPath, validScheduleTime,
} from "./system-log-settings.domain.ts";
import { readSystemLogRecordingSettings, writeSystemLogRecordingSettings } from "./system-log-settings.repository.ts";

export { readSystemLogRecordingSettings };

export function updateSystemLogSettings(env: Env, incoming: Record<string, unknown>) {
  if (incoming.endpointRecording !== undefined) return updateSystemLogEndpointRecordingSettings(env, incoming.endpointRecording);
  if (incoming.schedule !== undefined) return updateSystemLogRecordingSchedule(env, incoming.schedule);
  if (incoming.detail !== undefined) return updateSystemLogDetailSetting(env, incoming.detail, incoming.enabled);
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
  const settings = await readSystemLogRecordingSettings(env);
  const next = {
    ...settings,
    categories: { ...settings.categories, [category as SystemLogCategory]: enabled },
  };
  await writeSystemLogRecordingSettings(env.CONFIG, next);
  return next;
}

async function updateSystemLogDetailSetting(
  env: Env,
  key: unknown,
  enabled: unknown,
): Promise<SystemLogRecordingSettings> {
  if (!SYSTEM_LOG_DETAIL_KEYS.includes(key as SystemLogDetailKey)) {
    throw new Error("invalid_system_log_detail");
  }
  if (typeof enabled !== "boolean") {
    throw new Error("invalid_system_log_recording_state");
  }
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  const settings = await readSystemLogRecordingSettings(env);
  const next = {
    ...settings,
    details: { ...settings.details, [key as SystemLogDetailKey]: enabled },
  };
  await writeSystemLogRecordingSettings(env.CONFIG, next);
  return next;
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
    const path = normalizeEndpointRecordingPath(rawPath);
    if (!path || typeof enabled !== "boolean") {
      throw new Error("invalid_system_log_endpoint_recording_rule");
    }
    endpointRecording[path] = enabled;
  }
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  const settings = await readSystemLogRecordingSettings(env);
  const next = { ...settings, endpointRecording };
  await writeSystemLogRecordingSettings(env.CONFIG, next);
  return next;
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
  const settings = await readSystemLogRecordingSettings(env);
  const next = {
    ...settings,
    schedule: {
      enabled: schedule.enabled,
      startTime: schedule.startTime,
      endTime: schedule.endTime,
    },
  };
  await writeSystemLogRecordingSettings(env.CONFIG, next);
  return next;
}
