import type { Env } from "../../infrastructure/runtime/env.ts";
import type { SubscriptionGroup, SubscriptionSource } from "./subscription.types.ts";
import {
  DEFAULT_SUBSCRIPTION_CACHE_MINUTES,
  MAX_MANAGED_SUBSCRIPTION_BYTES,
  SUBSCRIPTION_CACHE_KEY_PREFIX,
} from "./subscription.constants.ts";
import { normalizeRemoteUrl } from "./format/index.ts";
import { decodeBase64, encodeBase64 } from "./format/text.ts";
import { loadSubscriptionCacheMetadata, saveSubscriptionCacheMetadata } from "./cache/subscription-cache.repository.ts";
import { observedFetch } from "../../infrastructure/runtime/observability.ts";
import { decodeExternalSubscriptionContent } from "./format/content.ts";
import { normalizeSubscriptionCacheMinutes } from "./subscription.domain.ts";

export function subscriptionCacheKey(source: SubscriptionSource) {
  return `${SUBSCRIPTION_CACHE_KEY_PREFIX}${source.id}`;
}

function subscriptionTrafficCacheKey(source: SubscriptionSource) {
  return `${subscriptionCacheKey(source)}:traffic`;
}

export interface SubscriptionTrafficMetadata {
  uploadBytes: number | null;
  downloadBytes: number | null;
  totalBytes: number | null;
  expireAtMillis: number | null;
  remainingBytes?: number | null;
  resetAtMillis?: number | null;
}

// 兼容客户端读取的 Subscription-Userinfo 头，数字字段统一转换为字节和毫秒。
function parseSubscriptionUserInfo(value: string | null): SubscriptionTrafficMetadata | null {
  if (!value) return null;
  const fields = new Map<string, number>();
  for (const part of value.split(/[;,]/)) {
    const separator = part.indexOf("=");
    if (separator <= 0) continue;
    const key = part.slice(0, separator).trim().toLowerCase();
    if (!["upload", "download", "total", "expire"].includes(key)) continue;
    const raw = part.slice(separator + 1).trim();
    if (!/^\d+$/.test(raw)) continue;
    const number = Number(raw);
    if (!Number.isSafeInteger(number) || number < 0) continue;
    fields.set(key, number);
  }
  if (!fields.size) return null;
  const expireSeconds = fields.get("expire") || 0;
  const expireAtMillis = expireSeconds > 0 && expireSeconds <= Math.floor(Number.MAX_SAFE_INTEGER / 1000)
    ? expireSeconds * 1000
    : null;
  return {
    uploadBytes: fields.get("upload") ?? null,
    downloadBytes: fields.get("download") ?? null,
    totalBytes: fields.get("total") ?? null,
    expireAtMillis,
  };
}

function cachedSubscriptionTraffic(value: unknown): SubscriptionTrafficMetadata | null {
  if (!value || typeof value !== "object") return null;
  const metadata = value as Partial<SubscriptionTrafficMetadata>;
  const normalize = (item: unknown) => {
    if (item === null || item === undefined) return null;
    const number = Number(item);
    return Number.isSafeInteger(number) && number >= 0 ? number : null;
  };
  const traffic = {
    uploadBytes: normalize(metadata.uploadBytes),
    downloadBytes: normalize(metadata.downloadBytes),
    totalBytes: normalize(metadata.totalBytes),
    expireAtMillis: normalize(metadata.expireAtMillis),
    remainingBytes: normalize(metadata.remainingBytes),
    resetAtMillis: normalize(metadata.resetAtMillis),
  };
  return traffic.uploadBytes !== null || traffic.downloadBytes !== null ||
      traffic.totalBytes !== null || traffic.expireAtMillis !== null ||
      traffic.remainingBytes !== null || traffic.resetAtMillis !== null
    ? traffic
    : null;
}

interface LegacySubscriptionCache {
  url: string;
  content: string;
  cachedAt: number;
  trafficFetched: boolean;
  traffic: unknown;
}

function legacySubscriptionCache(value: string): LegacySubscriptionCache | null {
  try {
    const parsed: unknown = JSON.parse(value);
    if (!parsed || typeof parsed !== "object") return null;
    const record = parsed as Record<string, unknown>;
    if (typeof record.url !== "string" || typeof record.content !== "string") return null;
    const cachedAt = Number(record.cachedAt);
    return {
      url: record.url,
      content: record.content,
      cachedAt: Number.isSafeInteger(cachedAt) && cachedAt >= 0 ? cachedAt : Date.now(),
      trafficFetched: record.trafficFetched === true,
      traffic: record.traffic,
    };
  } catch {
    return null;
  }
}

async function readSubscriptionCache(env: Env, source: SubscriptionSource) {
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  let metadata = await loadSubscriptionCacheMetadata(env, source.id);
  let contentValue = await env.CONFIG.get(subscriptionCacheKey(source));
  let legacyUrl = "";
  const legacy = typeof contentValue === "string" ? legacySubscriptionCache(contentValue) : null;
  if (legacy) {
    const sameUrl = !metadata || metadata.sourceUrl === legacy.url;
    const legacyIsCurrent = sameUrl && (!metadata?.contentCachedAt ||
      legacy.cachedAt >= metadata.contentCachedAt);
    if (legacyIsCurrent) {
      await saveSubscriptionCacheMetadata(env, source.id, legacy.url, {
        contentCachedAt: legacy.cachedAt,
      });
      if (legacy.trafficFetched) {
        const storedTrafficAt = metadata?.sourceUrl === legacy.url
          ? metadata.trafficFetchedAt || 0
          : 0;
        if (legacy.cachedAt >= storedTrafficAt) {
          await saveSubscriptionCacheMetadata(env, source.id, legacy.url, {
            trafficFetchedAt: legacy.cachedAt,
            traffic: legacy.traffic,
          });
        }
      }
      await env.CONFIG.put(subscriptionCacheKey(source), legacy.content);
      contentValue = legacy.content;
      legacyUrl = legacy.url;
    } else {
      await env.CONFIG.delete(subscriptionCacheKey(source));
      contentValue = null;
    }
    metadata = await loadSubscriptionCacheMetadata(env, source.id);
  }

  const legacyTrafficValue = await env.CONFIG.get(subscriptionTrafficCacheKey(source));
  if (typeof legacyTrafficValue === "string") {
    try {
      const parsed: unknown = JSON.parse(legacyTrafficValue);
      if (parsed && typeof parsed === "object") {
        const record = parsed as Record<string, unknown>;
        const fetchedAt = Number(record.trafficFetchedAt);
        if (record.url === source.url && (!metadata || metadata.sourceUrl === source.url) &&
            Number.isSafeInteger(fetchedAt) && fetchedAt >= 0 &&
            fetchedAt > (metadata?.trafficFetchedAt || 0)) {
          await saveSubscriptionCacheMetadata(env, source.id, source.url, {
            trafficFetchedAt: fetchedAt,
            traffic: record.traffic,
          });
        }
      }
    } catch {
      // Invalid legacy metadata is discarded below.
    }
    await env.CONFIG.delete(subscriptionTrafficCacheKey(source));
  }

  metadata = await loadSubscriptionCacheMetadata(env, source.id);
  const metadataMatches = metadata?.sourceUrl === source.url;
  const legacyMatches = legacyUrl === source.url;
  return {
    content: (metadataMatches || legacyMatches) && typeof contentValue === "string"
      ? contentValue
      : null,
    metadata,
    contentCachedAt: metadataMatches
      ? metadata?.contentCachedAt ?? null
      : legacyMatches
        ? legacy?.cachedAt ?? null
        : null,
  };
}

async function cacheExternalSubscription(
  env: Env,
  source: SubscriptionSource,
  result: { content: string; traffic: SubscriptionTrafficMetadata | null },
  cachedAt: number,
) {
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  await env.CONFIG.put(subscriptionCacheKey(source), result.content);
  await saveSubscriptionCacheMetadata(env, source.id, source.url, {
    contentCachedAt: cachedAt,
    trafficFetchedAt: cachedAt,
    traffic: result.traffic,
  });
}

async function readManagedSubscriptionBody(response: Response) {
  const declaredLength = Number(response.headers.get("content-length"));
  if (Number.isFinite(declaredLength) && declaredLength > MAX_MANAGED_SUBSCRIPTION_BYTES) {
    await response.body?.cancel();
    throw new Error("managed_subscription_too_large");
  }
  if (!response.body) return "";

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let receivedBytes = 0;
  let content = "";
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    receivedBytes += value.byteLength;
    if (receivedBytes > MAX_MANAGED_SUBSCRIPTION_BYTES) {
      await reader.cancel("managed_subscription_too_large");
      throw new Error("managed_subscription_too_large");
    }
    content += decoder.decode(value, { stream: true });
  }
  return content + decoder.decode();
}

// 与 Android 私人源 AUTO 模式相同，兼容按 User-Agent 返回不同格式的机场。
const SUBSCRIPTION_USER_AGENTS = [
  "NekoBox/Android/1.4.2 (Prefer ClashMeta Format)",
  "sing-box/1.15.0", "Singbox/1.14", "clash-meta", "v2rayN/7.8.2",
  "Throne/1.0.0", "sing-box/1.14.0",
];

function subscriptionName(headers: Headers, url: string) {
  const decodeTitle = (value: string) => {
    const title = value.trim().replace(/^"|"$/g, "");
    return /^base64:/i.test(title) ? decodeBase64(title.slice(7))?.trim() || "" : title;
  };
  for (const key of ["profile-title", "subscription-name"]) {
    const value = headers.get(key)?.trim();
    if (value && decodeTitle(value)) return decodeTitle(value).slice(0, 120);
  }
  const disposition = headers.get("content-disposition") || "";
  const extended = disposition.match(/(?:^|;)\s*filename\*\s*=\s*UTF-8''([^;]+)/i)?.[1];
  const filename = extended || disposition.match(/(?:^|;)\s*filename\s*=\s*("[^"]*"|[^;]+)/i)?.[1];
  if (filename) {
    let title = filename.trim().replace(/^"|"$/g, "");
    if (extended) { try { title = decodeURIComponent(title); } catch { title = ""; } }
    title = title.split(/[\\/]/).pop()!.replace(/\.(?:yaml|yml|txt|conf)$/i, "").trim();
    if (title) return title.slice(0, 120);
  }
  return new URL(url).hostname.replace(/^www\./, "");
}

export async function fetchExternalSubscription(url: string, options: { deduplicate?: boolean; env?: Env } = {}) {
  const normalized = normalizeRemoteUrl(url);
  if (!normalized) throw new Error("invalid_subscription_url");
  const target = new URL(normalized);
  const authorization = target.username || target.password ? "Basic " + encodeBase64(`${decodeURIComponent(target.username)}:${decodeURIComponent(target.password)}`) : "";
  target.username = ""; target.password = "";
  let failure = new Error("external_subscription_unreachable");
  // 一条来源的自动尝试共享 25 秒，避免失败来源长时间占据整个导入请求。
  const deadline = Date.now() + 25000;
  for (const userAgent of SUBSCRIPTION_USER_AGENTS) {
    if (Date.now() >= deadline) break;
    try {
      const response = await observedFetch(options.env, target.href, {
        method: "GET", redirect: "follow", signal: AbortSignal.timeout(Math.max(1, deadline - Date.now())),
        headers: { accept: "text/plain, application/yaml, application/json, */*;q=0.1", "user-agent": userAgent, ...(authorization ? { authorization } : {}) },
      });
      if (!response.ok) {
        await response.body?.cancel();
        throw new Error(`external_subscription_http_${response.status}`);
      }
      const traffic = parseSubscriptionUserInfo(response.headers.get("subscription-userinfo"));
      const content = decodeExternalSubscriptionContent(await readManagedSubscriptionBody(response), options);
      return {
        content,
        name: subscriptionName(response.headers, normalized),
        nodeCount: content.split("\n").length,
        traffic,
      };
    } catch (error) {
      if (error instanceof Error && error.message === "managed_subscription_too_large") throw error;
      failure = error instanceof Error && /^(?:external_subscription_http_|subscription_must_be_plaintext_nodes)/.test(error.message)
        ? error : new Error("external_subscription_unreachable");
    }
  }
  throw failure;
}

export async function readExternalSubscription(
  env: Env,
  source: SubscriptionSource,
  cacheMinutesValue: unknown = DEFAULT_SUBSCRIPTION_CACHE_MINUTES,
  updateEnabled = true,
) {
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  if (!source || !source.url) throw new Error("external_subscription_url_required");

  const cacheMinutes = normalizeSubscriptionCacheMinutes(cacheMinutesValue);
  const now = Date.now();
  const cached = await readSubscriptionCache(env, source);
  if (!updateEnabled) {
    if (typeof cached.content === "string") {
      return decodeExternalSubscriptionContent(cached.content, { deduplicate: false });
    }
    throw new Error("subscription_update_disabled_cache_missing");
  }
  if (cacheMinutes > 0) {
    const cachedAt = Number(cached.metadata?.contentCachedAt);
    const freshUntil = cachedAt + cacheMinutes * 60 * 1000;
    if (
      typeof cached.content === "string" &&
      cached.metadata?.sourceUrl === source.url &&
      Number.isFinite(cachedAt) &&
      freshUntil > now
    ) {
      return decodeExternalSubscriptionContent(cached.content, { deduplicate: false });
    }
  }

  const fetched = await fetchExternalSubscription(source.url, { deduplicate: false, env });
  await cacheExternalSubscription(env, source, fetched, Date.now());
  return fetched.content;
}

export async function isExternalSubscriptionRefreshDue(
  env: Env,
  source: SubscriptionSource,
  cacheMinutesValue: unknown,
  updateEnabled: boolean,
) {
  if (!updateEnabled || !source?.url) return false;
  const cacheMinutes = normalizeSubscriptionCacheMinutes(cacheMinutesValue);
  if (cacheMinutes <= 0) return true;

  const cached = await readSubscriptionCache(env, source);
  const cachedAt = Number(cached.contentCachedAt);
  return typeof cached.content !== "string" || !Number.isFinite(cachedAt) ||
    cachedAt + cacheMinutes * 60 * 1000 <= Date.now();
}

export async function readExternalSubscriptionTraffic(
  env: Env,
  source: SubscriptionSource,
  cacheMinutesValue: unknown = DEFAULT_SUBSCRIPTION_CACHE_MINUTES,
  updateEnabled = true,
): Promise<SubscriptionTrafficMetadata | null> {
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  if (!source?.url) return null;

  const cacheMinutes = normalizeSubscriptionCacheMinutes(cacheMinutesValue);
  const now = Date.now();
  const cached = await readSubscriptionCache(env, source);
  const metadata = cached.metadata?.sourceUrl === source.url ? cached.metadata : null;
  const trafficFetchedAt = Number(metadata?.trafficFetchedAt);
  const trafficCacheMinutes = cacheMinutes > 0 ? cacheMinutes : 5;
  if (metadata && Number.isFinite(trafficFetchedAt) && trafficFetchedAt > 0 &&
      (!updateEnabled || trafficFetchedAt + trafficCacheMinutes * 60 * 1000 > now)) {
    return cachedSubscriptionTraffic(metadata.traffic);
  }
  if (!updateEnabled) return null;

  const fetched = await fetchExternalSubscription(source.url, { deduplicate: false, env });
  await cacheExternalSubscription(env, source, fetched, Date.now());
  return fetched.traffic;
}

export async function validateAndWarmSubscriptionSources(env: Env, groups: SubscriptionGroup[]) {
  for (const group of groups) {
    for (const source of group.subscriptions) {
      if (source.enabled === false) continue;
      // 后台直接维护的文本订阅原样保存，不要求内容匹配特定节点协议。
      if (source.url && !source.content) {
        if (!source.updateEnabled) {
          if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
          const cached = await readSubscriptionCache(env, source);
          if (typeof cached.content !== "string") {
            // 尚无可用快照时尝试预热一次；失败不阻止关闭后续更新。
            try {
              await readExternalSubscription(env, source, source.cacheMinutes, true);
            } catch {
              // 无快照时客户端会收到明确的缓存缺失错误。
            }
          }
          continue;
        }
        await readExternalSubscription(env, source, source.cacheMinutes, source.updateEnabled);
      }
    }
  }
}
