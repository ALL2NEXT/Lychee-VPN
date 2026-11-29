import type { SystemLogCategory, SystemLogDraft } from "../../shared/observability.ts";

export type SystemLogCategorySettings = Record<SystemLogCategory, boolean>;

export type SystemLogDetailKey =
  | "requestUrl"
  | "requestHeaders"
  | "requestBody"
  | "responseHeaders"
  | "responseBody";

export type SystemLogDetailSettings = Record<SystemLogDetailKey, boolean>;

export interface SystemLogRecordingSchedule {
  enabled: boolean;
  startTime: string;
  endTime: string;
}

export interface SystemLogRecordingSettings {
  categories: SystemLogCategorySettings;
  details: SystemLogDetailSettings;
  schedule: SystemLogRecordingSchedule;
  endpointRecording: Record<string, boolean>;
}

export interface SystemLogRecord extends Required<Omit<SystemLogDraft, "occurredAt" | "status" | "durationMs" | "capture">> {
  id: number;
  occurredAt: string;
  status: number | null;
  durationMs: number | null;
}
