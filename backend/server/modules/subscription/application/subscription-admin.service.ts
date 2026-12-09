import type { Env } from "../../../infrastructure/runtime/env.ts";
import { prepareSubscriptionBody, type SubscriptionBody } from "../domain/subscription-body.ts";
import { readSubscriptionCatalog, saveSubscriptionCatalog, type WarmedSubscription } from "../repository/subscription.repository.ts";
import type { SubscriptionGroup } from "../types/subscription.types.ts";
import { fetchExternalSnapshot, isContentFresh, readExternalSubscriptionTraffic, refreshExternalSubscription } from "./subscription.service.ts";

export async function readAdminSubscriptionCatalog(env: Env) {
  const { groups, versions, updatedAt } = await readSubscriptionCatalog(env, { includeContent: true });
  return { subscriptionGroups: groups, subscriptionVersions: Object.fromEntries(versions), updatedAt };
}

export async function saveAdminSubscriptions(env: Env, groups: SubscriptionGroup[]) {
  const current = await readSubscriptionCatalog(env, { includeCache: true });
  const previousSources = new Map(current.groups.flatMap((group) =>
    group.subscriptions.map((source) => [source.id, source] as const)));
  const sources = groups.flatMap((group) => group.subscriptions);
  const localBodies = new Map<string, SubscriptionBody>();
  const warmed = new Map<string, WarmedSubscription>();
  for (const source of sources) {
    if (source.sourceType === "content") {
      localBodies.set(source.id, await prepareSubscriptionBody(source.content));
      continue;
    }
    if (!source.url || !source.enabled) continue;
    const previous = previousSources.get(source.id);
    if (previous?.url === source.url && previous.enabled && previous.updateEnabled === source.updateEnabled &&
        previous.cacheMinutes === source.cacheMinutes) continue;
    const cached = previous?.url === source.url ? current.cache.get(source.id) : null;
    if (source.updateEnabled ? isContentFresh(source, cached) : cached?.content_hash) continue;
    try {
      warmed.set(source.id, await fetchExternalSnapshot(env, source));
    } catch (error) {
      if (source.updateEnabled) throw error;
    }
  }
  await saveSubscriptionCatalog(env, current, { groups, localBodies, warmed });
}

export async function readSubscriptionTraffic(env: Env, requestedIds: string[]) {
  const { groups, cache } = await readSubscriptionCatalog(env, { includeCache: true });
  const requestedIdSet = new Set(requestedIds);
  const sources = groups.flatMap((group) => group.subscriptions)
    .filter((source) => requestedIds.length === 0 || requestedIdSet.has(source.id));
  const items = sources.map((source) => ({
    id: source.id,
    traffic: null as Awaited<ReturnType<typeof readExternalSubscriptionTraffic>>,
    unavailable: false,
  }));
  const activeSources = sources
    .map((source, index) => ({ source, item: items[index] }))
    .filter(({ source }) => source.url && source.enabled);

  for (let index = 0; index < activeSources.length; index += 4) {
    await Promise.all(activeSources.slice(index, index + 4).map(async ({ source, item }) => {
      try {
        item.traffic = await readExternalSubscriptionTraffic(env, source, cache.get(source.id) ?? null);
      } catch {
        item.unavailable = true;
      }
    }));
  }
  return { ok: true, items };
}

export async function refreshSubscriptions(env: Env, requestedIds: Set<string>) {
  const { groups } = await readSubscriptionCatalog(env);
  const sources = groups.flatMap((group) => group.subscriptions).filter((source) =>
    requestedIds.has(source.id) && source.url && source.sourceType === "url" && source.enabled);
  const results: Array<{ id: string; ok: boolean }> = [];
  for (let index = 0; index < sources.length; index += 4) {
    results.push(...await Promise.all(sources.slice(index, index + 4).map(async (source) => {
      try {
        await refreshExternalSubscription(env, source, "force");
        return { id: source.id, ok: true };
      } catch {
        return { id: source.id, ok: false };
      }
    })));
  }
  const updatedIds = results.filter((result) => result.ok).map((result) => result.id);
  const failed = results.length - updatedIds.length;
  return {
    ok: failed === 0, attempted: results.length, updated: updatedIds.length, failed,
    skipped: requestedIds.size - sources.length, updatedIds,
  };
}
