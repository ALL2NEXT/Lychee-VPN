import type { Env } from "../../infrastructure/runtime/env.ts";
import type { SystemLogCategory } from "../../shared/observability.ts";
import type { SystemLogDetailKey, SystemLogRecordingSchedule, SystemLogRecordingSettings } from "./system-log.types.ts";

export const SYSTEM_LOG_SETTINGS_KEY = "chimera:system-log-settings:v1";

const MAX_ENDPOINT_RECORDING_RULES = 1500;
export const SYSTEM_LOG_CATEGORIES: SystemLogCategory[] = ["request", "outbound"];
const SYSTEM_LOG_DETAIL_KEYS: SystemLogDetailKey[] = [
  "requestUrl",
  "requestHeaders",
  "requestBody",
  "responseHeaders",
  "responseBody",
];
const BEIJING_TIME_FORMATTER = new Intl.DateTimeFormat("en-GB", {
  timeZone: "Asia/Shanghai",
  hourCycle: "h23",
  hour: "2-digit",
  minute: "2-digit",
});
const DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS: SystemLogRecordingSettings = {
  categories: { request: true, outbound: true },
  details: {
    requestUrl: false,
    requestHeaders: false,
    requestBody: false,
    responseHeaders: false,
    responseBody: false,
  },
  schedule: { enabled: false, startTime: "00:00", endTime: "23:59" },
  endpointRecording: {},
};

function normalizeEndpointRecordingPath(value: unknown): string | null {
  if (typeof value !== "string" || value.length > 300 || !value.startsWith("/") ||
    value.includes("?") || value.includes("#") || value.includes("\\") ||
    value.includes("*") || value.includes("//") || value.trim() !== value) return null;
  const path = value.replace(/\/+$/, "") || "/";
  if (path === "/") return null;
  return path;
}

function normalizeEndpointRecordingRules(value: unknown): Record<string, boolean> {
  if (!value || typeof value !== "object" || Array.isArray(value)) return {};
  const rules: Record<string, boolean> = {};
  for (const [rawPath, enabled] of Object.entries(value).slice(0, MAX_ENDPOINT_RECORDING_RULES)) {
    const path = normalizeEndpointRecordingPath(rawPath);
    if (path && typeof enabled === "boolean") rules[path] = enabled;
  }
  return rules;
}

function endpointRecordingPathMatches(pattern: string, path: string) {
  const patternSegments = pattern.split("/").filter(Boolean);
  const pathSegments = path.split("/").filter(Boolean);
  return patternSegments.length === pathSegments.length && patternSegments.every((segment, index) =>
    /^:[A-Za-z][A-Za-z0-9_]*$/.test(segment) ? Boolean(pathSegments[index]) : segment === pathSegments[index]
  );
}

export function isSystemLogEndpointRecordingEnabled(settings: SystemLogRecordingSettings, rawPath: string) {
  const path = normalizeEndpointRecordingPath(rawPath);
  if (!path) return true;
  const matchedRules = Object.entries(settings.endpointRecording || {})
    .filter(([pattern]) => endpointRecordingPathMatches(pattern, path))
    .sort(([left], [right]) => {
      const staticSegments = (value: string) => value.split("/").filter(Boolean)
        .filter((segment) => !/^:[A-Za-z][A-Za-z0-9_]*$/.test(segment)).length;
      return staticSegments(right) - staticSegments(left);
    });
  return matchedRules.length ? matchedRules[0][1] : true;
}

function normalizeSystemLogRecordingSettings(value: unknown): SystemLogRecordingSettings {
  const stored = value && typeof value === "object"
    ? value as Record<string, unknown>
    : {};
  const categories = stored.categories && typeof stored.categories === "object"
    ? stored.categories as Record<string, unknown>
    : stored;
  const schedule = stored.schedule && typeof stored.schedule === "object"
    ? stored.schedule as Record<string, unknown>
    : {};
  const details = stored.details && typeof stored.details === "object"
    ? stored.details as Record<string, unknown>
    : {};
  const legacyFullMode = stored.mode === "full";
  const startTime = validScheduleTime(schedule.startTime) ? schedule.startTime : "00:00";
  const endTime = validScheduleTime(schedule.endTime) ? schedule.endTime : "23:59";
  return {
    categories: {
      request: categories.request !== false,
      outbound: categories.outbound !== false,
    },
    details: {
      requestUrl: typeof details.requestUrl === "boolean" ? details.requestUrl : legacyFullMode,
      requestHeaders: typeof details.requestHeaders === "boolean" ? details.requestHeaders : legacyFullMode,
      requestBody: typeof details.requestBody === "boolean" ? details.requestBody : legacyFullMode,
      responseHeaders: typeof details.responseHeaders === "boolean" ? details.responseHeaders : legacyFullMode,
      responseBody: typeof details.responseBody === "boolean" ? details.responseBody : legacyFullMode,
    },
    endpointRecording: normalizeEndpointRecordingRules(stored.endpointRecording),
    schedule: {
      enabled: schedule.enabled === true && startTime !== endTime,
      startTime,
      endTime,
    },
  };
}

function validScheduleTime(value: unknown): value is string {
  if (typeof value !== "string" || !/^\d{2}:\d{2}$/.test(value)) return false;
  const [hour, minute] = value.split(":").map(Number);
  return hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59;
}

export async function readSystemLogRecordingSettings(env: Env): Promise<SystemLogRecordingSettings> {
  if (!env.CONFIG) {
    return {
      ...DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS,
      categories: { ...DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS.categories },
      details: { ...DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS.details },
      schedule: { ...DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS.schedule },
    };
  }
  const stored = await env.CONFIG.get<unknown>(SYSTEM_LOG_SETTINGS_KEY, "json");
  return normalizeSystemLogRecordingSettings(stored);
}

export async function updateSystemLogRecordingSetting(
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
  await env.CONFIG.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify(next));
  return next;
}

export async function updateSystemLogDetailSetting(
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
  await env.CONFIG.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify(next));
  return next;
}

export async function updateSystemLogEndpointRecordingSettings(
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
  await env.CONFIG.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify(next));
  return next;
}

export async function updateSystemLogRecordingSchedule(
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
  await env.CONFIG.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify(next));
  return next;
}

export function isSystemLogScheduleActive(
  schedule: SystemLogRecordingSchedule,
  date = new Date(),
) {
  if (!schedule.enabled) return true;
  if (!Number.isFinite(date.getTime())) return false;
  if (!validScheduleTime(schedule.startTime) || !validScheduleTime(schedule.endTime) ||
    schedule.startTime === schedule.endTime) return false;

  const timeParts = BEIJING_TIME_FORMATTER.formatToParts(date);
  const hour = Number(timeParts.find((part) => part.type === "hour")?.value);
  const minute = Number(timeParts.find((part) => part.type === "minute")?.value);
  const currentMinute = hour * 60 + minute;
  const [startHour, startMinute] = schedule.startTime.split(":").map(Number);
  const [endHour, endMinute] = schedule.endTime.split(":").map(Number);
  const start = startHour * 60 + startMinute;
  const end = endHour * 60 + endMinute;

  return start < end
    ? currentMinute >= start && currentMinute < end
    : currentMinute >= start || currentMinute < end;
}
