import type { Env } from "../../../infrastructure/runtime/env.ts";
import { DEFAULT_STATE, LEGACY_STATE_KEYS, STATE_KEY } from "./state.defaults.ts";
import { loadSubscriptionGroups, saveSubscriptionGroups } from "./subscription.repository.ts";
import { normalizeState } from "../domain/state-normalization.ts";
import type { AppState } from "../types/state.types.ts";

export interface ReadStateOptions {
  includeSubscriptionContent?: boolean;
}

interface StoredState {
  key: string;
  value: Record<string, unknown>;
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

async function readStoredStates(env: Env): Promise<StoredState[]> {
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  const keys = [STATE_KEY, ...LEGACY_STATE_KEYS];
  const values = await Promise.all(keys.map((key) => env.CONFIG!.get<Record<string, unknown>>(key, "json")));
  return keys.flatMap((key, index) => {
    const value = values[index];
    return value && typeof value === "object" ? [{ key, value }] : [];
  });
}

function updatedAt(state: { updatedAt?: unknown } | null | undefined): number {
  return Date.parse(String(state?.updatedAt || "")) || 0;
}

function newestState(states: StoredState[]): StoredState | null {
  // 读取顺序让时间相同的新键优先，避免旧副本覆盖 Lychee 当前数据。
  return states.reduce<StoredState | null>((newest, candidate) => {
    if (!newest || updatedAt(candidate.value) > updatedAt(newest.value)) return candidate;
    return newest;
  }, null);
}

async function promoteNewestLegacyState(env: Env, current: StoredState | null) {
  if (!env.CONFIG || !current || current.key === STATE_KEY) return current;
  return withStateWriteLock(async () => {
    // 重新读取一次，避免迁移较旧快照覆盖刚写入的新键。
    const latest = newestState(await readStoredStates(env)) || current;
    if (latest.key !== STATE_KEY) {
      const normalized = normalizeState(latest.value);
      await env.CONFIG!.put(STATE_KEY, JSON.stringify(normalized));
      return { key: STATE_KEY, value: normalized as unknown as Record<string, unknown> };
    }
    return latest;
  });
}

export async function readState(env: Env, options: ReadStateOptions = {}): Promise<AppState> {
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  let selected = newestState(await readStoredStates(env));
  if (selected?.key !== STATE_KEY) selected = await promoteNewestLegacyState(env, selected);
  const stored = selected?.value;
  const normalized = normalizeState(stored || DEFAULT_STATE);
  if (!env.SUBSCRIPTIONS_DB) return normalized;

  let groups = await loadSubscriptionGroups(env, options.includeSubscriptionContent === true);
  if (!groups) {
    await saveSubscriptionGroups(env, normalized.subscriptionGroups, { importLegacyOnly: true });
    groups = await loadSubscriptionGroups(env, options.includeSubscriptionContent === true);

    const latest = newestState(await readStoredStates(env));
    const latestState = normalizeState(latest?.value || stored || DEFAULT_STATE);
    const compactState = JSON.stringify({ ...latestState, subscriptionGroups: [] });
    // 订阅正文迁入 D1 后只压缩新键；旧 KV 快照保留作回滚恢复来源。
    await env.CONFIG.put(STATE_KEY, compactState);
  }
  return normalizeState({ ...(stored || {}), subscriptionGroups: groups || [] });
}

export async function writeState(env: Env, state: AppState) {
  if (!env.CONFIG) throw new Error("Missing KV binding CONFIG");
  await withStateWriteLock(async () => {
    const normalized = normalizeState(state);
    const existing = newestState(await readStoredStates(env));
    const existingTimestamp = updatedAt(existing?.value);
    const incomingTimestamp = updatedAt(normalized);
    const timestampGap = existingTimestamp - incomingTimestamp;
    if (existing && timestampGap > 999) {
      // 慢请求不能覆盖另一请求或旧 Worker 刚保存的更新。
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
    await env.CONFIG!.put(STATE_KEY, JSON.stringify(storedState));
  });
}
