import type { RequestUserIdentity, SystemLogDraft } from "../../shared/observability.ts";
import type { ConfigStore, Database } from "../storage/contracts.ts";

// Bindings can be absent in local tools; services retain their runtime checks.
export interface AuthBindings {
  AUTH_ACCESS_TTL_SECONDS?: string;
  AUTH_REFRESH_IDLE_SECONDS?: string;
  AUTH_SESSION_TTL_SECONDS?: string;
  AUTH_MAX_DEVICES?: string;
  AUTH_MAIL_ENDPOINT?: string;
  AUTH_MAIL_TOKEN?: string;
  AUTH_MAIL_FROM?: string;
  AUTH_EMAIL_CODE_SECRET?: string;
}

export function readAuthBindings(source: AuthBindings): AuthBindings {
  return {
    AUTH_ACCESS_TTL_SECONDS: source.AUTH_ACCESS_TTL_SECONDS,
    AUTH_REFRESH_IDLE_SECONDS: source.AUTH_REFRESH_IDLE_SECONDS,
    AUTH_SESSION_TTL_SECONDS: source.AUTH_SESSION_TTL_SECONDS,
    AUTH_MAX_DEVICES: source.AUTH_MAX_DEVICES,
    AUTH_MAIL_ENDPOINT: source.AUTH_MAIL_ENDPOINT,
    AUTH_MAIL_TOKEN: source.AUTH_MAIL_TOKEN,
    AUTH_MAIL_FROM: source.AUTH_MAIL_FROM,
    AUTH_EMAIL_CODE_SECRET: source.AUTH_EMAIL_CODE_SECRET,
  };
}

export interface Env extends AuthBindings {
  CONFIG?: ConfigStore;
  USERS_DB?: Database;
  SUBSCRIPTIONS_DB?: Database;
  ADMIN_PATH?: string;
  ADMIN_TOKEN?: string;
  SERVICE_NAME?: string;
  /** Base64 PKCS#8 RSA private key; provision as a secret, never in the APK. */
  CLIENT_TRANSPORT_PRIVATE_KEY?: string;
  defer?: (task: Promise<unknown>) => void;
  __systemLogSink?: (entry: SystemLogDraft) => void;
  __requestUserSink?: (identity: RequestUserIdentity) => void;
}

export interface BackendExecutionContext {
  waitUntil(promise: Promise<unknown>): void;
}
