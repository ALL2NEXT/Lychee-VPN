import type { SystemLogDetailSettings, SystemLogHttpBodyCapture, SystemLogHttpCapture } from "../../shared/observability.ts";

export const MAX_SYSTEM_LOG_BODY_BYTES = 32 * 1024;
const MAX_HEADER_BYTES = 8 * 1024;
const MAX_HEADER_COUNT = 100;
const MAX_HEADER_VALUE_LENGTH = 2048;
const BODY_READ_TIMEOUT_MS = 350;

function normalizedSecretName(value: string) {
  return value.toLowerCase().replace(/[^a-z0-9]/g, "");
}

export function isSensitiveHttpField(value: string) {
  const name = normalizedSecretName(value);
  return ["key", "auth", "code", "signature", "sig", "otp"].includes(name) ||
    /authorization|proxyauthorization|password|passwd|token|secret|cookie|privatekey|apikey|accesskey|encryptionkey|registrationcode|activationcode|subscriptionkey|credential|clientsecret|uuid|psk|clientid|username/.test(name);
}

function contentTypeOf(message: Request | Response, headers?: Headers) {
  return headers?.get("content-type") || message.headers.get("content-type") || "";
}

function redactPath(pathname: string) {
  const segments = pathname.split("/");
  for (let index = 1; index < segments.length - 1; index += 1) {
    if (/^(?:sub|subscribe|subscription|token|secret|password|credential|auth|key|code|verify|verification|activation|recovery|reset-token|reset-password)$/i.test(segments[index])) {
      segments[index + 1] = "[REDACTED]";
    }
  }
  return segments.join("/");
}

export function sanitizeHttpUrl(raw: string) {
  try {
    const url = new URL(raw);
    url.username = "";
    url.password = "";
    url.pathname = redactPath(url.pathname);
    for (const key of [...url.searchParams.keys()]) {
      if (isSensitiveHttpField(key)) url.searchParams.delete(key);
    }
    return url.toString().slice(0, 2048);
  } catch {
    return "[UNAVAILABLE]";
  }
}

export function outboundTargetPath(raw: string) {
  try {
    const url = new URL(raw);
    const host = url.hostname.toLowerCase() + (url.port ? `:${url.port}` : "");
    const path = redactPath(url.pathname).replace(/\/{2,}/g, "/");
    return `${host}${path === "/" ? "" : path}`.slice(0, 300);
  } catch {
    return "unknown-host";
  }
}

export function outboundTargetHost(raw: string) {
  try { return new URL(raw).host.toLowerCase().slice(0, 255); }
  catch { return "unknown-host"; }
}

export function shouldOmitSensitiveHttpBody(raw: string) {
  try {
    const url = new URL(raw);
    const sensitivePath = url.pathname.split("/").some((segment) =>
      /^(?:auth(?:entication)?|login|refresh|token|subscription|subscribe|sub|nodes?|configs?|credentials?|verify|verification|activation|recovery|reset-token|reset-password)$/i.test(segment));
    const sensitiveQuery = [...url.searchParams.keys()].some(isSensitiveHttpField);
    return sensitivePath || sensitiveQuery;
  } catch {
    return true;
  }
}

function sanitizeText(value: string) {
  let text = value
    .replace(/(<(?:password|passwd|token|secret|api[_-]?key|private[_-]?key|authorization|cookie|uuid|psk)\b[^>]*>)[\s\S]*?(<\/(?:password|passwd|token|secret|api[_-]?key|private[_-]?key|authorization|cookie|uuid|psk)\s*>)/gi, "$1[REDACTED]$2")
    .replace(/(["']?(?:password|passwd|token|secret|api[_-]?key|private[_-]?key|authorization|cookie|subscription[_-]?key|uuid|psk|client[_-]?id|user(?:name)?)['"]?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\s,;}{]+)/gi, "$1[REDACTED]")
    .replace(/\b(?:[A-Za-z][A-Za-z0-9+.-]{1,20}):\/\/[^\s"'<>]+/g, (candidate) => {
      if (/^(?:vless|vmess|trojan|ss|ssr|hysteria2?|tuic|wireguard):\/\//i.test(candidate)) {
        return "[REDACTED_NODE_CREDENTIAL]";
      }
      return sanitizeHttpUrl(candidate);
    })
    .replace(/\b[A-Za-z0-9_-]{16,}\.[A-Za-z0-9_-]{16,}\.[A-Za-z0-9_-]{8,}\b/g, "[REDACTED_TOKEN]");
  return text.slice(0, MAX_SYSTEM_LOG_BODY_BYTES);
}

function sanitizeJson(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(sanitizeJson);
  if (!value || typeof value !== "object") return typeof value === "string" ? sanitizeText(value) : value;
  return Object.fromEntries(Object.entries(value).map(([key, item]) => [
    key,
    isSensitiveHttpField(key) ? "[REDACTED]" : sanitizeJson(item),
  ]));
}

function sanitizeFormData(value: string) {
  const params = new URLSearchParams(value);
  for (const key of [...params.keys()]) {
    params.set(key, isSensitiveHttpField(key) ? "[REDACTED]" : sanitizeText(params.get(key) || ""));
  }
  return params.toString();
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
    let sanitized = sanitizeText(data);
    if (mediaType.endsWith("json") || /^[\s]*[\[{]/.test(data)) {
      try {
        sanitized = JSON.stringify(sanitizeJson(JSON.parse(data)));
      } catch {
        // Keep malformed JSON as sanitized text so capture does not fail the request.
      }
    } else if (mediaType === "application/x-www-form-urlencoded") {
      sanitized = sanitizeFormData(data);
    }
    return { contentType, encoding: "utf-8", data: sanitized, available: true, truncated };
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
      values[key] = isSensitiveHttpField(key) ? "[REDACTED]" : sanitizeText(value);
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
    if (isSensitiveHttpField(name)) continue;
    if (result.length >= MAX_HEADER_COUNT || size >= MAX_HEADER_BYTES) { truncated = true; break; }
    const safe = sanitizeText(value).slice(0, MAX_HEADER_VALUE_LENGTH);
    if (safe.length < value.length) truncated = true;
    const remaining = MAX_HEADER_BYTES - size - name.length - 2;
    if (remaining <= 0) { truncated = true; break; }
    const bounded = safe.slice(0, remaining);
    result.push([name.slice(0, 128), bounded]);
    size += name.length + bounded.length + 2;
    if (bounded.length < safe.length) { truncated = true; break; }
  }
  return { headers: result, truncated };
}

function unavailableFor(contentType: string, reason: string) {
  return unavailableBody(contentType, reason);
}

export async function captureHttpRequest(
  input: RequestInfo | URL,
  init: RequestInit | undefined,
  details: SystemLogDetailSettings,
  omitBody = false,
): Promise<NonNullable<SystemLogHttpCapture["request"]>> {
  const source = input instanceof Request ? input : null;
  const method = (init?.method || source?.method || "GET").toUpperCase().slice(0, 16);
  const rawUrl = source?.url || String(input);
  const headers = mergedRequestHeaders(input, init);
  const capture: NonNullable<SystemLogHttpCapture["request"]> = { method };
  if (details.requestUrl) capture.url = sanitizeHttpUrl(rawUrl);
  if (details.requestHeaders) {
    const serialized = serializedHeaders(headers);
    capture.headers = serialized.headers;
    if (serialized.truncated) capture.headersTruncated = true;
  }
  if (details.requestBody) {
    if (omitBody || shouldOmitSensitiveHttpBody(rawUrl)) {
      capture.body = unavailableFor(headers.get("content-type") || source?.headers.get("content-type") || "", "sensitive_endpoint");
    } else if (init?.body != null) {
      capture.body = await boundedBodyInit(init.body, headers.get("content-type") || source?.headers.get("content-type") || "");
    } else if (source?.body) {
      try {
        const clone = source.clone();
        const length = Number(clone.headers.get("content-length"));
        capture.body = await boundedStreamCapture(clone.body, contentTypeOf(clone), length);
      } catch {
        capture.body = unavailableFor(contentTypeOf(source, headers), "body_clone_failed");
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
  omitBody = false,
): Promise<NonNullable<SystemLogHttpCapture["response"]>> {
  const capture: NonNullable<SystemLogHttpCapture["response"]> = { status: response.status };
  if (details.responseHeaders) {
    capture.statusText = sanitizeText(response.statusText).slice(0, 256);
    const serialized = serializedHeaders(response.headers);
    capture.headers = serialized.headers;
    if (serialized.truncated) capture.headersTruncated = true;
  }
  if (details.responseBody) {
    const contentType = contentTypeOf(response);
    if (omitBody) {
      capture.body = unavailableFor(contentType, "sensitive_endpoint");
    } else {
      try {
        const clone = response.clone();
        const length = Number(clone.headers.get("content-length"));
        capture.body = await boundedStreamCapture(clone.body, contentTypeOf(clone), length);
      } catch {
        capture.body = unavailableFor(contentType, "body_clone_failed");
      }
    }
  }
  return capture;
}

export function sanitizeHttpError(error: unknown) {
  const name = error instanceof Error ? error.name : "Error";
  const message = error instanceof Error ? error.message : String(error);
  return sanitizeText(`${name}: ${message}`).slice(0, 300);
}
