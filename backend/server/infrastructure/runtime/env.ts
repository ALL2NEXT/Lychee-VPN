import type { RequestUserIdentity, SystemLogDraft, SystemLogRecordingSettings } from "../../shared/observability.ts";
import type { Database } from "../storage/contracts.ts";
import type { ManagedApkStorage } from "../storage/managed-apk.ts";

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
  APK_STORAGES?: Partial<Record<"r2" | "local_file", ManagedApkStorage>>;
  APK_BUCKET?: R2Bucket;
  APK_STAGING_BUCKET?: R2Bucket;
  APK_STORAGE_DIR?: string;
  APK_PUBLIC_BASE_URL?: string;
  R2_PUBLIC_BASE_URL?: string;
  R2_ACCOUNT_ID?: string;
  R2_BUCKET?: string;
  R2_STAGING_BUCKET?: string;
  R2_ACCESS_KEY_ID?: string;
  R2_SECRET_ACCESS_KEY?: string;
  APK_SIGNING_CERT_SHA256?: string;
  APK_MAX_FILE_BYTES?: string;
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
