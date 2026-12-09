import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { readAppSettingsRecord, readAppUpdateSettings, readRegistrationPolicy } from "../modules/configuration/index.ts";
import type { AuthContext } from "../modules/session/index.ts";
import { readClientSubscriptionCatalog } from "../modules/subscription/index.ts";
import { beijingTimestamp } from "../shared/time.ts";

export async function handleClientConfiguration(request: Request, env: Env, auth: AuthContext, ctx?: BackendExecutionContext) {
  const url = new URL(request.url);
  const [result, { settings }] = await Promise.all([
    readClientSubscriptionCatalog(env, auth, ctx),
    readAppSettingsRecord(env),
  ]);
  return json({
    subscriptionVersions: result.subscriptionVersions,
    subscriptions: result.subscriptions.map((source) => ({
      ...source,
      url: `${url.origin}/api/subscription/${encodeURIComponent(source.id)}`,
    })),
    settings,
    generatedAt: beijingTimestamp(),
  });
}

export async function handleAppUpdate(env: Env) {
  return json(await readAppUpdateSettings(env));
}

export async function handleRegistrationSettings(env: Env) {
  return json(await readRegistrationPolicy(env));
}
