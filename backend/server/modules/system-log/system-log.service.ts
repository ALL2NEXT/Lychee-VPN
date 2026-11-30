import type { Env } from "../../infrastructure/runtime/env.ts";
import { formatError } from "../../infrastructure/runtime/observability.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import type { SystemLogDraft } from "../../shared/observability.ts";
import { isSystemLogEntryRecordingEnabled } from "./system-log-settings.domain.ts";
import { readSystemLogRecordingSettings } from "./system-log-settings.repository.ts";
import { insertSystemLogEntries } from "./system-log.repository.ts";
import type { SystemLogRecordingSettings } from "./system-log.types.ts";

export { deleteAllSystemLogs, deleteSystemLogs, pruneSystemLogs, readSystemLogPayload, readSystemLogs } from "./system-log.repository.ts";

export async function writeSystemLogs(env: Env, entries: SystemLogDraft[], recordingSettings?: SystemLogRecordingSettings) {
  if (!entries.length || !env.USERS_DB) return;
  try {
    const settings = recordingSettings || await readSystemLogRecordingSettings(env);
    const enabledEntries = entries.filter((entry) => isSystemLogEntryRecordingEnabled(settings, entry));
    if (enabledEntries.length) await insertSystemLogEntries(await ensureUserSchema(env), enabledEntries);
  } catch (error) {
    console.error(JSON.stringify({ message: "system_log_write_failed", error: formatError(error) }));
  }
}
