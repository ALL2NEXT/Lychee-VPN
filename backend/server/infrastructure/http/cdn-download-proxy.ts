import type { BackendExecutionContext, DownloadProxyCache, Env } from "../runtime/env.ts";
import { parsePublicHttpUrl } from "../../shared/public-http-url.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";

const MAX_REDIRECTS = 5;
const CONNECT_TIMEOUT_MS = 15_000;
const IDLE_TIMEOUT_MS = 20_000;
const CACHE_WRITE_STALL_MS = 2_000;
const MAX_CACHE_SECONDS = 86_400;
const MAX_CACHE_BYTES = 512 * 1024 * 1024;
const CACHE_STATUS = "x-lychee-cache";
const CACHE_EXPIRY = "x-lychee-cache-expires";
const APK_CONTENT_TYPE = "application/vnd.android.package-archive";
const RESPONSE_HEADERS = [
  "content-type", "content-length", "content-range", "etag", "last-modified", "accept-ranges",
  "cache-control", "expires", "vary", "age", "date",
];

interface ProxyDependencies {
  fetch: typeof fetch;
  cache?: DownloadProxyCache;
  now: () => number;
  idleTimeoutMs: number;
  cacheWriteTimeoutMs: number;
}

type RangeSpec = { start: number; end: number; total: number };
type CacheStatus = "HIT" | "MISS" | "BYPASS";
export interface DownloadSourceValidator { etag: string; size: number; lastModified: string }

export async function proxyCdnDownload(
  request: Request, sourceUrl: string, cacheKeyUrl: string, publicBaseUrl: string, env: Env,
  context?: BackendExecutionContext, dependencies: Partial<ProxyDependencies> = {},
  expectedSourceValidator?: DownloadSourceValidator,
) {
  if (request.method !== "GET" && request.method !== "HEAD") return jsonError(405, "method_not_allowed");

  const cacheKey = new Request(cacheKeyUrl);
  const cache = dependencies.cache || env.DOWNLOAD_PROXY_CACHE;
  const now = dependencies.now || Date.now;
  if (expectedSourceValidator) {
    const current = await probeDownloadSource(sourceUrl, publicBaseUrl, {
      fetch: dependencies.fetch || fetch,
      now,
    });
    if (!current) return jsonError(410, "download_source_changed");
    if (current.etag !== expectedSourceValidator.etag || current.size !== expectedSourceValidator.size ||
        current.lastModified !== expectedSourceValidator.lastModified) {
      return jsonError(410, "download_source_changed");
    }
  }
  const rangeHeader = request.method === "GET" ? request.headers.get("range") : null;
  const ifRange = rangeHeader ? request.headers.get("if-range") : null;
  if (cache) {
    const cached = await readCache(cache, cacheKey, rangeHeader, ifRange, request.method, now()).catch(() => null);
    if (cached) return cached;
  }

  const upstreamAbort = new AbortController();
  const signal = AbortSignal.any([upstreamAbort.signal, request.signal]);
  const fetcher = dependencies.fetch || fetch;
  let effectiveRange = rangeHeader;
  let fetched = await fetchFollowingRedirects(sourceUrl, publicBaseUrl, request.method, rangeHeader, ifRange, fetcher, now, signal, upstreamAbort);
  if (fetched instanceof Response) return fetched;
  if ([206, 416].includes(fetched.response.status) && ifRange && !ifRangeMatches(ifRange, fetched.response.headers)) {
    cancelBody(fetched.response.body);
    effectiveRange = null;
    fetched = await fetchFollowingRedirects(sourceUrl, publicBaseUrl, request.method, null, null, fetcher, now, signal, upstreamAbort);
    if (fetched instanceof Response) return fetched;
  }
  const { response: upstream, signedExpiry, unknownSignedExpiry } = fetched;
  if (upstream.status === 416) {
    cancelBody(upstream.body);
    const headers = selectHeaders(upstream.headers);
    headers.delete("content-length");
    headers.set(CACHE_STATUS, "BYPASS");
    return new Response(null, { status: 416, headers });
  }
  if (upstream.status !== 200 && upstream.status !== 206) {
    cancelBody(upstream.body);
    return jsonError(upstream.status >= 400 && upstream.status < 600 ? upstream.status : 502, "upstream_download_unavailable");
  }
  if (/(?:text\/html|application\/xhtml\+xml)/i.test(upstream.headers.get("content-type") || "")) {
    cancelBody(upstream.body);
    return jsonError(502, "upstream_did_not_return_a_file");
  }
  const encoding = upstream.headers.get("content-encoding");
  if (encoding && encoding.toLowerCase() !== "identity") {
    cancelBody(upstream.body);
    return jsonError(502, "upstream_invalid_content_encoding");
  }

  let length = contentLength(upstream.headers);
  const range = upstream.status === 206 ? contentRange(upstream.headers) : null;
  if (upstream.status === 206 && (!range || !effectiveRange ||
      !sameRange(range, parseByteRange(effectiveRange, range.total)) ||
      (length !== null && length !== range.end - range.start + 1))) {
    cancelBody(upstream.body);
    return jsonError(502, "upstream_invalid_range_response");
  }
  if (range) length = range.end - range.start + 1;
  const headers = selectHeaders(upstream.headers);
  headers.set("content-type", APK_CONTENT_TYPE);
  headers.set("content-disposition", 'attachment; filename="' + APK_FILENAME + '"');
  if (range) headers.set("accept-ranges", "bytes");
  else headers.delete("content-range");
  if (length !== null) headers.set("content-length", String(length));
  else headers.delete("content-length");
  headers.set(CACHE_STATUS, "BYPASS");
  headers.set("cache-control", "no-store");
  if (request.method === "HEAD") {
    cancelBody(upstream.body);
    return new Response(null, { status: upstream.status, headers });
  }
  if (!upstream.body) return jsonError(502, "upstream_did_not_return_a_file");

  const source = readDownload(upstream.body, signal, upstreamAbort, dependencies.idleTimeoutMs ?? IDLE_TIMEOUT_MS);
  const prefix: Uint8Array[] = [];
  const sniffBytes = range?.start ? 0 : length === 1 && range ? 1 : 2;
  try {
    const magic: number[] = [];
    while (magic.length < sniffBytes) {
      const item = await source.read();
      if (item.done) break;
      if (!item.value.byteLength) continue;
      prefix.push(item.value);
      for (const byte of item.value.subarray(0, sniffBytes - magic.length)) magic.push(byte);
    }
    if ((sniffBytes >= 1 && magic[0] !== 0x50) || (sniffBytes === 2 && magic[1] !== 0x4b)) {
      source.cancel();
      return jsonError(502, "upstream_did_not_return_an_apk");
    }
  } catch {
    source.cancel();
    return request.signal.aborted ? jsonError(499, "client_cancelled")
      : upstreamAbort.signal.aborted ? jsonError(504, "upstream_idle_timeout") : jsonError(502, "upstream_connection_failed");
  }

  const time = now();
  const ttl = cacheLifetime(upstream.headers, signedExpiry, unknownSignedExpiry, time);
  const cacheWrite = cache && upstream.status === 200 && ttl > 0 && length !== null && length <= MAX_CACHE_BYTES
    ? startCacheWrite(cache, cacheKey, headers, length, time, ttl, dependencies.cacheWriteTimeoutMs ?? CACHE_WRITE_STALL_MS, context)
    : undefined;
  if (cacheWrite) headers.set(CACHE_STATUS, "MISS");
  const body = transferDownload(source, prefix, length, cacheWrite);
  return new Response(withKnownLength(body, length), { status: upstream.status, headers });
}

export async function probeDownloadSource(
  sourceUrl: string,
  publicBaseUrl: string,
  dependencies: Pick<ProxyDependencies, "fetch" | "now"> = { fetch, now: Date.now },
): Promise<DownloadSourceValidator | null> {
  const controller = new AbortController();
  const signal = AbortSignal.timeout(CONNECT_TIMEOUT_MS);
  const fetched = await fetchFollowingRedirects(sourceUrl, publicBaseUrl, "HEAD", null, null,
    dependencies.fetch, dependencies.now, signal, controller);
  if (fetched instanceof Response) return null;
  const response = fetched.response;
  const etag = response.headers.get("etag") || "";
  const rawSize = response.headers.get("content-length") || "";
  const rawLastModified = response.headers.get("last-modified") || "";
  cancelBody(response.body);
  if (response.status !== 200 || !etag || etag.startsWith("W/") ||
      !/^\d+$/.test(rawSize) || !Number.isSafeInteger(Number(rawSize)) ||
      !rawLastModified || !Number.isFinite(Date.parse(rawLastModified))) return null;
  return { etag, size: Number(rawSize), lastModified: new Date(rawLastModified).toUTCString() };
}

async function readCache(
  cache: DownloadProxyCache, key: Request, rangeHeader: string | null, ifRange: string | null, method: string, now: number,
) {
  const full = await cache.match(key);
  if (!full) return null;
  const total = contentLength(full.headers);
  const expiry = Number(full.headers.get(CACHE_EXPIRY));
  if (full.status !== 200 || total === null || !full.body || expiry <= now) {
    cancelBody(full.body);
    return null;
  }
  if (!rangeHeader || (ifRange && !ifRangeMatches(ifRange, full.headers))) {
    return serveCached(full, method, total);
  }
  cancelBody(full.body);
  const wanted = parseByteRange(rangeHeader, total);
  if (wanted === "invalid") return null;
  if (wanted === "unsatisfiable") {
    return new Response(null, { status: 416, headers: {
      "content-range": "bytes */" + total, "accept-ranges": "bytes", [CACHE_STATUS]: "HIT",
    } });
  }
  const ranged = await cache.match(new Request(key, { headers: { range: rangeHeader } }));
  if (!ranged) return null;
  if (ranged.status !== 206 || !sameRange(contentRange(ranged.headers), wanted) ||
      ranged.headers.get(CACHE_EXPIRY) !== full.headers.get(CACHE_EXPIRY) ||
      ranged.headers.get("etag") !== full.headers.get("etag")) {
    cancelBody(ranged.body);
    return null;
  }
  return serveCached(ranged, method, wanted.end - wanted.start + 1);
}

function serveCached(cached: Response, method: string, length: number) {
  const headers = new Headers(cached.headers);
  headers.delete(CACHE_EXPIRY);
  headers.set(CACHE_STATUS, "HIT");
  headers.set("content-length", String(length));
  // The Cache API retains the remaining lifetime internally.
  headers.set("cache-control", "no-store");
  if (method === "HEAD") cancelBody(cached.body);
  const body = method === "HEAD" || !cached.body ? null : withKnownLength(cached.body, length);
  return new Response(body, { status: cached.status, headers });
}

function startCacheWrite(
  cache: DownloadProxyCache, key: Request, headers: Headers, length: number,
  now: number, ttl: number, stallMs: number, context?: BackendExecutionContext,
) {
  const branch = typeof FixedLengthStream === "undefined" ? new TransformStream<Uint8Array, Uint8Array>() : new FixedLengthStream(length);
  const writer = branch.writable.getWriter();
  const storedHeaders = new Headers(headers);
  storedHeaders.delete(CACHE_STATUS);
  storedHeaders.delete("vary");
  storedHeaders.set(CACHE_EXPIRY, String(now + ttl * 1000));
  storedHeaders.set("cache-control", "public, max-age=" + ttl);

  let active = true;
  let detachWrite: (() => void) | undefined;
  function stop(reason?: unknown) {
    if (!active) return;
    active = false;
    detachWrite?.();
    if (!branch.readable.locked) cancelBody(branch.readable);
    void writer.abort(reason).catch(() => undefined);
  }
  const put = Promise.resolve().then(() =>
    cache.put(key, new Response(branch.readable, { status: 200, headers: storedHeaders })),
  ).then(() => { active = false; detachWrite?.(); }, stop);
  context?.waitUntil(put);

  return {
    async write(chunk: Uint8Array) {
      if (!active) return;
      let timer: ReturnType<typeof setTimeout> | undefined;
      try {
        await Promise.race([
          writer.write(chunk),
          new Promise<void>((resolve, reject) => {
            detachWrite = resolve;
            timer = setTimeout(() => reject(new Error("cdn_cache_write_stalled")), stallMs);
          }),
        ]);
      } catch (error) {
        stop(error);
      } finally {
        clearTimeout(timer);
        detachWrite = undefined;
      }
    },
    close() {
      if (active) void writer.close().catch(stop);
    },
    stop,
  };
}

function transferDownload(
  source: ReturnType<typeof readDownload>, prefix: Uint8Array[], length: number | null,
  cacheWrite?: ReturnType<typeof startCacheWrite>,
) {
  let sent = 0;
  return new ReadableStream<Uint8Array>({
    async pull(controller) {
      try {
        let bytes = prefix.shift();
        if (!bytes) {
          const result = await source.read();
          if (result.done) {
            if (length !== null && sent !== length) throw new Error("upstream_download_incomplete");
            cacheWrite?.close();
            controller.close();
            return;
          }
          bytes = result.value;
        }
        sent += bytes.byteLength;
        if (length !== null && sent > length) throw new Error("upstream_download_length_mismatch");
        controller.enqueue(bytes);
        await cacheWrite?.write(bytes);
      } catch (error) {
        cacheWrite?.stop(error);
        controller.error(error);
        source.cancel(error);
      }
    },
    cancel(reason) { cacheWrite?.stop(reason); source.cancel(reason); },
  }, { highWaterMark: 0 });
}

function withKnownLength(stream: ReadableStream<Uint8Array>, length: number | null) {
  if (length === null || typeof FixedLengthStream === "undefined") return stream;
  const fixed = new FixedLengthStream(length);
  void stream.pipeTo(fixed.writable).catch(() => undefined);
  return fixed.readable;
}

function readDownload(body: ReadableStream<Uint8Array>, signal: AbortSignal, upstreamAbort: AbortController, idleMs: number) {
  const reader = body.getReader();
  let closed = false;
  function close() {
    closed = true;
    signal.removeEventListener("abort", onAbort);
    reader.releaseLock();
  }
  function cancel(reason?: unknown) {
    if (closed) return;
    closed = true;
    signal.removeEventListener("abort", onAbort);
    if (!upstreamAbort.signal.aborted) upstreamAbort.abort(reason);
    void reader.cancel(reason).catch(() => undefined).finally(() => reader.releaseLock());
  }
  const onAbort = () => cancel(signal.reason);
  if (signal.aborted) onAbort();
  else signal.addEventListener("abort", onAbort, { once: true });
  return {
    async read() {
      signal.throwIfAborted();
      if (closed) return { done: true } as const;
      const timeout = setTimeout(() => upstreamAbort.abort(new Error("upstream_idle_timeout")), idleMs);
      try {
        const result = await reader.read();
        signal.throwIfAborted();
        if (result.done) close();
        return result;
      } finally { clearTimeout(timeout); }
    },
    cancel,
  };
}

async function fetchFollowingRedirects(
  sourceUrl: string, publicBaseUrl: string, method: string, range: string | null, ifRange: string | null,
  fetcher: typeof fetch, now: () => number, signal: AbortSignal, controller: AbortController,
) {
  let current: URL;
  try { current = parsePublicHttpUrl(sourceUrl); } catch { return jsonError(400, "invalid_download_source"); }
  const visited = new Set<string>();
  const headers = new Headers({ "accept-encoding": "identity" });
  if (range) headers.set("range", range);
  if (ifRange) headers.set("if-range", ifRange);
  let signedExpiry: number | null = null;
  let unknownSignedExpiry = false;

  for (let redirects = 0; ; redirects += 1) {
    if (isSelfDownloadUrl(current, publicBaseUrl)) return jsonError(400, "download_proxy_loop_rejected");
    if (visited.has(current.href)) return jsonError(502, "upstream_redirect_loop");
    visited.add(current.href);
    const signature = signedUrlExpiry(current, now());
    if (signature.isSigned && signature.expiry === null) unknownSignedExpiry = true;
    if (signature.expiry !== null) signedExpiry = Math.min(signedExpiry ?? Infinity, signature.expiry);

    let response: Response;
    const timeout = setTimeout(() => controller.abort(new Error("upstream_timeout")), CONNECT_TIMEOUT_MS);
    try {
      response = await fetcher(current.href, { method, headers, redirect: "manual", signal });
    } catch {
      return controller.signal.aborted ? jsonError(504, "upstream_timeout")
        : signal.aborted ? jsonError(499, "client_cancelled") : jsonError(502, "upstream_connection_failed");
    } finally { clearTimeout(timeout); }
    if (![301, 302, 303, 307, 308].includes(response.status)) return { response, signedExpiry, unknownSignedExpiry };
    cancelBody(response.body);
    const location = response.headers.get("location");
    if (!location || redirects >= MAX_REDIRECTS) return jsonError(502, "upstream_redirect_rejected");
    try {
      current = parsePublicHttpUrl(new URL(location, current).href);
      if (current.hash || isSelfDownloadUrl(current, publicBaseUrl)) throw new Error();
    } catch { return jsonError(502, "upstream_redirect_rejected"); }
  }
}

function parseByteRange(header: string, total: number): RangeSpec | "unsatisfiable" | "invalid" {
  const match = /^bytes=(\d*)-(\d*)$/i.exec(header.trim());
  if (!match || (!match[1] && !match[2])) return "invalid";
  const suffix = match[1] ? null : Number(match[2]);
  const start = suffix === null ? Number(match[1]) : Math.max(0, total - suffix);
  const end = suffix !== null || !match[2] ? total - 1 : Number(match[2]);
  if (suffix === 0 || !Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || start >= total || end < start) {
    return "unsatisfiable";
  }
  return { start, end: Math.min(end, total - 1), total };
}

function sameRange(range: RangeSpec | null, wanted: ReturnType<typeof parseByteRange>) {
  return Boolean(range && typeof wanted === "object" &&
    wanted.start === range.start && wanted.end === range.end && wanted.total === range.total);
}

function contentLength(headers: Headers) {
  const raw = headers.get("content-length");
  const size = Number(raw);
  return raw && /^\d+$/.test(raw) && Number.isSafeInteger(size) ? size : null;
}

function contentRange(headers: Headers): RangeSpec | null {
  const match = /^bytes\s+(\d+)-(\d+)\/(\d+)$/i.exec(headers.get("content-range")?.trim() || "");
  if (!match) return null;
  const [start, end, total] = match.slice(1).map(Number);
  return [start, end, total].every(Number.isSafeInteger) && end >= start && total > end ? { start, end, total } : null;
}

function cacheLifetime(headers: Headers, signedExpiry: number | null, unknownSignedExpiry: boolean, now: number) {
  const control = headers.get("cache-control") || "";
  const vary = headers.get("vary");
  if (/\b(?:no-store|private|no-cache)\b/i.test(control) || unknownSignedExpiry ||
      (vary && vary.trim().toLowerCase() !== "accept-encoding") || headers.has("set-cookie")) return 0;
  const seconds = (name: string) => {
    const values = Array.from(control.matchAll(new RegExp("(?:^|,)\\s*" + name + '\\s*=\\s*"?(\\d+)', "gi")),
      (item) => Number(item[1]));
    return values.length ? Math.min(...values) : NaN;
  };
  const sMaxAge = seconds("s-maxage");
  const maxAge = seconds("max-age");
  const expiresAt = Date.parse(headers.get("expires") || "");
  const date = Date.parse(headers.get("date") || "");
  const age = Math.max(0, Number(headers.get("age")) || 0, Number.isFinite(date) ? Math.floor((now - date) / 1000) : 0);
  let ttl = Number.isFinite(sMaxAge) ? sMaxAge - age : Number.isFinite(maxAge) ? maxAge - age
    : Number.isFinite(expiresAt) ? Math.floor((expiresAt - now) / 1000) : 300;
  if (signedExpiry !== null) ttl = Math.min(ttl, Math.floor((signedExpiry - now) / 1000));
  return Math.max(0, Math.min(ttl, MAX_CACHE_SECONDS));
}

function signedUrlExpiry(url: URL, now: number) {
  const keys = Array.from(url.searchParams.keys(), (key) => key.toLowerCase());
  const isSigned = keys.some((key) => /(?:token|signature|^sig$|x-amz-|x-goog-|^se$|^sp$|^sv$|policy|key-pair-id|^auth$)/i.test(key));
  if (!isSigned) return { isSigned: false, expiry: null as number | null };
  const params = new Map(Array.from(url.searchParams, ([key, value]) => [key.toLowerCase(), value]));
  const value = (key: string) => params.get(key.toLowerCase()) || "";
  let expiry: number | null = null;
  for (const key of ["expires", "expiry", "expires_at", "exp", "se"]) {
    const raw = value(key);
    if (!raw) continue;
    const numeric = /^\d+$/.test(raw) ? Number(raw) : NaN;
    const parsed = Number.isFinite(numeric)
      ? (numeric < 10_000_000_000 ? numeric * 1000 : numeric)
      : Date.parse(raw);
    if (Number.isFinite(parsed)) expiry = parsed;
    break;
  }
  if (expiry === null) {
    const dateText = value("X-Amz-Date") || value("X-Goog-Date");
    const durationText = value("X-Amz-Expires") || value("X-Goog-Expires");
    const date = /^\d{8}T\d{6}Z$/.test(dateText)
      ? Date.parse(`${dateText.slice(0, 4)}-${dateText.slice(4, 6)}-${dateText.slice(6, 8)}T${dateText.slice(9, 11)}:${dateText.slice(11, 13)}:${dateText.slice(13, 15)}Z`)
      : NaN;
    const duration = Number(durationText);
    if (Number.isFinite(date) && /^\d+$/.test(durationText) && Number.isFinite(duration)) expiry = date + duration * 1000;
  }
  if (expiry !== null && expiry <= now) return { isSigned: true, expiry: now };
  return { isSigned: true, expiry };
}

function ifRangeMatches(value: string, headers: Headers) {
  const etag = headers.get("etag");
  if (value.startsWith('"') || value.startsWith("W/")) return Boolean(etag && etag === value && !value.startsWith("W/"));
  const modified = headers.get("last-modified");
  return Boolean(modified && Date.parse(value) === Date.parse(modified));
}


function isSelfDownloadUrl(url: URL, publicBaseUrl: string) {
  const base = new URL(publicBaseUrl);
  return url.origin === base.origin && /^\/download(?:\/|$)/.test(url.pathname);
}

function selectHeaders(upstream: Headers) {
  const headers = new Headers();
  for (const name of RESPONSE_HEADERS) {
    const value = upstream.get(name);
    if (value !== null) headers.set(name, value);
  }
  return headers;
}

function cancelBody(body: ReadableStream | null) {
  if (body) void body.cancel().catch(() => undefined);
}

function jsonError(status: number, error: string) {
  return new Response(JSON.stringify({ error }), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", [CACHE_STATUS]: "BYPASS" },
  });
}
