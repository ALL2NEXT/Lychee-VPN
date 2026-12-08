import type { Env } from "../../infrastructure/runtime/env.ts";
import type { ConfigStore } from "../../infrastructure/storage/contracts.ts";
import type { SystemLogCategory } from "../../shared/observability.ts";
import { normalizeSystemLogRecordingSettings } from "./system-log-settings.domain.ts";
import type { SystemLogDetailKey, SystemLogRecordingSettings } from "./system-log.types.ts";

// Read the original aggregate key for existing installs; v2 writes each setting independently.
export const SYSTEM_LOG_SETTINGS_KEY = "system-log-settings:v1";
const PATCH_PREFIX = "system-log-settings:v2:";
const ENDPOINT_RULE_PREFIX = `${PATCH_PREFIX}endpoint:`;
const ENDPOINT_SNAPSHOT_KEY = `${PATCH_PREFIX}endpoints`;
const CATEGORIES: SystemLogCategory[] = ["request", "outbound"];
const DETAILS: SystemLogDetailKey[] = [
  "requestUrl", "requestHeaders", "requestBody", "responseHeaders", "responseBody",
];

function encodeRule(value: string) {
  const bytes = new TextEncoder().encode(value);
  let binary = "";
  for (let offset = 0; offset < bytes.length; offset += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(offset, Math.min(offset + 0x8000, bytes.length)));
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function decodeRule(value: string) {
  try {
    const binary = atob(value.replace(/-/g, "+").replace(/_/g, "/"));
    const bytes = Uint8Array.from(binary, (character) => character.charCodeAt(0));
    return new TextDecoder().decode(bytes);
  } catch {
    return "";
  }
}

async function readJson<T>(config: ConfigStore | undefined, key: string): Promise<T | null> {
  if (!config) return null;
  try {
    return await config.get<T>(key, "json");
  } catch {
    return null;
  }
}

export async function readSystemLogRecordingSettings(env: Env): Promise<SystemLogRecordingSettings> {
  const config = env.CONFIG;
  const stored = await readJson<unknown>(config, SYSTEM_LOG_SETTINGS_KEY);
  const settings = normalizeSystemLogRecordingSettings(stored);
  if (!config) return settings;

  const keys = [
    ...CATEGORIES.map((category) => `${PATCH_PREFIX}category:${category}`),
    ...CATEGORIES.flatMap((category) => DETAILS.map((detail) => `${PATCH_PREFIX}detail:${category}:${detail}`)),
    `${PATCH_PREFIX}schedule`, ENDPOINT_SNAPSHOT_KEY,
  ];
  const values = await Promise.all(keys.map((key) => readJson<unknown>(config, key)));
  CATEGORIES.forEach((category, index) => {
    if (typeof values[index] === "boolean") settings.categories[category] = values[index] as boolean;
  });
  let index = CATEGORIES.length;
  CATEGORIES.forEach((category) => DETAILS.forEach((detail) => {
    const value = values[index++];
    if (typeof value === "boolean") settings.details[category][detail] = value;
  }));
  const schedule = values[index++];
  if (schedule && typeof schedule === "object" && !Array.isArray(schedule)) {
    settings.schedule = normalizeSystemLogRecordingSettings({ schedule }).schedule;
  }
  const endpointSnapshot = values[index++];
  if (endpointSnapshot && typeof endpointSnapshot === "object" && !Array.isArray(endpointSnapshot)) {
    settings.endpointRecording = normalizeSystemLogRecordingSettings({ endpointRecording: endpointSnapshot }).endpointRecording;
  }

  if (config.listKeys) {
    const endpointKeys = await config.listKeys(ENDPOINT_RULE_PREFIX);
    const rules = await Promise.all(endpointKeys.map(async (key) => ({
      name: key.slice(ENDPOINT_RULE_PREFIX.length),
      value: await readJson<unknown>(config, key),
    })));
    for (const rule of rules) {
      const decoded = decodeRule(rule.name);
      if (decoded && typeof rule.value === "boolean") settings.endpointRecording[decoded] = rule.value;
    }
  }
  return normalizeSystemLogRecordingSettings(settings);
}

export async function writeSystemLogSettingValue(config: ConfigStore, key: string, value: unknown) {
  await config.put(key, JSON.stringify(value));
}

export function writeSystemLogCategorySetting(config: ConfigStore, category: SystemLogCategory, enabled: boolean) {
  return writeSystemLogSettingValue(config, `${PATCH_PREFIX}category:${category}`, enabled);
}

export function writeSystemLogDetailSetting(
  config: ConfigStore,
  category: SystemLogCategory,
  detail: SystemLogDetailKey,
  enabled: boolean,
) {
  return writeSystemLogSettingValue(config, `${PATCH_PREFIX}detail:${category}:${detail}`, enabled);
}

export function writeSystemLogSchedule(config: ConfigStore, schedule: SystemLogRecordingSettings["schedule"]) {
  return writeSystemLogSettingValue(config, `${PATCH_PREFIX}schedule`, schedule);
}

export async function writeSystemLogEndpointRule(config: ConfigStore, key: string, enabled: boolean) {
  await config.put(`${ENDPOINT_RULE_PREFIX}${encodeRule(key)}`, JSON.stringify(enabled));
}

export async function writeSystemLogEndpointSnapshot(config: ConfigStore, rules: Record<string, boolean>) {
  await config.put(ENDPOINT_SNAPSHOT_KEY, JSON.stringify(rules));
}
