import type { Env } from "../../../infrastructure/runtime/env.ts";
import { corsHeaders, json } from "../../../infrastructure/http/responses.ts";
import type { ClientAuth } from "../../../shared/client-auth.ts";
import { downloadManagedSubscription } from "../application/subscription-client.service.ts";

const errorStatuses = {
  subscription_not_found: 404,
  account_access_denied: 403,
  app_version_too_low: 403,
  app_version_too_high: 403,
  subscription_update_disabled_cache_missing: 503,
  subscription_fetch_failed: 502,
};

export async function handleManagedSubscription(path: string, env: Env, auth: ClientAuth) {
  const suffix = path.slice("/api/subscription/".length);
  if (!/^\d+$/.test(suffix)) return json({ error: "subscription_not_found" }, 404);
  const result = await downloadManagedSubscription(env, suffix, auth.access);
  if (result.error) return json(result, errorStatuses[result.error]);
  return new Response(result.content, {
    headers: {
      ...corsHeaders(),
      "content-type": "text/plain; charset=utf-8",
      "cache-control": "no-store",
    },
  });
}
