export interface RequestUserIdentity {
  userId: number;
  uid: string;
  deviceId: string;
  source: "session" | "login" | "registration";
}

export type SystemLogCategory = "request" | "outbound";

export type SystemLogDetailKey =
  | "requestUrl"
  | "requestHeaders"
  | "requestBody"
  | "responseHeaders"
  | "responseBody";

export type SystemLogDetailSettings = Record<SystemLogDetailKey, boolean>;
export type SystemLogDetailsByCategory = Record<SystemLogCategory, SystemLogDetailSettings>;

export interface SystemLogRecordingSchedule {
  enabled: boolean;
  startTime: string;
  endTime: string;
}

export interface SystemLogRecordingSettings {
  recordingEnabled: boolean;
  detailsEnabled: boolean;
  categories: Record<SystemLogCategory, boolean>;
  details: SystemLogDetailsByCategory;
  schedule: SystemLogRecordingSchedule;
  endpointRecording: Record<string, boolean>;
}

export interface SystemLogHttpBodyCapture {
  contentType: string;
  encoding: "utf-8" | "base64";
  data: string;
  available?: boolean;
  truncated?: boolean;
  reason?: string;
}

export interface SystemLogHttpCapture {
  request?: {
    method: string;
    url?: string;
    headers?: [string, string][];
    headersTruncated?: boolean;
    body?: SystemLogHttpBodyCapture;
  };
  response?: {
    status?: number;
    available?: boolean;
    reason?: string;
    statusText?: string;
    headers?: [string, string][];
    headersTruncated?: boolean;
    body?: SystemLogHttpBodyCapture;
  };
}

export interface SystemLogDraft {
  category: SystemLogCategory;
  logId?: string;
  requestId?: string;
  actor?: string;
  host?: string;
  method?: string;
  path?: string;
  status?: number | null;
  durationMs?: number | null;
  ip?: string;
  userUid?: string;
  deviceId?: string;
  identitySource?: string;
  userAgent?: string;
  message: string;
  details?: string;
  capture?: SystemLogHttpCapture;
  occurredAt?: string;
}
