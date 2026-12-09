import type { SystemLogDraft, SystemLogCategory, SystemLogDetailKey, SystemLogDetailSettings } from "../../shared/observability.ts";
import type { SystemLogRecordingSchedule, SystemLogRecordingSettings } from "./system-log.types.ts";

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
export function normalizeEndpointRecordingPath(value: unknown): string | null {
  if (typeof value !== "string" || value.length > 300 || !value.startsWith("/") ||
    value.includes("?") || value.includes("#") || value.includes("\\") ||
    value.includes("*") || value.includes("//") || value.trim() !== value) return null;
  const path = value.replace(/\/+$/, "") || "/";
  if (path === "/") return null;
  return path;
}

export function normalizeEndpointRecordingRuleKey(value: unknown): string | null {
  if (typeof value !== "string") return null;
  const separator = value.indexOf(":");
  const category = separator > 0 ? value.slice(0, separator) : "request";
  const target = separator > 0 ? value.slice(separator + 1) : value;
  if (category === "request") {
    const path = normalizeEndpointRecordingPath(target);
    return path ? `request:${path}` : null;
  }
  if (category !== "outbound" || target.length > 300 || target.trim() !== target ||
    target.includes("?") || target.includes("#") || target.includes("\\") || target.includes("@")) return null;
  try {
    const url = new URL(`https://${target}`);
    if (url.username || url.password || !url.hostname || url.search || url.hash || url.origin === "null") return null;
    const path = url.pathname.replace(/\/+$/, "") || "/";
    const host = url.hostname.toLowerCase() + (url.port ? `:${url.port}` : "");
    const normalized = `${host}${path === "/" ? "" : path}`;
    return normalized.length <= 300 ? `outbound:${normalized}` : null;
  } catch {
    return null;
  }
}

function normalizeEndpointRecordingRules(value: unknown): Record<string, boolean> {
  if (!value || typeof value !== "object" || Array.isArray(value)) return {};
  const rules: Record<string, boolean> = {};
  for (const [rawPath, enabled] of Object.entries(value).slice(0, MAX_ENDPOINT_RECORDING_RULES)) {
    const key = normalizeEndpointRecordingRuleKey(rawPath);
    if (key && typeof enabled === "boolean") rules[key] = enabled;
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

export function systemLogEndpointKey(category: SystemLogCategory, path: string) {
  const normalized = normalizeEndpointRecordingRuleKey(`${category}:${path}`);
  return normalized || `${category}:${path}`;
}

export function isSystemLogEndpointRecordingEnabled(
  settings: SystemLogRecordingSettings,
  category: SystemLogCategory,
  rawPath: string,
) {
  const key = normalizeEndpointRecordingRuleKey(`${category}:${rawPath}`);
  if (!key) return true;
  const matchedRules = Object.entries(settings.endpointRecording || {})
    .filter(([pattern]) => {
      const normalized = normalizeEndpointRecordingRuleKey(pattern);
      if (!normalized || !normalized.startsWith(`${category}:`)) return false;
      const patternTarget = normalized.slice(category.length + 1);
      const pathTarget = key.slice(category.length + 1);
      return endpointRecordingPathMatches(patternTarget, pathTarget);
    })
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
  const detailKeys: SystemLogDetailKey[] = [
    "requestUrl", "requestHeaders", "requestBody", "responseHeaders", "responseBody",
  ];
  const normalizeDetails = (raw: unknown, legacy: Record<string, unknown>, legacyDefaults: boolean): SystemLogDetailSettings => {
    const source = raw && typeof raw === "object" ? raw as Record<string, unknown> : legacy;
    return Object.fromEntries(detailKeys.map((key) => [
      key,
      typeof source[key] === "boolean" ? source[key] : legacyDefaults,
    ])) as SystemLogDetailSettings;
  };
  const hasDirectionalDetails = Boolean(
    details.request && typeof details.request === "object" || details.outbound && typeof details.outbound === "object",
  );
  return {
    recordingEnabled: stored.recordingEnabled !== false,
    detailsEnabled: stored.detailsEnabled !== false,
    categories: {
      request: categories.request !== false,
      outbound: categories.outbound !== false,
    },
    details: {
      request: normalizeDetails(
        hasDirectionalDetails ? details.request : undefined,
        details,
        legacyFullMode,
      ),
      outbound: normalizeDetails(details.outbound, {}, false),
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
  if (!settings.recordingEnabled) return false;
  if (!SYSTEM_LOG_CATEGORIES.includes(entry.category)) return false;
  if (!settings.categories[entry.category]) return false;
  if (!isSystemLogEndpointRecordingEnabled(settings, entry.category, entry.path || "/")) return false;
  const occurredAt = entry.occurredAt ? new Date(entry.occurredAt) : new Date();
  return isSystemLogScheduleActive(settings.schedule, occurredAt);
}
