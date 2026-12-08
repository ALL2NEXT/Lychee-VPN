import type { SystemLogDetailSettings, SystemLogHttpBodyCapture, SystemLogHttpCapture } from "../../shared/observability.ts";

export const MAX_SYSTEM_LOG_BODY_BYTES = 32 * 1024;
const MAX_HEADER_BYTES = 8 * 1024;
const MAX_HEADER_COUNT = 100;
const MAX_HEADER_VALUE_LENGTH = 2048;
const BODY_READ_TIMEOUT_MS = 350;

function contentTypeOf(message: Request | Response, headers?: Headers) {
  return headers?.get("content-type") || message.headers.get("content-type") || "";
}

export function outboundTargetPath(raw: string) {
  try {
    const url = new URL(raw);
    const host = url.hostname.toLowerCase() + (url.port ? `:${url.port}` : "");
    const path = url.pathname.replace(/\/{2,}/g, "/");
    return `${host}${path === "/" ? "" : path}`.slice(0, 300);
  } catch {
    return "unknown-host";
  }
}

export function outboundTargetHost(raw: string) {
  try { return new URL(raw).host.toLowerCase().slice(0, 255); }
  catch { return "unknown-host"; }
}

function unavailableBody(contentType: string, reason: string): SystemLogHttpBodyCapture {
  return { contentType, encoding: "utf-8", data: "", available: false, reason };
}

function bodyCaptureFromBytes(bytes: Uint8Array, contentType: string, truncated: boolean): SystemLogHttpBodyCapture {
  const mediaType = contentType.split(";", 1)[0].trim().toLowerCase();
  const charset = /charset\s*=\s*["']?([^;"'\s]+)/i.exec(contentType)?.[1].toLowerCase();
  const textContent = !mediaType || mediaType.startsWith("text/") ||
    /^application\/(?:[^;]+\+)?(?:json|xml|x-www-form-urlencoded|javascript|graphql)$/.test(mediaType);
  if (textContent && (!charset || charset === "utf-8" || charset === "utf8")) {
    const data = new TextDecoder("utf-8", { fatal: false, ignoreBOM: false }).decode(bytes);
    return { contentType, encoding: "utf-8", data, available: true, truncated };
  }

  let binary = "";
  for (let offset = 0; offset < bytes.length; offset += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(offset, Math.min(offset + 0x8000, bytes.length)));
  }
  return { contentType, encoding: "base64", data: btoa(binary), available: true, truncated };
}

async function boundedStreamCapture(stream: ReadableStream<Uint8Array> | null, contentType: string, declaredLength?: number) {
  if (!stream) return bodyCaptureFromBytes(new Uint8Array(), contentType, false);
  const reader = stream.getReader();
  const chunks: Uint8Array[] = [];
  let received = 0;
  let truncated = Number.isFinite(declaredLength) && Number(declaredLength) > MAX_SYSTEM_LOG_BODY_BYTES;
  try {
    while (received < MAX_SYSTEM_LOG_BODY_BYTES) {
      let timer: ReturnType<typeof setTimeout> | undefined;
      const result = await Promise.race([
        reader.read(),
        new Promise<never>((_, reject) => {
          timer = setTimeout(() => reject(new Error("capture_timeout")), BODY_READ_TIMEOUT_MS);
        }),
      ]).finally(() => { if (timer) clearTimeout(timer); });
      if (result.done) break;
      const remaining = MAX_SYSTEM_LOG_BODY_BYTES - received;
      const value = result.value.byteLength > remaining ? result.value.subarray(0, remaining) : result.value;
      if (value.byteLength) chunks.push(value.slice());
      received += value.byteLength;
      if (result.value.byteLength > remaining || received >= MAX_SYSTEM_LOG_BODY_BYTES) {
        truncated = true;
        void reader.cancel("system_log_body_limit").catch(() => undefined);
        break;
      }
    }
    const bytes = new Uint8Array(received);
    let offset = 0;
    for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
    return bodyCaptureFromBytes(bytes, contentType, truncated);
  } catch (error) {
    void reader.cancel("system_log_capture_failed").catch(() => undefined);
    return unavailableBody(contentType, error instanceof Error && error.message === "capture_timeout" ? "capture_timeout" : "capture_failed");
  } finally {
    try { reader.releaseLock(); } catch { /* The stream may already have been canceled. */ }
  }
}

async function boundedBodyInit(body: BodyInit, contentType: string): Promise<SystemLogHttpBodyCapture> {
  if (typeof body === "string") {
    const bytes = new TextEncoder().encode(body);
    return bodyCaptureFromBytes(bytes.subarray(0, MAX_SYSTEM_LOG_BODY_BYTES), contentType, bytes.byteLength > MAX_SYSTEM_LOG_BODY_BYTES);
  }
  if (body instanceof URLSearchParams) return boundedBodyInit(body.toString(), contentType);
  if (body instanceof Blob) {
    const truncated = body.size > MAX_SYSTEM_LOG_BODY_BYTES;
    try {
      const bytes = new Uint8Array(await body.slice(0, MAX_SYSTEM_LOG_BODY_BYTES).arrayBuffer());
      return bodyCaptureFromBytes(bytes, contentType || body.type, truncated);
    } catch {
      return unavailableBody(contentType || body.type, "blob_read_failed");
    }
  }
  if (body instanceof ArrayBuffer) {
    const bytes = new Uint8Array(body, 0, Math.min(body.byteLength, MAX_SYSTEM_LOG_BODY_BYTES));
    return bodyCaptureFromBytes(bytes, contentType, body.byteLength > MAX_SYSTEM_LOG_BODY_BYTES);
  }
  if (ArrayBuffer.isView(body)) {
    const bytes = new Uint8Array(body.buffer, body.byteOffset, Math.min(body.byteLength, MAX_SYSTEM_LOG_BODY_BYTES));
    return bodyCaptureFromBytes(bytes, contentType, body.byteLength > MAX_SYSTEM_LOG_BODY_BYTES);
  }
  if (body instanceof FormData) {
    const values: Record<string, string> = {};
    for (const [key, value] of body.entries()) {
      if (typeof value !== "string") return unavailableBody(contentType, "multipart_file_not_sampled");
      values[key] = value;
    }
    const serialized = JSON.stringify(values);
    const bytes = new TextEncoder().encode(serialized);
    const captured = bodyCaptureFromBytes(bytes.subarray(0, MAX_SYSTEM_LOG_BODY_BYTES), "application/json", bytes.byteLength > MAX_SYSTEM_LOG_BODY_BYTES);
    return { ...captured, contentType: contentType || "multipart/form-data" };
  }
  return unavailableBody(contentType, "stream_body_not_sampled");
}

function mergedRequestHeaders(input: RequestInfo | URL, init?: RequestInit) {
  if (init?.headers !== undefined) return new Headers(init.headers);
  return input instanceof Request ? new Headers(input.headers) : new Headers();
}

function serializedHeaders(headers: Headers) {
  const result: [string, string][] = [];
  let size = 0;
  let truncated = false;
  for (const [name, value] of headers) {
    if (result.length >= MAX_HEADER_COUNT || size >= MAX_HEADER_BYTES) { truncated = true; break; }
    const remaining = MAX_HEADER_BYTES - size - name.length - 2;
    if (remaining <= 0) { truncated = true; break; }
    const bounded = value.slice(0, Math.min(MAX_HEADER_VALUE_LENGTH, remaining));
    result.push([name.slice(0, 128), bounded]);
    size += name.length + bounded.length + 2;
    if (bounded.length < value.length) { truncated = true; break; }
  }
  return { headers: result, truncated };
}

export async function captureHttpRequest(
  input: RequestInfo | URL,
  init: RequestInit | undefined,
  details: SystemLogDetailSettings,
): Promise<NonNullable<SystemLogHttpCapture["request"]>> {
  const source = input instanceof Request ? input : null;
  const method = (init?.method || source?.method || "GET").toUpperCase().slice(0, 16);
  const rawUrl = source?.url || String(input);
  const headers = mergedRequestHeaders(input, init);
  const capture: NonNullable<SystemLogHttpCapture["request"]> = { method };
  if (details.requestUrl) capture.url = rawUrl.slice(0, 2048);
  if (details.requestHeaders) {
    const serialized = serializedHeaders(headers);
    capture.headers = serialized.headers;
    if (serialized.truncated) capture.headersTruncated = true;
  }
  if (details.requestBody) {
    if (init?.body != null) {
      capture.body = await boundedBodyInit(init.body, headers.get("content-type") || source?.headers.get("content-type") || "");
    } else if (source?.body) {
      try {
        const clone = source.clone();
        const length = Number(clone.headers.get("content-length"));
        capture.body = await boundedStreamCapture(clone.body, contentTypeOf(clone), length);
      } catch {
        capture.body = unavailableBody(contentTypeOf(source, headers), "body_clone_failed");
      }
    } else {
      capture.body = bodyCaptureFromBytes(new Uint8Array(), headers.get("content-type") || source?.headers.get("content-type") || "", false);
    }
  }
  return capture;
}

export async function captureHttpResponse(
  response: Response,
  details: SystemLogDetailSettings,
): Promise<NonNullable<SystemLogHttpCapture["response"]>> {
  const capture: NonNullable<SystemLogHttpCapture["response"]> = { status: response.status };
  if (details.responseHeaders) {
    capture.statusText = response.statusText.slice(0, 256);
    const serialized = serializedHeaders(response.headers);
    capture.headers = serialized.headers;
    if (serialized.truncated) capture.headersTruncated = true;
  }
  if (details.responseBody) {
    const contentType = contentTypeOf(response);
    try {
      const clone = response.clone();
      const length = Number(clone.headers.get("content-length"));
      capture.body = await boundedStreamCapture(clone.body, contentTypeOf(clone), length);
    } catch {
      capture.body = unavailableBody(contentType, "body_clone_failed");
    }
  }
  return capture;
}
