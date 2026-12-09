import { ADMIN_API_PREFIX } from "../../contracts/admin-api.ts";
import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { resolveAdminBasePath } from "../infrastructure/http/admin-access.ts";
import { beijingTimestamp } from "../shared/time.ts";
import { isProtectedClientPath } from "../shared/client-api.ts";
import { normalizeClientIp } from "../infrastructure/http/client-ip.ts";
import { writeUserIpLink } from "../modules/security/index.ts";
import type { SystemLogDraft, SystemLogHttpCapture, RequestUserIdentity } from "../shared/observability.ts";
import { createObservedEnv, formatError } from "../infrastructure/runtime/observability.ts";
import { captureHttpRequest, captureHttpResponse } from "../infrastructure/runtime/http-capture.ts";
import {
  isSystemLogEntryRecordingEnabled, readRequestLogSettings, writeSystemLogs,
} from "../modules/system-log/index.ts";

function requestIp(request: Request) {
  return normalizeClientIp(request.headers.get("CF-Connecting-IP"));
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
  const adminBasePath = resolveAdminBasePath(env.ADMIN_PATH);
  const isAdminApi = Boolean(adminBasePath && path.startsWith(`${adminBasePath}${ADMIN_API_PREFIX}/`));
  const requestId = request.headers.get("cf-ray") || crypto.randomUUID();
  const policyPath = path === `${adminBasePath}${ADMIN_API_PREFIX}/system-log-settings` ? undefined : path;
  const recordingSettings = await readRequestLogSettings(env, policyPath);
  const startedAt = performance.now();
  const details = recordingSettings?.detailsEnabled ? recordingSettings.details.request : undefined;
  const captureDetails = Boolean(recordingSettings && details &&
    isSystemLogEntryRecordingEnabled(recordingSettings, { category: "request", path, occurredAt }));
  const captureRequestDetails = captureDetails && details && hasRequestDetails(details);
  const captureResponseDetails = captureDetails && details && hasResponseDetails(details);
  const requestCapturePromise = captureRequestDetails && details
    ? captureHttpRequest(request.clone(), undefined, details).catch(() => null)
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
      details: formatError(error),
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
      await writeSystemLogs(env, entries, recordingSettings);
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
          ? captureHttpResponse(response, details).catch(() => null)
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
      writeSystemLogs(env, entries, recordingSettings),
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
