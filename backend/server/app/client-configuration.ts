import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { publicAppUpdate, publicClientSettings } from "../modules/configuration/policy.ts";
import { normalizeDeviceId } from "../modules/device/index.ts";
import { readAppSettings, readClientSubscriptionCatalog } from "../modules/subscription/index.ts";
import { beijingTimestamp } from "../shared/time.ts";

export async function handleClientConfiguration(request: Request, env: Env) {
  const url = new URL(request.url);
  const deviceId = normalizeDeviceId(url.searchParams.get("deviceId"));
  if (!deviceId) return json({ ok: false, error: "device_id_required" }, 401);
  const result = await readClientSubscriptionCatalog(env, deviceId);
  if (!result.ok) return json(result, 403);
  return json({
    subscriptionVersions: result.subscriptionVersions,
    subscriptions: result.subscriptions.map((source) => ({
      ...source,
      url: `${url.origin}/api/subscription/${encodeURIComponent(source.id)}`,
    })),
    settings: publicClientSettings(result.settings),
    generatedAt: beijingTimestamp(),
  });
}

export async function handleAppUpdate(request: Request, env: Env) {
  const versionAwareClient = new URL(request.url).searchParams.has("clientVersion");
  return json(publicAppUpdate(await readAppSettings(env), versionAwareClient));
}
