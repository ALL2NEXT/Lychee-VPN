import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { publicAppUpdate, publicClientSettings } from "../modules/configuration/policy.ts";
import type { AuthContext } from "../modules/session/index.ts";
import { readAppSettings, readClientSubscriptionCatalog } from "../modules/subscription/index.ts";
import { beijingTimestamp } from "../shared/time.ts";

export async function handleClientConfiguration(request: Request, env: Env, auth: AuthContext) {
  const url = new URL(request.url);
  const result = await readClientSubscriptionCatalog(env, auth);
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

export async function handleAppUpdate(env: Env) {
  return json(publicAppUpdate(await readAppSettings(env)));
}

export async function handleRegistrationSettings(env: Env) {
  const { registrationEnabled, requireAdminRegistrationCode } = await readAppSettings(env);
  return json({ registrationEnabled, requireAdminRegistrationCode });
}
