import type { Env } from "../../infrastructure/runtime/env.ts";
import type { ConfigStore } from "../../infrastructure/storage/contracts.ts";
import { DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS, normalizeSystemLogRecordingSettings } from "./system-log-settings.domain.ts";
import type { SystemLogRecordingSettings } from "./system-log.types.ts";

export const SYSTEM_LOG_SETTINGS_KEY = "lychee:system-log-settings:v1";
const LEGACY_SYSTEM_LOG_SETTINGS_KEY = "chimera:system-log-settings:v1";

export async function readSystemLogRecordingSettings(env: Env): Promise<SystemLogRecordingSettings> {
  if (!env.CONFIG) {
    return {
      ...DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS,
      categories: { ...DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS.categories },
      details: { ...DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS.details },
      schedule: { ...DEFAULT_SYSTEM_LOG_RECORDING_SETTINGS.schedule },
    };
  }
  const current = await env.CONFIG.get<unknown>(SYSTEM_LOG_SETTINGS_KEY, "json");
  if (current !== null && current !== undefined) {
    return normalizeSystemLogRecordingSettings(current);
  }
  const legacy = await env.CONFIG.get<unknown>(LEGACY_SYSTEM_LOG_SETTINGS_KEY, "json");
  const normalized = normalizeSystemLogRecordingSettings(legacy);
  if (legacy !== null && legacy !== undefined) {
    await env.CONFIG.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify(normalized));
  }
  return normalized;
}

export function writeSystemLogRecordingSettings(config: ConfigStore, settings: SystemLogRecordingSettings) {
  return config.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify(settings));
}
