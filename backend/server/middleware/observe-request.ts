import { ADMIN_API_PREFIX } from "../../contracts/admin-api.ts";
import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { resolveAdminBasePath } from "../infrastructure/http/admin-access.ts";
import { isClientPath } from "../infrastructure/http/client-paths.ts";
import { beijingTimestamp } from "../shared/time.ts";
import { normalizeClientIp } from "../infrastructure/http/client-ip.ts";
import { writeUserIpLink } from "../modules/security/index.ts";
import type {
  SystemLogDraft,
  SystemLogHttpBodyCapture,
  SystemLogHttpCapture,
  RequestUserIdentity,
} from "../shared/observability.ts";
import { createObservedEnv } from "../infrastructure/runtime/observability.ts";
import {
  isSystemLogEntryRecordingEnabled, readSystemLogRecordingSettings, writeSystemLogs,
  type SystemLogDetailSettings, type SystemLogRecordingSettings,
} from "../modules/system-log/index.ts";

function requestIp(request: Request) {
  return normalizeClientIp(request.headers.get("CF-Connecting-IP"));
}

function serializeHeaders(headers: Headers): [string, string][] {
  const sensitive = new Set(["authorization", "proxy-authorization", "dpop", "dpop-nonce", "cookie", "set-cookie", "x-admin-token"]);
  return Array.from(headers.entries()).filter(([name]) => !sensitive.has(name));
}

function base64FromBytes(bytes: Uint8Array) {
  let binary = "";
  for (let offset = 0; offset < bytes.length; offset += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(offset, Math.min(offset + 0x8000, bytes.length)));
  }
  return btoa(binary);
}

async function captureBody(message: Request | Response): Promise<SystemLogHttpBodyCapture> {
  const contentType = message.headers.get("content-type") || "";
  const charset = /charset\s*=\s*["']?([^;"'\s]+)/i.exec(contentType)?.[1].toLowerCase();
  const mediaType = contentType.split(";", 1)[0].trim().toLowerCase();
  const textContent = !mediaType || mediaType.startsWith("text/") ||
    /^application\/(?:[^;]+\+)?(?:json|xml|x-www-form-urlencoded|javascript|graphql)$/.test(mediaType);
  const bytes = new Uint8Array(await message.arrayBuffer());
  if (textContent && (!charset || charset === "utf-8" || charset === "utf8")) {
    try {
      return { contentType, encoding: "utf-8", data: new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(bytes) };
    } catch {
      // Keep non-UTF-8 bytes losslessly as base64.
    }
  }
  return { contentType, encoding: "base64", data: base64FromBytes(bytes) };
}

async function captureRequest(
  request: Request,
  details: SystemLogDetailSettings,
): Promise<NonNullable<SystemLogHttpCapture["request"]>> {
  // Account credentials must never be written to the optional full request log.
  const path = new URL(request.url).pathname.replace(/\/+$/, "");
  const containsAccountCredentials = path.startsWith("/api/auth/") || [
    "/api/account/register", "/api/account/bind", "/api/account/login", "/api/account/delete",
  ].includes(path);
  return {
    method: request.method,
    ...(details.requestUrl ? { url: isClientPath(path) ? new URL(request.url).origin + path : request.url } : {}),
    ...(details.requestHeaders ? { headers: serializeHeaders(request.headers) } : {}),
    ...(details.requestBody && !containsAccountCredentials ? { body: await captureBody(request) } : {}),
  };
}

async function captureResponse(
  response: Response,
  details: SystemLogDetailSettings,
  path: string,
): Promise<NonNullable<SystemLogHttpCapture["response"]>> {
  return {
    status: response.status,
    ...(details.responseHeaders ? { statusText: response.statusText, headers: serializeHeaders(response.headers) } : {}),
    ...(details.responseBody && !path.startsWith("/api/auth/") &&
      !["/api/account/login", "/api/account/register", "/api/account/delete"].includes(path)
      ? { body: await captureBody(response) } : {}),
  };
}

export async function observeRequest(
  request: Request,
  env: Env,
  dispatch: (request: Request, env: Env) => Promise<Response>,
  ctx?: BackendExecutionContext,
) {
    const startedAt = performance.now();
    const occurredAt = beijingTimestamp();
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    const adminBasePath = resolveAdminBasePath(env.ADMIN_PATH);
    const isAdminApi = Boolean(adminBasePath && path.startsWith(`${adminBasePath}${ADMIN_API_PREFIX}/`));
    const requestId = request.headers.get("cf-ray") || crypto.randomUUID();
    let recordingSettings: SystemLogRecordingSettings | undefined;
    try {
      recordingSettings = await readSystemLogRecordingSettings(env);
    } catch {
      recordingSettings = undefined;
    }
    // 入站详细内容遵循入站分类开关和记录时段。
    const details = recordingSettings?.details;
    const captureDetails = Boolean(
      recordingSettings && details &&
      isSystemLogEntryRecordingEnabled(recordingSettings, { category: "request", path, occurredAt })
    );
    const captureRequestDetails = captureDetails && Boolean(
      details?.requestUrl || details?.requestHeaders || details?.requestBody
    );
    const captureResponseDetails = captureDetails && Boolean(
      details?.responseHeaders || details?.responseBody
    );
    const requestCapturePromise = captureRequestDetails && details
      ? captureRequest(request.clone(), details).catch(() => null)
      : null;
    const diagnostics: SystemLogDraft[] = [];
    const sink = (entry: SystemLogDraft) => {
      diagnostics.push({
        ...entry,
        requestId,
        actor: entry.actor || "",
        path: entry.path || path,
        method: entry.method || request.method,
        ip: entry.ip || requestIp(request),
        userAgent: entry.userAgent || request.headers.get("user-agent") || "",
        occurredAt: entry.occurredAt || beijingTimestamp(),
      });
    };
    const requestContext: { user: RequestUserIdentity | null } = { user: null };
    const isClientRequest = isClientPath(path);
    const observedEnv = createObservedEnv(env, sink, isClientRequest
      ? (identity) => { requestContext.user = identity; }
      : undefined);
    const response = await dispatch(request, observedEnv);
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
    const entries: SystemLogDraft[] = [
      ...diagnostics.map((entry) => ({ ...entry, ...userFields, actor: entry.actor || actor })),
      {
        category: "request",
        ...userFields,
        requestId,
        actor,
        method: request.method,
        path,
        status: response.status,
        durationMs,
        ip: requestIp(request),
        userAgent: request.headers.get("user-agent") || "",
        message: `${request.method} ${path} 返回 HTTP ${response.status}`,
        occurredAt,
      },
    ];
    const persist = (async () => {
      if (requestCapturePromise || (captureResponseDetails && details)) {
        try {
          const responseCapturePromise = captureResponseDetails && details
            ? captureResponse(response.clone(), details, path).catch(() => null)
            : null;
          const [capturedRequest, capturedResponse] = await Promise.all([
            requestCapturePromise || Promise.resolve(null),
            responseCapturePromise || Promise.resolve(null),
          ]);
          const requestEntry = entries.find((entry) => entry.category === "request");
          if ((capturedRequest || capturedResponse) && requestEntry) {
            requestEntry.capture = {
              ...(capturedRequest ? { request: capturedRequest } : {}),
              ...(capturedResponse ? { response: capturedResponse } : {}),
            };
          }
        } catch {
          // Payload capture failures do not interfere with the original response.
        }
      }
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
