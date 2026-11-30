import type { Env } from "../../../infrastructure/runtime/env.ts";
import { incrementSubscriptionVersions } from "../domain/subscription-versions.ts";
import { readState, writeState } from "../repository/state.repository.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { readExternalSubscription, readExternalSubscriptionTraffic } from "./subscription.service.ts";

export async function readSubscriptionTraffic(env: Env, requestedIds: string[]) {
  const state = await readState(env);
  const requestedIdSet = new Set(requestedIds);
  const sources = state.subscriptionGroups.flatMap((group) => group.subscriptions)
    .filter((source) => requestedIds.length === 0 || requestedIdSet.has(source.id));
  const items = sources.map((source) => ({
    id: source.id,
    traffic: null as Awaited<ReturnType<typeof readExternalSubscriptionTraffic>>,
    unavailable: false,
  }));
  const activeSources = sources
    .map((source, index) => ({ source, item: items[index] }))
    .filter(({ source }) => source.url && source.enabled !== false);

  for (let index = 0; index < activeSources.length; index += 4) {
    await Promise.all(activeSources.slice(index, index + 4).map(async ({ source, item }) => {
      try {
        item.traffic = await readExternalSubscriptionTraffic(
          env,
          source,
          source.cacheMinutes,
          source.updateEnabled,
        );
      } catch {
        item.unavailable = true;
      }
    }));
  }

  return { ok: true, items };
}

export async function refreshSubscriptions(env: Env, requestedIds: Set<string>) {
  const state = await readState(env, { includeSubscriptionContent: true });
  const sources = state.subscriptionGroups.flatMap((group) =>
    group.subscriptions.filter((source) =>
      requestedIds.has(source.id) && source.url && !source.content && source.enabled !== false
    )
  );
  const results: Array<{ id: string; ok: boolean }> = [];
  for (let index = 0; index < sources.length; index += 4) {
    const batch = await Promise.all(sources.slice(index, index + 4).map(async (source) => {
      try {
        // Explicit admin refresh bypasses the configured cache and update schedule.
        await readExternalSubscription(env, source, 0, true);
        return { id: source.id, ok: true };
      } catch {
        return { id: source.id, ok: false };
      }
    }));
    results.push(...batch);
  }
  const updated = results.filter((result) => result.ok).length;
  const failed = results.length - updated;
  if (updated > 0) {
    const updatedIds = new Set(results.filter((result) => result.ok).map((result) => result.id));
    const updatedSubscriptionIds = [...updatedIds];
    await writeState(env, {
      ...state,
      subscriptionVersions: incrementSubscriptionVersions(
        state.subscriptionVersions,
        updatedSubscriptionIds,
      ),
      updatedAt: beijingTimestamp(),
    });
  }
  return {
    ok: failed === 0,
    attempted: results.length,
    updated,
    failed,
    skipped: requestedIds.size - sources.length,
    updatedIds: results.filter((result) => result.ok).map((result) => result.id),
  };
}
