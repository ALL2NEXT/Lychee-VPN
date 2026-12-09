import type { BackendExecutionContext, Env } from "../../infrastructure/runtime/env.ts";
import { formatError, truncate } from "../../infrastructure/runtime/observability.ts";
import { captureHttpRequest, captureHttpResponse, outboundTargetHost, outboundTargetPath } from "../../infrastructure/runtime/http-capture.ts";
import type { SystemLogDraft, SystemLogDetailSettings, SystemLogHttpCapture, SystemLogRecordingSettings } from "../../shared/observability.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { isSystemLogEntryRecordingEnabled } from "./system-log-settings.domain.ts";
import { readRequestLogSettings } from "./system-log-settings.service.ts";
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
    settings = env.__systemLogRecordingSettings;
    if (settings === undefined) settings = await readRequestLogSettings(env, "");
  }
  const occurredAt = beijingTimestamp();
  const enabled = Boolean(settings && isSystemLogEntryRecordingEnabled(settings, {
    category: "outbound", path, occurredAt,
  }));
  if (!env || !enabled || !settings) return fetch(input, init);

  const startedAt = performance.now();
  const details = settings.details.outbound;
  const requestPromise = settings.detailsEnabled && hasRequestDetails(details)
    ? captureHttpRequest(input, init, details).catch(() => null)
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
      details: formatError(error),
      occurredAt,
    };
    const unavailableResponse = settings.detailsEnabled && hasResponseDetails(details)
      ? Promise.resolve({ available: false, reason: "request_failed" })
      : null;
    const task = persist(entry, requestPromise, unavailableResponse, env, settings);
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
  const responsePromise = settings.detailsEnabled && hasResponseDetails(details)
    ? captureHttpResponse(response, details).catch(() => null)
    : null;
  const task = persist(entry, requestPromise, responsePromise, env, settings);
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
  settings: SystemLogRecordingSettings,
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
    else await writeSystemLogs(env, [entry], settings);
  })().catch(() => undefined);
  return task;
}
