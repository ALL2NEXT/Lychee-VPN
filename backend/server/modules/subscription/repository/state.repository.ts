import type { Env } from "../../../infrastructure/runtime/env.ts";
import { DEFAULT_STATE, STATE_KEY } from "./state.defaults.ts";
import { hasImportedLegacySubscriptions, loadSubscriptionGroups, saveSubscriptionGroups } from "./subscription.repository.ts";
import { normalizeState } from "../domain/state-normalization.ts";
import type { AppState } from "../types/state.types.ts";

export interface ReadStateOptions {
  includeSubscriptionContent?: boolean;
}

let stateWriteQueue: Promise<void> = Promise.resolve();

async function withStateWriteLock<T>(operation: () => Promise<T>): Promise<T> {
  const previous = stateWriteQueue;
  let release = () => {};
  stateWriteQueue = new Promise<void>((resolve) => { release = resolve; });
  await previous;
  try {
    return await operation();
  } finally {
    release();
  }
}

function updatedAt(state: { updatedAt?: unknown } | null | undefined): number {
  return Date.parse(String(state?.updatedAt || "")) || 0;
}

export async function readState(env: Env, options: ReadStateOptions = {}): Promise<AppState> {
  const config = env.CONFIG;
  if (!config) throw new Error("Missing KV binding CONFIG");
  let normalized = normalizeState(await config.get(STATE_KEY, "json") ?? DEFAULT_STATE);
  if (!env.SUBSCRIPTIONS_DB) return normalized;

  const includeContent = options.includeSubscriptionContent === true;
  let groups = await loadSubscriptionGroups(env, includeContent);
  if (!groups) {
    await withStateWriteLock(async () => {
      normalized = normalizeState(await config.get(STATE_KEY, "json") ?? DEFAULT_STATE);
      if (await hasImportedLegacySubscriptions(env)) return;
      await saveSubscriptionGroups(env, normalized.subscriptionGroups, { importLegacyOnly: true });
      await config.put(STATE_KEY, JSON.stringify({ ...normalized, subscriptionGroups: [] }));
    });
    groups = await loadSubscriptionGroups(env, includeContent);
  }
  return normalizeState({ ...normalized, subscriptionGroups: groups || [] });
}

export async function writeState(env: Env, state: AppState) {
  const config = env.CONFIG;
  if (!config) throw new Error("Missing KV binding CONFIG");
  await withStateWriteLock(async () => {
    const normalized = normalizeState(state);
    const existing = await config.get<{ updatedAt?: unknown }>(STATE_KEY, "json");
    const existingTimestamp = updatedAt(existing);
    const incomingTimestamp = updatedAt(normalized);
    const timestampGap = existingTimestamp - incomingTimestamp;
    if (existing && timestampGap > 999) {
      // 慢请求不能覆盖另一请求刚保存的更新。
      return;
    }
    if (existing && existingTimestamp > 0 && timestampGap >= 0) {
      // 服务端时间戳按秒生成；同一秒内的串行更新按写入顺序递增毫秒。
      normalized.updatedAt = new Date(existingTimestamp + 1).toISOString();
    }

    if (env.SUBSCRIPTIONS_DB) await saveSubscriptionGroups(env, normalized.subscriptionGroups);
    const storedState = env.SUBSCRIPTIONS_DB
      ? { ...normalized, subscriptionGroups: [] }
      : normalized;
    await config.put(STATE_KEY, JSON.stringify(storedState));
  });
}
