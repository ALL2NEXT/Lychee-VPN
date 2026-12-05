import type { Env } from "../../../infrastructure/runtime/env.ts";
import { SUBSCRIPTION_CACHE_KEY_PREFIX } from "../domain/subscription.constants.ts";
import type { SubscriptionSource, SubscriptionTrafficMetadata } from "../types/subscription.types.ts";
import { loadSubscriptionCacheMetadata, saveSubscriptionCacheMetadata } from "./subscription-cache.repository.ts";

export function subscriptionCacheKey(source: SubscriptionSource) {
  return `${SUBSCRIPTION_CACHE_KEY_PREFIX}${source.id}`;
}

export async function readSubscriptionCache(env: Env, source: SubscriptionSource) {
  const config = env.CONFIG;
  if (!config) throw new Error("Missing KV binding CONFIG");
  const metadata = await loadSubscriptionCacheMetadata(env, source.id);
  const metadataMatches = metadata?.sourceUrl === source.url;
  const content = metadataMatches ? await config.get(subscriptionCacheKey(source)) : null;
  return {
    content,
    metadata,
    contentCachedAt: metadataMatches ? metadata.contentCachedAt : null,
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
