import type { Env } from "../../infrastructure/runtime/env.ts";
import { formatError } from "../../infrastructure/runtime/observability.ts";
import type { SystemLogDraft, SystemLogRecordingSettings } from "../../shared/observability.ts";
import { isSystemLogEntryRecordingEnabled } from "./system-log-settings.domain.ts";
import { insertSystemLogEntries, pruneSystemLogs as pruneLogs } from "./system-log.repository.ts";

export { deleteAllSystemLogs, deleteSystemLogs, readSystemLogPayload, readSystemLogs } from "./system-log.repository.ts";

export async function writeSystemLogs(env: Env, entries: SystemLogDraft[], settings: SystemLogRecordingSettings | null) {
  if (!entries.length || !env.LOGS_DB || !settings) return;
  try {
    const enabledEntries = entries.filter((entry) => isSystemLogEntryRecordingEnabled(settings, entry));
    if (enabledEntries.length) await insertSystemLogEntries(env.LOGS_DB, enabledEntries, settings.detailsEnabled);
  } catch (error) {
    console.error(JSON.stringify({ message: "system_log_write_failed", error: formatError(error) }));
  }
}

export async function pruneSystemLogs(env: Env) {
  if (!env.LOGS_DB) return;
  try {
    await pruneLogs(env);
  } catch (error) {
    console.error(JSON.stringify({ message: "system_log_cleanup_failed", error: formatError(error) }));
  }
}
