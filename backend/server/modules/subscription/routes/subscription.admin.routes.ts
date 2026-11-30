import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { readSubscriptionTraffic, refreshSubscriptions } from "../application/subscription-admin.service.ts";

export async function handleAdminSubscriptions(path: string, request: Request, env: Env) {
  if (path === "/api/subscriptions/traffic" && request.method === "GET") {
    const requestedIds = new URL(request.url).searchParams.getAll("id");
    return json(await readSubscriptionTraffic(env, requestedIds));
  }
  if (path === "/api/subscriptions/refresh" && request.method === "POST") {
    const incoming = await readJsonObject(request);
    const requestedIds = new Set(Array.isArray(incoming.ids)
      ? incoming.ids.filter((id): id is string => typeof id === "string" && id.trim().length > 0)
        .map((id) => id.trim())
      : []);
    if (requestedIds.size === 0) return json({ ok: false, error: "subscription_ids_required" }, 400);
    return json(await refreshSubscriptions(env, requestedIds));
  }
  return null;
}
