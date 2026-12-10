import type { BackendExecutionContext, DownloadProxyCache, Env } from "../runtime/env.ts";
import { parsePublicHttpUrl } from "../../shared/public-http-url.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";

const MAX_REDIRECTS = 5;
const CONNECT_TIMEOUT_MS = 15_000;
const MAX_CACHE_SECONDS = 86_400;
const MAX_CACHE_BYTES = 512 * 1024 * 1024;
const APK_CONTENT_TYPE = "application/vnd.android.package-archive";
const RESPONSE_HEADERS = [
  "content-type", "content-length", "content-range", "etag", "last-modified", "accept-ranges",
  "cache-control", "expires", "vary",
];

interface ProxyDependencies {
  fetch: typeof fetch;
  cache?: DownloadProxyCache;
  now: () => number;
}

interface RangeSpec {
  start: number;
  end: number;
  total: number;
}

interface CachePolicy {
  ttlSeconds: number;
  cacheable: boolean;
}

export async function proxyCdnDownload(
  request: Request,
  sourceUrl: string,
  cacheKeyUrl: string,
  publicBaseUrl: string,
  env: Env,
  context?: BackendExecutionContext,
  dependencies: Partial<ProxyDependencies> = {},
) {
  if (request.method !== "GET" && request.method !== "HEAD") return jsonError(405, "method_not_allowed");

  const cacheKey = new Request(cacheKeyUrl, { method: "GET" });
  const cache = dependencies.cache || env.DOWNLOAD_PROXY_CACHE;
  if (cache) {
    try {
      const cached = await cache.match(cacheKey);
      if (cached?.status === 200 && cached.body) {
        const cacheResponse = serveCachedResponse(request, cached);
        if (cacheResponse) return cacheResponse;
      }
    } catch {
      // Cache failures do not block the streamed origin response.
    }
  }

  const fetcher = dependencies.fetch || fetch;
  const now = dependencies.now || Date.now;
  const fetched = await fetchFollowingRedirects(request, sourceUrl, publicBaseUrl, fetcher, now);
  if (fetched instanceof Response) return fetched;
  const { response: upstream, finalUrl, signedExpiry, unknownSignedExpiry } = fetched;

  if (upstream.status === 416) {
    return new Response(null, { status: 416, headers: selectHeaders(upstream.headers, true) });
  }
  if (upstream.status !== 200 && upstream.status !== 206) {
    await cancelBody(upstream.body);
    return jsonError(upstream.status >= 400 && upstream.status < 600 ? upstream.status : 502, "upstream_download_unavailable");
  }
  if (isHtml(upstream.headers.get("content-type"))) {
    await cancelBody(upstream.body);
    return jsonError(502, "upstream_did_not_return_a_file");
  }
  if (upstream.status === 206 && !validContentRange(upstream.headers.get("content-range"))) {
    await cancelBody(upstream.body);
    return jsonError(502, "upstream_invalid_range_response");
  }

  let body = upstream.body;
  const contentRangeStart = upstream.status === 206
    ? Number(/^bytes\s+(\d+)-/i.exec(upstream.headers.get("content-range") || "")?.[1])
    : 0;
  if (request.method === "GET" && body && (upstream.status === 200 || contentRangeStart === 0)) {
    const peeked = await peekBody(body, 2);
    body = peeked.stream;
    if (!peeked.prefix || peeked.prefix[0] !== 0x50 || peeked.prefix[1] !== 0x4b) {
      await cancelBody(body);
      return jsonError(502, "upstream_did_not_return_an_apk");
    }
  } else if (request.method === "GET" && !body) {
    return jsonError(502, "upstream_did_not_return_a_file");
  }

  const headers = selectHeaders(upstream.headers);
  headers.set("content-type", APK_CONTENT_TYPE);
  headers.set("content-disposition", `attachment; filename="${APK_FILENAME}"`);
  headers.set("accept-ranges", "bytes");
  const response = new Response(request.method === "HEAD" ? null : body, {
    status: upstream.status,
    statusText: upstream.statusText,
    headers,
  });

  if (request.method === "GET" && upstream.status === 200 && cache && response.body) {
    const policy = cachePolicy(upstream.headers, finalUrl, signedExpiry, unknownSignedExpiry, now());
    const lengthText = upstream.headers.get("content-length");
    const knownLength = lengthText && /^\d+$/.test(lengthText) ? Number(lengthText) : null;
    const vary = upstream.headers.get("vary") || "";
    if (policy.cacheable && policy.ttlSeconds > 0 && knownLength !== null &&
        knownLength <= MAX_CACHE_BYTES && vary.trim() !== "*") {
      const cacheHeaders = new Headers(response.headers);
      cacheHeaders.set("cache-control", `public, max-age=${policy.ttlSeconds}`);
      cacheHeaders.delete("vary");
      const cacheResponse = new Response(response.clone().body, {
        status: 200,
        headers: cacheHeaders,
      });
      const cacheWrite = cache.put(cacheKey, cacheResponse).catch(() => undefined);
      if (context) context.waitUntil(cacheWrite);
      else void cacheWrite;
      response.headers.set("cache-control", `public, max-age=${policy.ttlSeconds}`);
    }
  }
  return response;
}

async function fetchFollowingRedirects(
  request: Request,
  sourceUrl: string,
  publicBaseUrl: string,
  fetcher: typeof fetch,
  now: () => number,
) {
  let current: URL;
  try { current = parsePublicHttpUrl(sourceUrl); } catch { return jsonError(400, "invalid_download_source"); }
  const visited = new Set<string>();
  let redirects = 0;
  let earliestSignedExpiry: number | null = null;
  let unknownSignedExpiry = false;
  const controller = new AbortController();
  const onClientAbort = () => controller.abort(request.signal.reason);
  if (request.signal.aborted) controller.abort(request.signal.reason);
  else request.signal.addEventListener("abort", onClientAbort, { once: true });

  try {
    while (true) {
      if (isSelfDownloadUrl(current, publicBaseUrl)) return jsonError(400, "download_proxy_loop_rejected");
      if (visited.has(current.href)) return jsonError(502, "upstream_redirect_loop");
      visited.add(current.href);
      const signature = signedUrlExpiry(current, now());
      if (signature.isSigned && signature.expiry === null) unknownSignedExpiry = true;
      if (signature.expiry !== null) earliestSignedExpiry = earliestSignedExpiry === null
        ? signature.expiry : Math.min(earliestSignedExpiry, signature.expiry);

      const headers = new Headers({ "accept-encoding": "identity" });
      const range = request.headers.get("range");
      const ifRange = request.headers.get("if-range");
      if (range) headers.set("range", range);
      if (ifRange) headers.set("if-range", ifRange);
      const timeout = setTimeout(() => controller.abort(new Error("upstream_timeout")), CONNECT_TIMEOUT_MS);
      let upstream: Response;
      try {
        upstream = await fetcher(current.href, {
          method: request.method,
          headers,
          redirect: "manual",
          signal: controller.signal,
        });
      } catch {
        if (request.signal.aborted) return jsonError(499, "client_cancelled");
        if (controller.signal.aborted) return jsonError(504, "upstream_timeout");
        return jsonError(502, "upstream_connection_failed");
      } finally {
        clearTimeout(timeout);
      }

      if (![301, 302, 303, 307, 308].includes(upstream.status)) {
        return { response: upstream, finalUrl: current, signedExpiry: earliestSignedExpiry, unknownSignedExpiry };
      }
      const location = upstream.headers.get("location");
      await cancelBody(upstream.body);
      if (!location || redirects >= MAX_REDIRECTS) return jsonError(502, "upstream_redirect_rejected");
      let target: URL;
      try {
        target = parsePublicHttpUrl(new URL(location, current).href);
      } catch {
        return jsonError(502, "upstream_redirect_rejected");
      }
      if (target.hash || isSelfDownloadUrl(target, publicBaseUrl)) return jsonError(502, "upstream_redirect_rejected");
      current = target;
      redirects += 1;
    }
  } finally {
    request.signal.removeEventListener("abort", onClientAbort);
  }
}

function serveCachedResponse(request: Request, cached: Response) {
  const total = Number(cached.headers.get("content-length"));
  if (!Number.isSafeInteger(total) || total < 0) return null;
  const ifRange = request.headers.get("if-range");
  if (ifRange && !ifRangeMatches(ifRange, cached.headers)) return request.method === "HEAD"
    ? new Response(null, { status: 200, headers: cached.headers })
    : cached;

  const rangeHeader = request.headers.get("range");
  if (!rangeHeader) return request.method === "HEAD"
    ? new Response(null, { status: 200, headers: cached.headers })
    : cached;
  const range = parseByteRange(rangeHeader, total);
  if (range === "multiple_or_invalid") return null;
  if (range === "unsatisfiable") {
    return new Response(null, {
      status: 416,
      headers: { "content-range": `bytes */${total}`, "accept-ranges": "bytes" },
    });
  }
  const length = range.end - range.start + 1;
  const headers = new Headers(cached.headers);
  headers.set("content-range", `bytes ${range.start}-${range.end}/${total}`);
  headers.set("content-length", String(length));
  headers.set("accept-ranges", "bytes");
  return new Response(request.method === "HEAD" ? null : sliceBody(cached.body!, range.start, length), {
    status: 206,
    headers,
  });
}

function parseByteRange(header: string, total: number): RangeSpec | "unsatisfiable" | "multiple_or_invalid" {
  if (!header.startsWith("bytes=") || header.includes(",")) return "multiple_or_invalid";
  const match = /^bytes=(\d*)-(\d*)$/.exec(header.trim());
  if (!match || (!match[1] && !match[2])) return "multiple_or_invalid";
  let start: number;
  let end: number;
  if (!match[1]) {
    const suffix = Number(match[2]);
    if (!Number.isSafeInteger(suffix) || suffix <= 0) return "unsatisfiable";
    start = Math.max(0, total - suffix);
    end = total - 1;
  } else {
    start = Number(match[1]);
    end = match[2] ? Number(match[2]) : total - 1;
  }
  if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || start >= total || end < start) {
    return "unsatisfiable";
  }
  return { start, end: Math.min(end, total - 1), total };
}

function sliceBody(body: ReadableStream<Uint8Array>, start: number, length: number) {
  const reader = body.getReader();
  let skipped = 0;
  let sent = 0;
  return new ReadableStream<Uint8Array>({
    async pull(controller) {
      try {
        while (sent < length) {
          const item = await reader.read();
          if (item.done) {
            controller.close();
            return;
          }
          let chunk = item.value;
          if (skipped < start) {
            const skip = Math.min(start - skipped, chunk.byteLength);
            skipped += skip;
            chunk = chunk.subarray(skip);
            if (!chunk.byteLength) continue;
          }
          const take = Math.min(length - sent, chunk.byteLength);
          controller.enqueue(chunk.subarray(0, take));
          sent += take;
          if (sent === length) {
            void reader.cancel();
            controller.close();
          }
          return;
        }
        controller.close();
      } catch (error) {
        controller.error(error);
      }
    },
    cancel(reason) { return reader.cancel(reason); },
  });
}

async function peekBody(body: ReadableStream<Uint8Array>, count: number) {
  const reader = body.getReader();
  const chunks: Uint8Array[] = [];
  let byteCount = 0;
  while (byteCount < count) {
    const item = await reader.read();
    if (item.done) break;
    chunks.push(item.value);
    byteCount += item.value.byteLength;
  }
  const prefix = new Uint8Array(Math.min(byteCount, count));
  let offset = 0;
  for (const chunk of chunks) {
    const take = Math.min(prefix.length - offset, chunk.byteLength);
    if (take > 0) prefix.set(chunk.subarray(0, take), offset);
    offset += take;
    if (offset >= prefix.length) break;
  }
  let sent = false;
  const stream = new ReadableStream<Uint8Array>({
    async pull(controller) {
      if (!sent) {
        sent = true;
        if (chunks.length) {
          for (const chunk of chunks) controller.enqueue(chunk);
          return;
        }
      }
      try {
        const item = await reader.read();
        if (item.done) controller.close();
        else controller.enqueue(item.value);
      } catch (error) {
        controller.error(error);
      }
    },
    cancel(reason) { return reader.cancel(reason); },
  });
  return { prefix, stream };
}

function cachePolicy(headers: Headers, url: URL, signedExpiry: number | null, unknownSignedExpiry: boolean, now: number): CachePolicy {
  const cacheControl = headers.get("cache-control") || "";
  if (/\b(?:no-store|private|no-cache)\b/i.test(cacheControl) || unknownSignedExpiry) {
    return { ttlSeconds: 0, cacheable: false };
  }
  const maxAgeMatch = /(?:^|,)\s*(?:s-maxage|max-age)\s*=\s*"?(\d+)/i.exec(cacheControl);
  const expiresHeader = headers.get("expires");
  const expiresAt = expiresHeader ? Date.parse(expiresHeader) : NaN;
  let ttl = maxAgeMatch ? Number(maxAgeMatch[1])
    : Number.isFinite(expiresAt) ? Math.floor((expiresAt - now) / 1000)
      : 300;
  if (signedExpiry !== null) ttl = Math.min(ttl, Math.floor((signedExpiry - now) / 1000));
  const urlSignature = signedUrlExpiry(url, now);
  if (urlSignature.isSigned && urlSignature.expiry === null) return { ttlSeconds: 0, cacheable: false };
  if (urlSignature.expiry !== null) ttl = Math.min(ttl, Math.floor((urlSignature.expiry - now) / 1000));
  ttl = Math.min(ttl, MAX_CACHE_SECONDS);
  return { ttlSeconds: Math.max(0, ttl), cacheable: ttl > 0 };
}

function signedUrlExpiry(url: URL, now: number) {
  const keys = Array.from(url.searchParams.keys(), (key) => key.toLowerCase());
  const isSigned = keys.some((key) => /(?:token|signature|^sig$|x-amz-|x-goog-|^se$|^sp$|^sv$|policy|key-pair-id|^auth$)/i.test(key));
  if (!isSigned) return { isSigned: false, expiry: null as number | null };
  const value = (key: string) => url.searchParams.get(key) || url.searchParams.get(key.toLowerCase()) || "";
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
    if (Number.isFinite(date) && Number.isFinite(duration) && duration >= 0) expiry = date + duration * 1000;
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

function validContentRange(value: string | null) {
  const match = /^bytes\s+(\d+)-(\d+)\/(\d+)$/i.exec(value?.trim() || "");
  if (!match) return false;
  const start = Number(match[1]);
  const end = Number(match[2]);
  const total = Number(match[3]);
  return Number.isSafeInteger(start) && Number.isSafeInteger(end) && Number.isSafeInteger(total) &&
    start >= 0 && end >= start && total > end;
}

function isSelfDownloadUrl(url: URL, publicBaseUrl: string) {
  const base = new URL(publicBaseUrl);
  return url.origin === base.origin && /^\/download(?:\/|$)/.test(url.pathname);
}

function isHtml(value: string | null) {
  return Boolean(value && /(?:text\/html|application\/xhtml\+xml)/i.test(value));
}

function selectHeaders(upstream: Headers, rangeOnly = false) {
  const headers = new Headers();
  for (const name of RESPONSE_HEADERS) {
    if (rangeOnly && !["content-range", "accept-ranges", "etag", "last-modified"].includes(name)) continue;
    const value = upstream.get(name);
    if (value !== null) headers.set(name, value);
  }
  return headers;
}

async function cancelBody(body: ReadableStream<Uint8Array> | null) {
  if (!body) return;
  try { await body.cancel(); } catch {}
}

function jsonError(status: number, error: string) {
  return new Response(JSON.stringify({ error }), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}
