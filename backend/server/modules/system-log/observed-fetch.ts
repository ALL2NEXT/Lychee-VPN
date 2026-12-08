import type { BackendExecutionContext, Env } from "../../infrastructure/runtime/env.ts";
import { truncate } from "../../infrastructure/runtime/observability.ts";
import { captureHttpRequest, captureHttpResponse, outboundTargetHost, outboundTargetPath, sanitizeHttpError, shouldOmitSensitiveHttpBody } from "../../infrastructure/runtime/http-capture.ts";
import type { SystemLogDraft, SystemLogDetailSettings, SystemLogHttpCapture } from "../../shared/observability.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { isSystemLogEntryRecordingEnabled } from "./system-log-settings.domain.ts";
import { readSystemLogRecordingSettings } from "./system-log-settings.repository.ts";
import { writeSystemLogs } from "./system-log.service.ts";

function requestUrl(input: RequestInfo | URL) {
  return input instanceof Request ? input.url : String(input);
}

function hasRequestDetails(details: SystemLogDetailSettings) {
  return Boolean(details.requestUrl || details.requestHeaders || details.requestBody);
}

function hasResponseDetails(details: SystemLogDetailSettings) {
  return Boolean(details.responseHeaders || details.responseBody);
}

export async function observedFetch(
  env: Env | undefined,
  input: RequestInfo | URL,
  init?: RequestInit,
  ctx?: BackendExecutionContext,
) {
  const url = requestUrl(input);
  const host = outboundTargetHost(url);
  const path = outboundTargetPath(url);
  let settings;
  if (env) {
    try {
      settings = env.__systemLogRecordingSettings || await readSystemLogRecordingSettings(env);
    } catch {
      // Logging settings are best-effort and must not block an upstream request.
      return fetch(input, init);
    }
  }
  const occurredAt = beijingTimestamp();
  const enabled = Boolean(settings && isSystemLogEntryRecordingEnabled(settings, {
    category: "outbound", path, occurredAt,
  }));
  if (!env || !enabled || !settings) return fetch(input, init);

  const startedAt = performance.now();
  const details = settings.details.outbound;
  const omitBody = shouldOmitSensitiveHttpBody(url);
  const requestPromise = hasRequestDetails(details)
    ? captureHttpRequest(input, init, details, omitBody).catch(() => null)
    : null;
  const method = truncate(init?.method || (input instanceof Request ? input.method : "GET"), 16).toUpperCase();
  const logId = crypto.randomUUID();
  const requestId = crypto.randomUUID();
  let response: Response;
  try {
    response = await fetch(input, init);
  } catch (error) {
    const entry: SystemLogDraft = {
      category: "outbound",
      logId,
      requestId,
      host,
      method,
      path,
      durationMs: Math.round(performance.now() - startedAt),
      message: `${method} ${path} 请求失败`,
      details: sanitizeHttpError(error),
      occurredAt,
    };
    const unavailableResponse = hasResponseDetails(details)
      ? Promise.resolve({ available: false, reason: "request_failed" })
      : null;
    const task = persist(entry, requestPromise, unavailableResponse, env);
    scheduleTask(task, env, ctx);
    if (!env.__systemLogTaskSink && !ctx) await task;
    throw error;
  }

  const entry: SystemLogDraft = {
    category: "outbound",
    logId,
    requestId,
    host,
    method,
    path,
    status: response.status,
    durationMs: Math.round(performance.now() - startedAt),
    message: `${method} ${path} 返回 HTTP ${response.status}`,
    occurredAt,
  };
  const responsePromise = hasResponseDetails(details)
    ? captureHttpResponse(response, details, omitBody).catch(() => null)
    : null;
  const task = persist(entry, requestPromise, responsePromise, env);
  scheduleTask(task, env, ctx);
  if (!env.__systemLogTaskSink && !ctx) await task;
  return response;
}

function scheduleTask(task: Promise<unknown>, env: Env, ctx?: BackendExecutionContext) {
  if (env.__systemLogTaskSink) env.__systemLogTaskSink(task);
  else if (ctx) ctx.waitUntil(task);
}

function persist(
  entry: SystemLogDraft,
  requestPromise: Promise<NonNullable<SystemLogHttpCapture["request"]> | null> | null,
  responsePromise: Promise<NonNullable<SystemLogHttpCapture["response"]> | null> | null,
  env: Env,
) {
  const task = (async () => {
    const [request, response] = await Promise.all([
      requestPromise || Promise.resolve(null),
      responsePromise || Promise.resolve(null),
    ]);
    if (request || response) {
      entry.capture = {
        ...(request ? { request } : {}),
        ...(response ? { response } : {}),
      };
    }
    if (env.__systemLogSink) env.__systemLogSink(entry);
    else await writeSystemLogs(env, [entry]);
  })().catch(() => undefined);
  return task;
}
