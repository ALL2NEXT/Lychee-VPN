import type { Env } from "../../../infrastructure/runtime/env.ts";
import type { SubscriptionGroup, SubscriptionSource, SubscriptionTrafficMetadata } from "../types/subscription.types.ts";
import {
  DEFAULT_SUBSCRIPTION_CACHE_MINUTES,
} from "../domain/subscription.constants.ts";
import { cacheExternalSubscription, readSubscriptionCache } from "../repository/subscription-content-cache.repository.ts";
import { fetchExternalSubscription } from "../upstream/subscription-fetch.ts";
import { decodeExternalSubscriptionContent } from "../format/content.ts";
import { normalizeSubscriptionCacheMinutes } from "../domain/subscription.domain.ts";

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
