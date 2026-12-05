import type { Env } from "../../infrastructure/runtime/env.ts";
import type { ConfigStore } from "../../infrastructure/storage/contracts.ts";
import { normalizeSystemLogRecordingSettings } from "./system-log-settings.domain.ts";
import type { SystemLogRecordingSettings } from "./system-log.types.ts";

export const SYSTEM_LOG_SETTINGS_KEY = "system-log-settings:v1";

export async function readSystemLogRecordingSettings(env: Env): Promise<SystemLogRecordingSettings> {
  const stored = await env.CONFIG?.get<unknown>(SYSTEM_LOG_SETTINGS_KEY, "json");
  return normalizeSystemLogRecordingSettings(stored);
}

export function writeSystemLogRecordingSettings(config: ConfigStore, settings: SystemLogRecordingSettings) {
  return config.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify(settings));
}
