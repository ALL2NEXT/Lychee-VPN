import type { Env } from "../../infrastructure/runtime/env.ts";
import type { AppState } from "./state.types.ts";
import type { JsonObject } from "../../infrastructure/http/request.ts";
import type { SubscriptionAccountStatus, UserIdentityType } from "../account/account.types.ts";
import type { SubscriptionGroup, SubscriptionMembershipStatus, SubscriptionSource } from "./subscription.types.ts";
import { DEFAULT_STATE, LEGACY_STATE_KEY, STATE_KEY } from "./state.defaults.ts";
import { normalizeAccountType } from "../account/account.domain.ts";
import { cleanText, parseFlag, plainObject } from "../../shared/values.ts";
import { loadSubscriptionGroups, saveSubscriptionGroups } from "./subscription.repository.ts";
import { isAppVersionAtLeast, normalizeMinimumAppVersion } from "../../shared/app-version.ts";
import { normalizeSubscriptionCacheMinutes } from "./subscription.domain.ts";
import { normalizeManagedContent } from "./format/content.ts";
import { normalizeSettings } from "../configuration/settings.domain.ts";

const SUBSCRIPTION_STATUSES: SubscriptionAccountStatus[] = ["normal", "banned"];
const SUBSCRIPTION_IDENTITY_TYPES: UserIdentityType[] = ["human", "bot"];
const SUBSCRIPTION_MEMBERSHIP_TYPES: SubscriptionMembershipStatus[] = ["member", "non_member"];

function normalizeSelection<T extends string>(value: unknown, allowed: readonly T[], fallback: T[]): T[] {
  const input = Array.isArray(value) ? value : fallback;
  return Array.from(new Set(input.filter((item): item is T =>
    typeof item === "string" && allowed.includes(item as T))));
}

function normalizeSubscriptionSource(
  item: JsonObject,
  id: number,
  legacyDefaults: { updateEnabled?: boolean; cacheMinutes?: unknown } = {},
): SubscriptionSource | null {
  const content = normalizeManagedContent(
    item.content ?? item.managedContent ?? item.nodesText,
  );
  const sourceType = item.sourceType === "content" || content ? "content" : "url";
  const rawUrl = typeof item.url === "string" ? item.url.trim() : "";
  const externalUrl = /^https?:\/\//i.test(rawUrl) ? rawUrl : "";
  const name = cleanText(item.name || item.title);
  // 保留有名称的空远程订阅，允许后台先建条目再补地址。
  if (sourceType !== "content" && !externalUrl && (rawUrl || !name)) return null;
  return {
    id: String(id),
    name: name || `线路${id}`,
    url: sourceType === "content" ? "" : externalUrl,
    sourceType,
    ...(typeof item.contentKey === "string" && item.contentKey ? { contentKey: item.contentKey } : {}),
    enabled: parseFlag(item.enabled, true),
    updateEnabled: sourceType === "url" && parseFlag(item.updateEnabled, legacyDefaults.updateEnabled ?? false),
    cacheMinutes: normalizeSubscriptionCacheMinutes(item.cacheMinutes ?? legacyDefaults.cacheMinutes),
    // 自动重命名只对外部订阅生效。
    autoRename: sourceType === "url" && parseFlag(item.autoRename ?? item.autoRenameNodes, false),
    deduplicate: sourceType === "url" && parseFlag(item.deduplicate, true),
    content,
    remark: cleanText(item.remark || item.note).slice(0, 500),
  };
}

function normalizeIdentitySelection(value: unknown): UserIdentityType[] {
  if (!Array.isArray(value)) return ["human", "bot"];
  return normalizeSelection(
    value.map((item) => item === "unknown" ? "human" : item),
    SUBSCRIPTION_IDENTITY_TYPES,
    ["human", "bot"],
  );
}

function normalizeSubscriptionGroup(
  input: JsonObject,
  index: number,
  nextSourceId: (requestedId?: unknown) => number,
): SubscriptionGroup {
  const rawSources = input.subscriptions ?? input.sources;
  const sourceInputs = (Array.isArray(rawSources) ? rawSources : []).filter(plainObject);
  const legacyDefaults = {
    updateEnabled: parseFlag(input.updateEnabled, false),
    cacheMinutes: input.cacheMinutes,
  };
  const sources = sourceInputs
    .map((item) => normalizeSubscriptionSource(item, nextSourceId(item.id), legacyDefaults))
    .filter((item): item is SubscriptionSource => item !== null);
  const minAppVersion = normalizeMinimumAppVersion(input.minAppVersion ?? input.minimumAppVersion);
  const maxAppVersion = normalizeMinimumAppVersion(input.maxAppVersion ?? input.maximumAppVersion);
  if (minAppVersion && maxAppVersion && !isAppVersionAtLeast(maxAppVersion, minAppVersion)) {
    throw new Error("invalid_app_version_range");
  }
  return {
    id: cleanText(input.id).slice(0, 80) || String(index + 1),
    name: cleanText(input.name || input.title).slice(0, 80) || `分组${index + 1}`,
    // A legacy group that excluded registered users must not become accessible.
    enabled: parseFlag(input.enabled, true) &&
      (!Array.isArray(input.allowedAccountTypes) || input.allowedAccountTypes.includes("formal")),
    allowedStatuses: normalizeSelection(input.allowedStatuses, SUBSCRIPTION_STATUSES, ["normal"]),
    allowedIdentityTypes: normalizeIdentitySelection(input.allowedIdentityTypes),
    allowedMembershipTypes: normalizeSelection(
      input.allowedMembershipTypes,
      SUBSCRIPTION_MEMBERSHIP_TYPES,
      ["member", "non_member"],
    ),
    minAppVersion,
    maxAppVersion,
    subscriptions: sources,
  };
}

export interface ReadStateOptions {
  includeSubscriptionContent?: boolean;
}

export async function readState(env: Env, options: ReadStateOptions = {}): Promise<AppState> {
  if (!env.CONFIG) {
    throw new Error("Missing KV binding CONFIG");
  }
  const [primaryState, legacyState] = await Promise.all([
    env.CONFIG.get<JsonObject>(STATE_KEY, "json"),
    env.CONFIG.get<JsonObject>(LEGACY_STATE_KEY, "json"),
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
      env.CONFIG.get<JsonObject>(STATE_KEY, "json"),
      env.CONFIG.get<JsonObject>(LEGACY_STATE_KEY, "json"),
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

export function normalizeState(input: unknown): AppState {
  const value = plainObject(input) ? input : {};
  const subscriptionVersions = plainObject(value.subscriptionVersions)
    ? Object.fromEntries(Object.entries(value.subscriptionVersions).filter(([, rawVersion]) => {
      const version = Number(rawVersion);
      return Number.isSafeInteger(version) && version >= 0;
    }).map(([subscriptionId, rawVersion]) => [subscriptionId, Number(rawVersion)]))
    : {};
  const storedGroups = Array.isArray(value.subscriptionGroups)
    ? value.subscriptionGroups
    : [];
  const sourceInputs = storedGroups.length
    ? storedGroups.filter(plainObject).flatMap((group) => {
      const sources = group.subscriptions ?? group.sources;
      return (Array.isArray(sources) ? sources : []).filter(plainObject);
    })
    : (Array.isArray(value.subscriptions)
      ? value.subscriptions
      : Array.isArray(value.sources)
        ? value.sources
        : []).filter(plainObject);
  const reservedSourceIds = new Set<number>();
  let sourceId = 0;
  for (const item of sourceInputs) {
    const requested = Number(item.id);
    if (/^\d+$/.test(String(item.id ?? "")) && Number.isSafeInteger(requested) && requested > 0) {
      reservedSourceIds.add(requested);
      sourceId = Math.max(sourceId, requested);
    }
  }
  const claimedSourceIds = new Set<number>();
  const nextSourceId = (requestedId?: unknown) => {
    const requested = Number(requestedId);
    if (
      /^\d+$/.test(String(requestedId ?? "")) && Number.isSafeInteger(requested) && requested > 0 &&
      reservedSourceIds.has(requested) && !claimedSourceIds.has(requested)
    ) {
      claimedSourceIds.add(requested);
      return requested;
    }
    do {
      sourceId += 1;
    } while (reservedSourceIds.has(sourceId) || claimedSourceIds.has(sourceId));
    claimedSourceIds.add(sourceId);
    return sourceId;
  };
  const subscriptionGroups: SubscriptionGroup[] = storedGroups.length
    ? storedGroups
      .filter(plainObject)
      .map((group, index) => normalizeSubscriptionGroup(group, index, nextSourceId))
    : (Array.isArray(value.subscriptions)
      ? value.subscriptions
      : Array.isArray(value.sources)
        ? value.sources
        : [])
      .filter(plainObject)
      .flatMap((item, index) => {
        const source = normalizeSubscriptionSource(item, nextSourceId(item.id));
        if (!source) return [];
        // 旧版每条线路独立配置最低等级和版本，迁移时各自成为一个可编辑分组。
        const minimumType = normalizeAccountType(
          item.minAccountType ?? item.requiredAccountType ?? item.minimumAccountType,
          "formal",
        );
        return [{
          id: String(index + 1),
          name: cleanText(item.groupName || item.name || item.title) || `分组${index + 1}`,
          enabled: true,
          allowedStatuses: minimumType === "banned" ? ["normal", "banned"] : ["normal"],
          allowedIdentityTypes: ["human", "bot"],
          allowedMembershipTypes: ["member", "non_member"],
          minAppVersion: normalizeMinimumAppVersion(item.minAppVersion ?? item.minimumAppVersion),
          maxAppVersion: "",
          subscriptions: [source],
        }];
      });
  return {
    version: 2,
    subscriptionVersions,
    subscriptionGroups,
    settings: normalizeSettings(value.settings),
    ...(value.updatedAt ? { updatedAt: String(value.updatedAt) } : {}),
  };
}
