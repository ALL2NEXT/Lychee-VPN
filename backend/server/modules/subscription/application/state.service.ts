import type { Env } from "../../../infrastructure/runtime/env.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { normalizeState } from "../domain/state-normalization.ts";
import { readState, writeState } from "../repository/state.repository.ts";
import { reconcileSubscriptionVersions } from "../domain/subscription-versions.ts";
import { validateAndWarmSubscriptionSources } from "./subscription.service.ts";

export async function readAppSettings(env: Env) {
  return (await readState(env)).settings;
}

export function readAdminState(env: Env) {
  return readState(env, { includeSubscriptionContent: true });
}

export async function saveAdminState(env: Env, incoming: unknown) {
  const next = normalizeState(incoming);
  const current = await readState(env, { includeSubscriptionContent: true });
  // 仅为配置发生变化的客户端订阅递增版本。
  next.subscriptionVersions = reconcileSubscriptionVersions(
    current.subscriptionGroups,
    next.subscriptionGroups,
    current.subscriptionVersions,
  );
  const currentSources = new Map(current.subscriptionGroups.flatMap((group) =>
    group.subscriptions.map((source) => [source.id, {
      url: source.url,
      enabled: source.enabled,
      updateEnabled: source.updateEnabled,
      cacheMinutes: source.cacheMinutes,
    }] as const)));
  const sourcesToWarm = next.subscriptionGroups.map((group) => ({
    ...group,
    subscriptions: group.subscriptions.filter((source) => {
      if (!source.url || source.enabled === false) return false;
      const previous = currentSources.get(source.id);
      return !previous || previous.url !== source.url || !previous.enabled ||
        previous.updateEnabled !== source.updateEnabled ||
        previous.cacheMinutes !== source.cacheMinutes;
    }),
  })).filter((group) => group.subscriptions.length > 0);
  if (sourcesToWarm.length) {
    await validateAndWarmSubscriptionSources(env, sourcesToWarm);
  }
  next.updatedAt = beijingTimestamp();
  await writeState(env, next);
  return next;
}
