import { ADMIN_API_PREFIX } from "../../contracts/admin-api.ts";
import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { resolveAdminBasePath } from "../infrastructure/http/admin-access.ts";
import { beijingTimestamp } from "../shared/time.ts";
import { AUTH_ENTRY_LIMITS, isProtectedClientPath } from "../shared/client-api.ts";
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
  return Array.from(headers.entries()).filter(([name]) => !isSensitiveField(name));
}

function isSensitiveField(name: string) {
  const field = name.toLowerCase().replace(/[^a-z0-9]/g, "");
  return /authorization|password|passwd|token|secret|cookie|privatekey|apikey|encryptionkey|registrationcode|activationcode/.test(field);
}

function withoutCredentials(url: string) {
  const safe = new URL(url);
  for (const name of [...safe.searchParams.keys()]) {
    if (isSensitiveField(name)) safe.searchParams.delete(name);
  }
  return safe.toString();
}

function omitHttpBody(path: string) {
  return AUTH_ENTRY_LIMITS.has(path) || path.startsWith("/api/subscription/") || new Set([
    "/api/account/bind", "/api/account/logout", "/api/account/delete", "/api/account/devices",
    "/api/account/login/complete", "/api/account/devices/revoke", "/api/account/devices/revoke-others",
    "/api/account/activate-vip",
  ]).has(path);
}

function base64FromBytes(bytes: Uint8Array) {
  let binary = "";
  for (let offset = 0; offset < bytes.length; offset += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(offset, Math.min(offset + 0x8000, bytes.length)));
  }
  return btoa(binary);
}

async function captureBody(message: Request | Response): Promise<SystemLogHttpBodyCapture | undefined> {
  const contentType = message.headers.get("content-type") || "";
  const charset = /charset\s*=\s*["']?([^;"'\s]+)/i.exec(contentType)?.[1].toLowerCase();
  const mediaType = contentType.split(";", 1)[0].trim().toLowerCase();
  const textContent = !mediaType || mediaType.startsWith("text/") ||
    /^application\/(?:[^;]+\+)?(?:json|xml|x-www-form-urlencoded|javascript|graphql)$/.test(mediaType);
  const bytes = new Uint8Array(await message.arrayBuffer());
  if (textContent && (!charset || charset === "utf-8" || charset === "utf8")) {
    try {
      const data = new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(bytes);
      if (mediaType.endsWith("json") || /^[\s]*[{\[]/.test(data)) {
        try {
          const sanitized = JSON.stringify(JSON.parse(data), (key, value: unknown) =>
            isSensitiveField(key) ? "[REDACTED]" : value);
          return { contentType, encoding: "utf-8", data: sanitized };
        } catch {
          return undefined;
        }
      }
      return { contentType, encoding: "utf-8", data };
    } catch {
      // Keep non-UTF-8 bytes losslessly as base64.
    }
  }
  return { contentType, encoding: "base64", data: base64FromBytes(bytes) };
}

async function captureRequest(
  request: Request,
  details: SystemLogDetailSettings,
  omitBody: boolean,
): Promise<NonNullable<SystemLogHttpCapture["request"]>> {
  const body = details.requestBody && !omitBody ? await captureBody(request) : undefined;
  return {
    method: request.method,
    ...(details.requestUrl ? { url: withoutCredentials(request.url) } : {}),
    ...(details.requestHeaders ? { headers: serializeHeaders(request.headers) } : {}),
    ...(body ? { body } : {}),
  };
}

async function captureResponse(
  response: Response,
  details: SystemLogDetailSettings,
  omitBody: boolean,
): Promise<NonNullable<SystemLogHttpCapture["response"]>> {
  const body = details.responseBody && !omitBody ? await captureBody(response) : undefined;
  return {
    status: response.status,
    ...(details.responseHeaders ? { statusText: response.statusText, headers: serializeHeaders(response.headers) } : {}),
    ...(body ? { body } : {}),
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
    const omitBody = omitHttpBody(path);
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
      ? captureRequest(omitBody ? request : request.clone(), details, omitBody).catch(() => null)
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
    const isClientRequest = isProtectedClientPath(path);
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
            ? captureResponse(omitBody ? response : response.clone(), details, omitBody).catch(() => null)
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
