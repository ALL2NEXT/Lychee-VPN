import { readSubscriptionTraffic, refreshSubscriptions } from "./subscription.admin.routes.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { reconcileSubscriptionVersions } from "./subscription-versions.ts";
import { readState, writeState, normalizeState } from "./state.repository.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { validateAndWarmSubscriptionSources } from "./subscription.service.ts";

export async function handleAdminState(path: string, request: Request, env: Env) {
  if (path === "/api/subscriptions/traffic" && request.method === "GET") {
    return readSubscriptionTraffic(request, env);
  }

  if (path === "/api/subscriptions/refresh" && request.method === "POST") {
    return refreshSubscriptions(request, env);
  }

  if (path === "/api/state" && request.method === "GET") {
    return json(await readState(env, { includeSubscriptionContent: true }));
  }

  if (path === "/api/state" && request.method === "PUT") {
    const incoming = await request.json();
    try {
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
      return json({ ok: true, state: next });
    } catch (error) {
      return json({
        ok: false,
        error: error instanceof Error ? error.message : String(error),
      }, 400);
    }
  }

  return null;
}
