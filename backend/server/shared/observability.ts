export interface RequestUserIdentity {
  userId: number;
  uid: string;
  deviceId: string;
  source: "session" | "login" | "registration";
}

export type SystemLogCategory = "request" | "outbound";

export interface SystemLogHttpBodyCapture {
  contentType: string;
  encoding: "utf-8" | "base64";
  data: string;
}

export interface SystemLogHttpCapture {
  request?: {
    method: string;
    url?: string;
    headers?: [string, string][];
    body?: SystemLogHttpBodyCapture;
  };
  response?: {
    status: number;
    statusText?: string;
    headers?: [string, string][];
    body?: SystemLogHttpBodyCapture;
  };
}

export interface SystemLogDraft {
  category: SystemLogCategory;
  requestId?: string;
  actor?: string;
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
