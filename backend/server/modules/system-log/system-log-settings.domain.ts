import type { SystemLogDraft, SystemLogCategory } from "../../shared/observability.ts";
import type { SystemLogDetailKey, SystemLogRecordingSchedule, SystemLogRecordingSettings } from "./system-log.types.ts";

export const MAX_ENDPOINT_RECORDING_RULES = 1500;
export const SYSTEM_LOG_CATEGORIES: SystemLogCategory[] = ["request", "outbound"];
export const SYSTEM_LOG_DETAIL_KEYS: SystemLogDetailKey[] = [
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
export const DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS: SystemLogRecordingSettings = {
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

export function normalizeEndpointRecordingPath(value: unknown): string | null {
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

export function normalizeSystemLogRecordingSettings(value: unknown): SystemLogRecordingSettings {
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

export function validScheduleTime(value: unknown): value is string {
  if (typeof value !== "string" || !/^\d{2}:\d{2}$/.test(value)) return false;
  const [hour, minute] = value.split(":").map(Number);
  return hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59;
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

export function isSystemLogEntryRecordingEnabled(settings: SystemLogRecordingSettings, entry: Pick<SystemLogDraft, "category" | "path" | "occurredAt">) {
  if (!SYSTEM_LOG_CATEGORIES.includes(entry.category)) return false;
  if (!settings.categories[entry.category]) return false;
  if (entry.category === "request" && !isSystemLogEndpointRecordingEnabled(settings, entry.path || "/")) return false;
  const occurredAt = entry.occurredAt ? new Date(entry.occurredAt) : new Date();
  return isSystemLogScheduleActive(settings.schedule, occurredAt);
}
