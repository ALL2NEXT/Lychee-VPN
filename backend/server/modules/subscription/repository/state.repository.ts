import type { Env } from "../../../infrastructure/runtime/env.ts";
import { DEFAULT_STATE, LEGACY_STATE_KEY, STATE_KEY } from "./state.defaults.ts";
import { loadSubscriptionGroups, saveSubscriptionGroups } from "./subscription.repository.ts";
import { normalizeState } from "../domain/state-normalization.ts";
import type { AppState } from "../types/state.types.ts";

export interface ReadStateOptions {
  includeSubscriptionContent?: boolean;
}

export async function readState(env: Env, options: ReadStateOptions = {}): Promise<AppState> {
  if (!env.CONFIG) {
    throw new Error("Missing KV binding CONFIG");
  }
  const [primaryState, legacyState] = await Promise.all([
    env.CONFIG.get<Record<string, unknown>>(STATE_KEY, "json"),
    env.CONFIG.get<Record<string, unknown>>(LEGACY_STATE_KEY, "json"),
  ]);
  const primaryUpdatedAt = Date.parse(String(primaryState?.updatedAt || "")) || 0;
  const legacyUpdatedAt = Date.parse(String(legacyState?.updatedAt || "")) || 0;
  const stored = legacyUpdatedAt > primaryUpdatedAt ? legacyState : primaryState || legacyState;
  const normalized = normalizeState(stored || DEFAULT_STATE);
  if (!env.SUBSCRIPTIONS_DB) {
    if (stored && !primaryState) {
      await env.CONFIG.put(STATE_KEY, JSON.stringify(normalized));
    }
    return normalized;
  }

  let groups = await loadSubscriptionGroups(env, options.includeSubscriptionContent === true);
  if (!groups) {
    await saveSubscriptionGroups(env, normalized.subscriptionGroups, { importLegacyOnly: true });
    groups = await loadSubscriptionGroups(env, options.includeSubscriptionContent === true);
    const [latestPrimaryState, latestLegacyState] = await Promise.all([
      env.CONFIG.get<Record<string, unknown>>(STATE_KEY, "json"),
      env.CONFIG.get<Record<string, unknown>>(LEGACY_STATE_KEY, "json"),
    ]);
    const latestPrimaryUpdatedAt = Date.parse(String(latestPrimaryState?.updatedAt || "")) || 0;
    const latestLegacyUpdatedAt = Date.parse(String(latestLegacyState?.updatedAt || "")) || 0;
    const latestStored = latestLegacyUpdatedAt > latestPrimaryUpdatedAt
      ? latestLegacyState
      : latestPrimaryState || latestLegacyState;
    const latestState = normalizeState(latestStored || stored || DEFAULT_STATE);
    const compactState = JSON.stringify({ ...latestState, subscriptionGroups: [] });
    // 把已有订阅正文从 KV 主状态剥离；如果并发管理请求已保存更新，保留较新的应用设置。
    await Promise.all([
      env.CONFIG.put(STATE_KEY, compactState),
      env.CONFIG.put(LEGACY_STATE_KEY, compactState),
    ]);
  }
  return normalizeState({ ...(stored || {}), subscriptionGroups: groups || [] });
}

export async function writeState(env: Env, state: AppState) {
  if (!env.CONFIG) {
    throw new Error("Missing KV binding CONFIG");
  }
  const normalized = normalizeState(state);
  if (env.SUBSCRIPTIONS_DB) {
    await saveSubscriptionGroups(env, normalized.subscriptionGroups);
  }
  const storedState = env.SUBSCRIPTIONS_DB
    ? { ...normalized, subscriptionGroups: [] }
    : normalized;
  const serialized = JSON.stringify(storedState);
  await Promise.all([
    env.CONFIG.put(STATE_KEY, serialized),
    env.CONFIG.put(LEGACY_STATE_KEY, serialized),
  ]);
}
