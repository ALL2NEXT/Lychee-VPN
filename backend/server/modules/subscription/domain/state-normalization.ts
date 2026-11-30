import type { SubscriptionAccountStatus, UserIdentityType } from "../../account/index.ts";
import { normalizeAccountType } from "../../account/policy.ts";
import { normalizeSettings } from "../../configuration/policy.ts";
import { isAppVersionAtLeast, normalizeMinimumAppVersion } from "../../../shared/app-version.ts";
import { cleanText, parseFlag, plainObject } from "../../../shared/values.ts";
import { normalizeManagedContent } from "../format/content.ts";
import { normalizeSubscriptionCacheMinutes } from "../domain/subscription.domain.ts";
import type { SubscriptionGroup, SubscriptionMembershipStatus, SubscriptionSource } from "../types/subscription.types.ts";
import type { AppState } from "../types/state.types.ts";

type StateObject = Record<string, unknown>;

const SUBSCRIPTION_STATUSES: SubscriptionAccountStatus[] = ["normal", "banned"];
const SUBSCRIPTION_IDENTITY_TYPES: UserIdentityType[] = ["human", "bot"];
const SUBSCRIPTION_MEMBERSHIP_TYPES: SubscriptionMembershipStatus[] = ["member", "non_member"];

function normalizeSelection<T extends string>(value: unknown, allowed: readonly T[], fallback: T[]): T[] {
  const input = Array.isArray(value) ? value : fallback;
  return Array.from(new Set(input.filter((item): item is T =>
    typeof item === "string" && allowed.includes(item as T))));
}

function normalizeSubscriptionSource(
  item: StateObject,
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
  input: StateObject,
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
