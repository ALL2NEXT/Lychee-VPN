import type { Env } from "../../../infrastructure/runtime/env.ts";
import { isAppVersionAtLeast } from "../../../shared/app-version.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { authorizeClient } from "../../security/index.ts";
import { subscriptionGroupAccessError } from "../domain/subscription-access.ts";
import { autoRenameSubscriptionContent, deduplicateSubscriptionContent } from "../format/content.ts";
import { readState, writeState } from "../repository/state.repository.ts";
import { incrementSubscriptionVersions } from "../domain/subscription-versions.ts";
import { readSubscriptionContent } from "../repository/subscription.repository.ts";
import { isExternalSubscriptionRefreshDue, readExternalSubscription } from "./subscription.service.ts";
import type { SubscriptionSource } from "../types/subscription.types.ts";

const hasSubscriptionData = (source: SubscriptionSource) =>
  source.sourceType === "content" || Boolean(source.content || source.url);

const isLocalSubscription = (source: SubscriptionSource) =>
  source.sourceType === "content" || Boolean(source.content);

export async function readClientSubscriptionCatalog(env: Env, deviceId: string) {
  const authorization = await authorizeClient(env, deviceId);
  if (!authorization.ok) return authorization;
  const { access } = authorization;
  let state = await readState(env);
  let groups = state.subscriptionGroups.filter((group) =>
    subscriptionGroupAccessError(group, access, isAppVersionAtLeast) === null
  );

  // 缓存到期时只递增对应订阅的版本。
  const refreshDueSubscriptionIds = new Set<string>();
  await Promise.all(groups.map(async (group) => {
    const refreshDue = await Promise.all(group.subscriptions
      .filter((source) => source.enabled && source.url && !isLocalSubscription(source))
      .map(async (source) => {
        try {
          return await isExternalSubscriptionRefreshDue(
            env,
            source,
            source.cacheMinutes,
            source.updateEnabled,
          ) ? source.id : null;
        } catch {
          return null;
        }
      }));
    const dueIds = refreshDue.filter((id): id is string => Boolean(id));
    dueIds.forEach((id) => refreshDueSubscriptionIds.add(id));
  }));
  if (refreshDueSubscriptionIds.size > 0) {
    const latestState = await readState(env, { includeSubscriptionContent: true });
    state = {
      ...latestState,
      subscriptionVersions: incrementSubscriptionVersions(
        latestState.subscriptionVersions,
        refreshDueSubscriptionIds,
      ),
      updatedAt: beijingTimestamp(),
    };
    await writeState(env, state);
    groups = state.subscriptionGroups.filter((group) =>
      subscriptionGroupAccessError(group, access, isAppVersionAtLeast) === null
    );
  }

  const subscriptions = groups.flatMap((group) => {
    const sources = group.subscriptions.filter((source) =>
      source.enabled && hasSubscriptionData(source)
    );
    return sources.map((source) => ({
      enabled: true,
      id: source.id,
      name: source.name,
    }));
  });
  return {
    ok: true,
    subscriptionVersions: Object.fromEntries(subscriptions.map((subscription) => [
      subscription.id,
      state.subscriptionVersions[subscription.id] ?? 0,
    ])),
    subscriptions,
    settings: state.settings,
  } as const;
}

export async function downloadManagedSubscription(env: Env, suffix: string, deviceId: string) {
  const state = await readState(env);
  const group = state.subscriptionGroups.find((item) =>
    item.subscriptions.some((itemSource) => itemSource.id === suffix));
  const source = group?.subscriptions.find((item) => item.id === suffix);
  if (!group || !group.enabled || !source || !source.enabled || !hasSubscriptionData(source)) {
    return { error: "subscription_not_found" } as const;
  }

  if (!deviceId) return { ok: false, error: "device_id_required" } as const;
  const authorization = await authorizeClient(env, deviceId);
  if (!authorization.ok) return authorization;
  const { access } = authorization;
  const accessError = subscriptionGroupAccessError(group, access, isAppVersionAtLeast);
  if (accessError === "account_access_denied") {
    return {
      ok: false,
      error: "account_access_denied",
      requiredStatuses: group.allowedStatuses,
      requiredMembershipTypes: group.allowedMembershipTypes,
      accountStatus: access.accountStatus,
      vipActive: access.vipActive,
    } as const;
  }
  if (accessError === "app_version_too_low") {
    return {
      ok: false,
      error: "app_version_too_low",
      minimumVersion: group.minAppVersion,
      maximumVersion: group.maxAppVersion || null,
      currentVersion: access.appVersion || null,
    } as const;
  }
  if (accessError === "app_version_too_high") {
    return {
      ok: false,
      error: "app_version_too_high",
      minimumVersion: group.minAppVersion || null,
      maximumVersion: group.maxAppVersion,
      currentVersion: access.appVersion || null,
    } as const;
  }

  let fetchedContent = "";
  try {
    if (isLocalSubscription(source)) {
      fetchedContent = await readSubscriptionContent(env, source);
    } else {
      fetchedContent = await readExternalSubscription(
        env,
        source,
        source.cacheMinutes,
        source.updateEnabled,
      );
    }
  } catch (error) {
    if (error instanceof Error && error.message === "subscription_update_disabled_cache_missing") {
      return { error: "subscription_update_disabled_cache_missing" } as const;
    }
    return { error: "subscription_fetch_failed" } as const;
  }
  // 纯文本节点由后台直接维护，自动重命名只对外部接口生效。
  const uniqueContent = !isLocalSubscription(source) && source.deduplicate
    ? deduplicateSubscriptionContent(fetchedContent)
    : fetchedContent;
  const plaintextContent = source.autoRename && !isLocalSubscription(source)
    ? autoRenameSubscriptionContent(uniqueContent)
    : uniqueContent;
  return { content: plaintextContent };
}
