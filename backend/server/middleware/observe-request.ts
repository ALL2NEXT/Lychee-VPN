import { ADMIN_API_PREFIX } from "../../contracts/admin-api.ts";
import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { resolveAdminBasePath } from "../infrastructure/http/admin-access.ts";
import { beijingTimestamp } from "../shared/time.ts";
import { AUTH_ENTRY_LIMITS, isProtectedClientPath } from "../shared/client-api.ts";
import { normalizeClientIp } from "../infrastructure/http/client-ip.ts";
import { writeUserIpLink } from "../modules/security/index.ts";
import type { SystemLogDraft, SystemLogHttpCapture, RequestUserIdentity } from "../shared/observability.ts";
import { createObservedEnv } from "../infrastructure/runtime/observability.ts";
import { captureHttpRequest, captureHttpResponse, sanitizeHttpError, shouldOmitSensitiveHttpBody } from "../infrastructure/runtime/http-capture.ts";
import {
  isSystemLogEntryRecordingEnabled, readSystemLogRecordingSettings, writeSystemLogs,
} from "../modules/system-log/index.ts";

function requestIp(request: Request) {
  return normalizeClientIp(request.headers.get("CF-Connecting-IP"));
}

function omitHttpBody(path: string) {
  return AUTH_ENTRY_LIMITS.has(path) || path.startsWith("/api/subscription/") || new Set([
    "/api/account/bind", "/api/account/logout", "/api/account/delete", "/api/account/devices",
    "/api/account/login/complete", "/api/account/devices/revoke", "/api/account/devices/revoke-others",
    "/api/account/activate-vip",
  ]).has(path);
}

function hasRequestDetails(details: Record<string, boolean>) {
  return Boolean(details.requestUrl || details.requestHeaders || details.requestBody);
}

function hasResponseDetails(details: Record<string, boolean>) {
  return Boolean(details.responseHeaders || details.responseBody);
}

export async function observeRequest(
  request: Request,
  env: Env,
  dispatch: (request: Request, env: Env) => Promise<Response>,
  ctx?: BackendExecutionContext,
) {
  const occurredAt = beijingTimestamp();
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, "") || "/";
  const omitBody = omitHttpBody(path) || shouldOmitSensitiveHttpBody(request.url);
  const adminBasePath = resolveAdminBasePath(env.ADMIN_PATH);
  const isAdminApi = Boolean(adminBasePath && path.startsWith(`${adminBasePath}${ADMIN_API_PREFIX}/`));
  const requestId = request.headers.get("cf-ray") || crypto.randomUUID();
  let recordingSettings;
  try {
    recordingSettings = await readSystemLogRecordingSettings(env);
  } catch {
    recordingSettings = undefined;
  }
  const startedAt = performance.now();
  const details = recordingSettings?.details.request;
  const captureDetails = Boolean(recordingSettings && details &&
    isSystemLogEntryRecordingEnabled(recordingSettings, { category: "request", path, occurredAt }));
  const captureRequestDetails = captureDetails && details && hasRequestDetails(details);
  const captureResponseDetails = captureDetails && details && hasResponseDetails(details);
  const requestCapturePromise = captureRequestDetails && details
    ? captureHttpRequest(request.clone(), undefined, details, omitBody).catch(() => null)
    : null;
  const captureTasks: Promise<unknown>[] = [];
  const diagnostics: SystemLogDraft[] = [];
  const sink = (entry: SystemLogDraft) => {
    diagnostics.push({
      ...entry,
      requestId,
      actor: entry.actor || "",
      host: entry.host || "",
      path: entry.path || path,
      method: entry.method || request.method,
      ip: entry.ip || requestIp(request),
      userAgent: entry.userAgent || request.headers.get("user-agent") || "",
      occurredAt: entry.occurredAt || beijingTimestamp(),
    });
  };
  const requestContext: { user: RequestUserIdentity | null } = { user: null };
  const isClientRequest = isProtectedClientPath(path);
  const observedEnv = createObservedEnv(
    env,
    sink,
    isClientRequest ? (identity) => { requestContext.user = identity; } : undefined,
    recordingSettings,
    (task) => captureTasks.push(task),
  );
  let response: Response;
  try {
    response = await dispatch(request, observedEnv);
  } catch (error) {
    const failedEntry: SystemLogDraft = {
      category: "request",
      logId: crypto.randomUUID(),
      requestId,
      method: request.method,
      host: url.host.toLowerCase(),
      path,
      durationMs: Math.round(performance.now() - startedAt),
      ip: requestIp(request),
      userAgent: request.headers.get("user-agent") || "",
      message: `${request.method} ${path} 请求异常`,
      details: sanitizeHttpError(error),
      occurredAt,
    };
    const persistFailure = (async () => {
      await Promise.allSettled(captureTasks);
      const capturedRequest = requestCapturePromise ? await requestCapturePromise : null;
      if (capturedRequest || (captureResponseDetails && details)) {
        failedEntry.capture = {
          ...(capturedRequest ? { request: capturedRequest } : {}),
          ...(captureResponseDetails && details ? {
            response: { available: false, reason: "request_failed" },
          } : {}),
        };
      }
      const entries = [
        ...diagnostics,
        failedEntry,
      ];
      await writeSystemLogs(env, entries);
    })();
    if (ctx && typeof ctx.waitUntil === "function") ctx.waitUntil(persistFailure);
    else await persistFailure;
    throw error;
  }
  const userFields = {
    userUid: requestContext.user?.uid || "",
    deviceId: requestContext.user?.deviceId || "",
    identitySource: requestContext.user?.source || "",
  };
  const durationMs = Math.round(performance.now() - startedAt);
  const authorizedAdmin = isAdminApi && request.method !== "OPTIONS" && response.status !== 401;
  const actor = authorizedAdmin
    ? "管理员"
    : isAdminApi && response.status === 401
      ? "未认证"
      : "";
  const requestEntry: SystemLogDraft = {
    category: "request",
    logId: crypto.randomUUID(),
    ...userFields,
    requestId,
    actor,
    host: url.host.toLowerCase(),
    method: request.method,
    path,
    status: response.status,
    durationMs,
    ip: requestIp(request),
    userAgent: request.headers.get("user-agent") || "",
    message: `${request.method} ${path} 返回 HTTP ${response.status}`,
    occurredAt,
  };
  const persist = (async () => {
    await Promise.allSettled(captureTasks);
    if (requestCapturePromise || (captureResponseDetails && details)) {
      try {
        const responseCapturePromise = captureResponseDetails && details
          ? captureHttpResponse(response, details, omitBody).catch(() => null)
          : null;
        const [capturedRequest, capturedResponse] = await Promise.all([
          requestCapturePromise || Promise.resolve(null),
          responseCapturePromise || Promise.resolve(null),
        ]);
        if ((capturedRequest || capturedResponse)) {
          requestEntry.capture = {
            ...(capturedRequest ? { request: capturedRequest } : {}),
            ...(capturedResponse ? { response: capturedResponse } : {}),
          } satisfies SystemLogHttpCapture;
        }
      } catch {
        // Payload capture failures do not interfere with the original response.
      }
    }
    const entries = [
      ...diagnostics.map((entry) => ({ ...entry, ...userFields, actor: entry.actor || actor })),
      requestEntry,
    ];
    await Promise.all([
      writeSystemLogs(env, entries),
      // 用户 IP 关联独立记录，不受系统网络日志开关和保留期影响。
      writeUserIpLink(env, requestContext.user, {
        ip: requestIp(request),
        path,
        status: response.status,
        occurredAt,
      }),
    ]);
  })();
  if (ctx && typeof ctx.waitUntil === "function") ctx.waitUntil(persist);
  else await persist;
  return response;
}
