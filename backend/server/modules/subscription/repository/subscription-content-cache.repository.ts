import type { Env } from "../../../infrastructure/runtime/env.ts";
import {
  LEGACY_SUBSCRIPTION_CACHE_KEY_PREFIX,
  SUBSCRIPTION_CACHE_KEY_PREFIX,
} from "../domain/subscription.constants.ts";
import type { SubscriptionSource, SubscriptionTrafficMetadata } from "../types/subscription.types.ts";
import { loadSubscriptionCacheMetadata, saveSubscriptionCacheMetadata } from "./subscription-cache.repository.ts";

export function subscriptionCacheKey(source: SubscriptionSource) {
  return `${SUBSCRIPTION_CACHE_KEY_PREFIX}${source.id}`;
}

function legacySubscriptionCacheKey(source: SubscriptionSource) {
  return `${LEGACY_SUBSCRIPTION_CACHE_KEY_PREFIX}${source.id}`;
}

function legacySubscriptionTrafficCacheKey(source: SubscriptionSource) {
  return `${legacySubscriptionCacheKey(source)}:traffic`;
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

export async function readSubscriptionCache(env: Env, source: SubscriptionSource) {
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  let metadata = await loadSubscriptionCacheMetadata(env, source.id);
  let contentValue = await env.CONFIG.get(subscriptionCacheKey(source));
  const legacyValue = await env.CONFIG.get(legacySubscriptionCacheKey(source));
  const legacy = typeof legacyValue === "string" ? legacySubscriptionCache(legacyValue) : null;
  let migratedLegacyUrl = "";
  let migratedLegacyCachedAt: number | null = null;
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
      // 先迁移内容和元数据；旧缓存保留，失败时可在下次请求重试。
      if (!contentValue || (metadata?.contentCachedAt != null && legacy.cachedAt > metadata.contentCachedAt)) {
        await env.CONFIG.put(subscriptionCacheKey(source), legacy.content);
        contentValue = legacy.content;
      }
      migratedLegacyUrl = legacy.url;
      migratedLegacyCachedAt = legacy.cachedAt;
    }
    metadata = await loadSubscriptionCacheMetadata(env, source.id);
  } else if (typeof legacyValue === "string" && !contentValue && metadata?.sourceUrl === source.url) {
    // 早期缓存键直接保存订阅正文，不含 URL 时间戳包装。
    await env.CONFIG.put(subscriptionCacheKey(source), legacyValue);
    contentValue = legacyValue;
  }

  const legacyTrafficValue = await env.CONFIG.get(legacySubscriptionTrafficCacheKey(source));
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
  }

  metadata = await loadSubscriptionCacheMetadata(env, source.id);
  const metadataMatches = metadata?.sourceUrl === source.url;
  const legacyMatches = migratedLegacyUrl === source.url;
  return {
    content: (metadataMatches || legacyMatches) && typeof contentValue === "string"
      ? contentValue
      : null,
    metadata,
    contentCachedAt: metadataMatches
      ? metadata?.contentCachedAt ?? null
      : legacyMatches
        ? migratedLegacyCachedAt
        : null,
  };
}

export async function cacheExternalSubscription(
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
