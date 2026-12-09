import type { Env } from "../../../infrastructure/runtime/env.ts";
import { prepareSubscriptionBody } from "../domain/subscription-body.ts";
import { readSubscriptionContent } from "../repository/subscription-body.repository.ts";
import {
  claimExternalRefresh, commitExternalRefresh, deferFailedRefresh, readExternalCache,
  type CacheMetadataRow,
} from "../repository/subscription-cache.repository.ts";
import type { SubscriptionSource, SubscriptionTrafficMetadata } from "../types/subscription.types.ts";
import { fetchExternalSubscription } from "../upstream/subscription-fetch.ts";

const REFRESH_LEASE_MS = 35_000;
const REFRESH_FAILURE_RETRY_MS = 30_000;
type RefreshMode = "content" | "traffic" | "force";

export function isContentFresh(source: SubscriptionSource, cached?: CacheMetadataRow | null) {
  return source.cacheMinutes > 0 && Boolean(cached?.content_hash) &&
    (cached?.content_cached_at ?? 0) > Date.now() - source.cacheMinutes * 60_000;
}

export async function fetchExternalSnapshot(env: Env, source: SubscriptionSource) {
  const startedAt = Date.now();
  const fetched = await fetchExternalSubscription(source.url, { deduplicate: false, env });
  const body = await prepareSubscriptionBody(fetched.content);
  const fetchedAt = Date.now();
  return { startedAt, body, contentCachedAt: fetchedAt, trafficFetchedAt: fetchedAt, traffic: fetched.traffic };
}

export async function refreshExternalSubscription(
  env: Env, source: SubscriptionSource, mode: RefreshMode,
  knownCache?: CacheMetadataRow | null, wait = true,
): Promise<CacheMetadataRow | null> {
  const startedAt = Date.now();
  const expiresAt = startedAt + REFRESH_LEASE_MS;
  const cacheMinutes = mode === "traffic" ? source.cacheMinutes || 5 : source.cacheMinutes;
  const freshAfter = mode === "force" ? startedAt : startedAt - cacheMinutes * 60_000;
  const fresh = (metadata?: CacheMetadataRow | null) => mode === "traffic"
    ? (metadata?.traffic_fetched_at ?? 0) > freshAfter
    : Boolean(metadata?.content_hash) && (metadata?.content_cached_at ?? 0) > freshAfter;
  const previous = knownCache === undefined ? await readExternalCache(env, source) : knownCache;
  if (mode !== "force" && (!source.updateEnabled || fresh(previous))) return previous;
  const owner = crypto.randomUUID();
  if (!await claimExternalRefresh(env, source, owner, startedAt, expiresAt, freshAfter, mode)) {
    if (!wait) return previous;
    let delay = 100;
    while (Date.now() < expiresAt) {
      const latest = await readExternalCache(env, source);
      if (fresh(latest)) return latest;
      if (!latest?.expires_at || latest.expires_at <= Date.now()) break;
      await new Promise<void>((resolve) => setTimeout(resolve, delay));
      delay = Math.min(delay * 2, 2000);
    }
    throw new Error("subscription_refresh_unavailable");
  }

  try {
    const current = await readExternalCache(env, source);
    const snapshot = await fetchExternalSnapshot(env, source);
    await commitExternalRefresh(env, source, owner, snapshot, current?.content_hash ?? null);
    return {
      content_hash: snapshot.body.contentHash, content_cached_at: snapshot.contentCachedAt,
      traffic_fetched_at: snapshot.trafficFetchedAt,
      traffic_json: snapshot.traffic === null ? null : JSON.stringify(snapshot.traffic),
    };
  } catch (error) {
    await deferFailedRefresh(env, source.id, owner, Date.now() + REFRESH_FAILURE_RETRY_MS).catch(() => undefined);
    throw error;
  }
}

export async function readExternalSubscription(env: Env, source: SubscriptionSource) {
  const cached = await readExternalCache(env, source);
  if (!source.updateEnabled && !cached?.content_hash) throw new Error("subscription_update_disabled_cache_missing");
  if (source.updateEnabled && !isContentFresh(source, cached)) {
    try {
      await refreshExternalSubscription(env, source, "content", cached);
    } catch (error) {
      if (!cached?.content_hash) throw error;
    }
  }
  return readSubscriptionContent(env, source);
}

function cachedSubscriptionTraffic(json?: string | null): SubscriptionTrafficMetadata | null {
  if (!json) return null;
  try {
    const raw: unknown = JSON.parse(json);
    if (!raw || typeof raw !== "object") return null;
    const metadata = raw as Record<string, unknown>;
    const normalize = (value: unknown) => typeof value === "number" && Number.isSafeInteger(value) && value >= 0
      ? value : null;
    const traffic = {
      uploadBytes: normalize(metadata.uploadBytes), downloadBytes: normalize(metadata.downloadBytes),
      totalBytes: normalize(metadata.totalBytes), expireAtMillis: normalize(metadata.expireAtMillis),
      remainingBytes: normalize(metadata.remainingBytes), resetAtMillis: normalize(metadata.resetAtMillis),
    };
    return Object.values(traffic).some((value) => value !== null) ? traffic : null;
  } catch {
    return null;
  }
}

export async function readExternalSubscriptionTraffic(
  env: Env, source: SubscriptionSource, cachedMetadata?: CacheMetadataRow | null,
): Promise<SubscriptionTrafficMetadata | null> {
  const cached = await refreshExternalSubscription(env, source, "traffic", cachedMetadata);
  return cachedSubscriptionTraffic(cached?.traffic_json);
}
