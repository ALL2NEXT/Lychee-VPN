import type { Env } from "../../infrastructure/runtime/env.ts";
import type { SubscriptionSource } from "./subscription.types.ts";
import { subscriptionGroupAccessError } from "./access/subscription-access.ts";
import { incrementSubscriptionVersions } from "./subscription-versions.ts";
import { readState, writeState } from "./state.repository.ts";
import { publicClientSettings } from "../configuration/settings.domain.ts";
import { resolveAccountAccess } from "../account/device/device.repository.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { normalizeAccountId } from "../account/account.domain.ts";
import { isAppVersionAtLeast } from "../../shared/app-version.ts";
import { isExternalSubscriptionRefreshDue, readExternalSubscription } from "./subscription.service.ts";
import { autoRenameSubscriptionContent, deduplicateSubscriptionContent } from "./format/content.ts";
import { readSubscriptionContent } from "./subscription.repository.ts";
import { corsHeaders, json } from "../../infrastructure/http/responses.ts";

const hasSubscriptionData = (source: SubscriptionSource) =>
  source.sourceType === "content" || Boolean(source.content || source.url);

const isLocalSubscription = (source: SubscriptionSource) =>
  source.sourceType === "content" || Boolean(source.content);

export async function handleClient(request: Request, env: Env) {
  const requestUrl = new URL(request.url);
  const deviceId = normalizeAccountId(requestUrl.searchParams.get("deviceId"));
  if (!deviceId) {
    return json({ ok: false, error: "device_id_required" }, 401);
  }
  const access = await resolveAccountAccess(env, deviceId);
  if (access.deviceBlocked) {
    return json({ ok: false, error: "device_banned" }, 403);
  }
  if (!access.registered) {
    return json({ ok: false, error: "account_access_denied" }, 403);
  }
  if (access.accountStatus === "banned") {
    return json({ ok: false, error: "account_banned" }, 403);
  }
  const origin = requestUrl.origin;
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
      url: `${origin}/api/subscription/${encodeURIComponent(source.id)}`,
    }));
  });
  return json({
    subscriptionVersions: Object.fromEntries(subscriptions.map((subscription) => [
      subscription.id,
      state.subscriptionVersions[subscription.id] ?? 0,
    ])),
    subscriptions,
    settings: publicClientSettings(state.settings),
    generatedAt: beijingTimestamp(),
  });
}

export async function handleManagedSubscription(path: string, request: Request, env: Env) {
  const suffix = path.slice("/api/subscription/".length);
  if (!/^\d+$/.test(suffix)) {
    return json({ error: "subscription_not_found" }, 404);
  }

  const state = await readState(env);
  const group = state.subscriptionGroups.find((item) =>
    item.subscriptions.some((itemSource) => itemSource.id === suffix));
  const source = group?.subscriptions.find((item) => item.id === suffix);
  if (!group || !group.enabled || !source || !source.enabled || !hasSubscriptionData(source)) {
    return json({ error: "subscription_not_found" }, 404);
  }

  const requestUrl = new URL(request.url);
  const deviceId = normalizeAccountId(requestUrl.searchParams.get("deviceId"));
  if (!deviceId) {
    return json({ ok: false, error: "device_id_required" }, 401);
  }
  const access = await resolveAccountAccess(env, deviceId);
  if (access.deviceBlocked) return json({ ok: false, error: "device_banned" }, 403);
  if (!access.registered) return json({ ok: false, error: "account_access_denied" }, 403);
  if (access.accountStatus === "banned") return json({ ok: false, error: "account_banned" }, 403);
  const accessError = subscriptionGroupAccessError(group, access, isAppVersionAtLeast);
  if (accessError === "account_access_denied") {
    return json({
      ok: false,
      error: "account_access_denied",
      requiredStatuses: group.allowedStatuses,
      requiredMembershipTypes: group.allowedMembershipTypes,
      accountStatus: access.accountStatus,
      vipActive: access.vipActive,
    }, 403);
  }
  if (accessError === "app_version_too_low") {
    return json({
      ok: false,
      error: "app_version_too_low",
      minimumVersion: group.minAppVersion,
      maximumVersion: group.maxAppVersion || null,
      currentVersion: access.appVersion || null,
    }, 403);
  }
  if (accessError === "app_version_too_high") {
    return json({
      ok: false,
      error: "app_version_too_high",
      minimumVersion: group.minAppVersion || null,
      maximumVersion: group.maxAppVersion,
      currentVersion: access.appVersion || null,
    }, 403);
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
      return json({ error: "subscription_update_disabled_cache_missing" }, 503);
    }
    return json({ error: "subscription_fetch_failed" }, 502);
  }
  // 纯文本节点由后台直接维护，自动重命名只对外部接口生效。
  const uniqueContent = !isLocalSubscription(source) && source.deduplicate
    ? deduplicateSubscriptionContent(fetchedContent)
    : fetchedContent;
  const plaintextContent = source.autoRename && !isLocalSubscription(source)
    ? autoRenameSubscriptionContent(uniqueContent)
    : uniqueContent;
  return new Response(plaintextContent, {
    headers: {
      ...corsHeaders(),
      "content-type": "text/plain; charset=utf-8",
      "cache-control": "no-store",
    },
  });
}
