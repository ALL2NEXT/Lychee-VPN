import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { incrementSubscriptionVersions } from "./subscription-versions.ts";
import { readState, writeState } from "./state.repository.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { readExternalSubscription, readExternalSubscriptionTraffic } from "./subscription.service.ts";
import { json } from "../../infrastructure/http/responses.ts";

export async function readSubscriptionTraffic(request: Request, env: Env) {
  const state = await readState(env);
  const requestedIds = new URL(request.url).searchParams.getAll("id");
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

  return json({ ok: true, items });
}

export async function refreshSubscriptions(request: Request, env: Env) {
  const incoming = await readJsonObject(request);
  const requestedIds = new Set(Array.isArray(incoming.ids)
    ? incoming.ids.filter((id): id is string => typeof id === "string" && id.trim().length > 0)
      .map((id) => id.trim())
    : []);
  if (requestedIds.size === 0) return json({ ok: false, error: "subscription_ids_required" }, 400);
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
  return json({
    ok: failed === 0,
    attempted: results.length,
    updated,
    failed,
    skipped: requestedIds.size - sources.length,
    updatedIds: results.filter((result) => result.ok).map((result) => result.id),
  });
}
