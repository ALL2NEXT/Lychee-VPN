import type { BackendExecutionContext, Env } from "../../../infrastructure/runtime/env.ts";
import { isAppVersionAtLeast } from "../../../shared/app-version.ts";
import { isFutureTimestamp } from "../../../shared/time.ts";
import type { AuthContext } from "../../session/index.ts";
import { subscriptionGroupAccessError } from "../domain/subscription-access.ts";
import { autoRenameSubscriptionContent, deduplicateSubscriptionContent } from "../format/content.ts";
import { readSubscriptionCatalog } from "../repository/subscription.repository.ts";
import { readSubscriptionContent } from "../repository/subscription-body.repository.ts";
import { isContentFresh, readExternalSubscription, refreshExternalSubscription } from "./subscription.service.ts";
import type { SubscriptionGroup, SubscriptionSource } from "../types/subscription.types.ts";

const hasSubscriptionData = (source: SubscriptionSource) =>
  source.sourceType === "content" || Boolean(source.url);

const isLocalSubscription = (source: SubscriptionSource) =>
  source.sourceType === "content";

function subscriptionAccess(auth: AuthContext) {
  return {
    accountStatus: "normal" as const, identityType: auth.identityType,
    vipActive: isFutureTimestamp(auth.vipExpiresAt), appVersion: auth.appVersion,
  };
}

export async function readClientSubscriptionCatalog(env: Env, auth: AuthContext, ctx?: BackendExecutionContext) {
  const access = subscriptionAccess(auth);
  const visible = (group: SubscriptionGroup) => subscriptionGroupAccessError(group, access, isAppVersionAtLeast) === null;
  const initial = await readSubscriptionCatalog(env, { includeCache: true });
  const now = Date.now();
  const due = initial.groups.filter(visible).flatMap((group) => group.subscriptions).filter((source) =>
    source.enabled && source.url && source.updateEnabled && !isContentFresh(source, initial.cache.get(source.id)) &&
    (initial.cache.get(source.id)?.refresh_blocked_until ?? 0) <= now);

  let catalog = initial;
  if (due.length) {
    if (ctx) {
      // Outbound tasks may finish after the HTTP response. They reuse its policy and persist their own logs.
      const backgroundEnv = {
        ...env,
        __systemLogRecordingSettings: env.__systemLogRecordingSettings,
        __systemLogSink: undefined,
        __systemLogTaskSink: undefined,
      };
      ctx.waitUntil(refreshDueSubscriptions(backgroundEnv, due, initial.cache));
    } else {
      await refreshDueSubscriptions(env, due, initial.cache);
      catalog = await readSubscriptionCatalog(env, { includeCache: true });
    }
  }
  const subscriptions = catalog.groups.filter(visible).flatMap((group) => group.subscriptions)
    .filter((source) => source.enabled && hasSubscriptionData(source))
    .map((source) => ({ enabled: true, id: source.id, name: source.name }));
  return {
    ok: true,
    subscriptionVersions: Object.fromEntries(subscriptions.map(({ id }) => [id, catalog.versions.get(id) ?? 0])),
    subscriptions,
  } as const;
}

async function refreshDueSubscriptions(
  env: Env, sources: SubscriptionSource[], cache: Awaited<ReturnType<typeof readSubscriptionCatalog>>["cache"],
) {
  for (let index = 0; index < sources.length; index += 4) {
    await Promise.allSettled(sources.slice(index, index + 4).map((source) =>
      refreshExternalSubscription(env, source, "content", cache.get(source.id) ?? null, false)));
  }
}

export async function downloadManagedSubscription(env: Env, suffix: string, auth: AuthContext) {
  const { groups: [group] } = await readSubscriptionCatalog(env, { sourceId: suffix });
  const source = group?.subscriptions[0];
  if (!group || !group.enabled || !source || !source.enabled || !hasSubscriptionData(source)) {
    return { error: "subscription_not_found" } as const;
  }

  const access = subscriptionAccess(auth);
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
      fetchedContent = await readExternalSubscription(env, source);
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
