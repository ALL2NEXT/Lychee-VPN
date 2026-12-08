import type { SystemLogCategory, SystemLogDraft } from "../../shared/observability.ts";

export type { SystemLogDetailKey, SystemLogDetailSettings, SystemLogRecordingSchedule, SystemLogRecordingSettings } from "../../shared/observability.ts";

export interface SystemLogRecord extends Required<Omit<SystemLogDraft, "occurredAt" | "status" | "durationMs" | "capture" | "logId">> {
  id: number;
  logId: string;
  occurredAt: string;
  status: number | null;
  durationMs: number | null;
}
