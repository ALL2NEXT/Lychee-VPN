import type { RequestUserIdentity, SystemLogDraft, SystemLogRecordingSettings } from "../../shared/observability.ts";
import type { Database } from "../storage/contracts.ts";

// Bindings can be absent in local tools; services retain their runtime checks.
export interface Env {
  USERS_DB?: Database;
  SUBSCRIPTIONS_DB?: Database;
  LOGS_DB?: Database;
  ADMIN_PATH?: string;
  ADMIN_TOKEN?: string;
  GITHUB_TOKEN?: string;
  SERVICE_NAME?: string;
  DOWNLOAD_PROXY_PUBLIC_BASE_URL?: string;
  DOWNLOAD_PROXY_WORKER_ADMIN_URL?: string;
  DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN?: string;
  DOWNLOAD_PROXY_CACHE?: DownloadProxyCache;
  runtimePlatform?: RuntimePlatform;
  /** Base64 PKCS#8 RSA private key; provision as a secret, never in the APK. */
  CLIENT_TRANSPORT_PRIVATE_KEY?: string;
  __systemLogSink?: (entry: SystemLogDraft) => void;
  __systemLogTaskSink?: (task: Promise<unknown>) => void;
  __systemLogRecordingSettings?: SystemLogRecordingSettings | null;
  __requestUserSink?: (identity: RequestUserIdentity) => void;
}

export interface BackendExecutionContext {
  waitUntil(promise: Promise<unknown>): void;
}

export interface DownloadProxyCache {
  match(request: Request): Promise<Response | undefined>;
  put(request: Request, response: Response): Promise<void>;
}

export type RuntimePlatform = "worker" | "linux";
