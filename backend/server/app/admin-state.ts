import { ADMIN_STATE_PATH } from "../../contracts/admin-api.ts";
import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { normalizeSubscriptionGroups, readAdminSubscriptionCatalog, saveAdminSubscriptions } from "../modules/subscription/index.ts";
import {
  readAdminAppSettingsRecord, readAdminAppUpdateSettings, saveAdminAppSettings,
} from "../modules/configuration/index.ts";
import { normalizeSettingsPatch } from "../modules/configuration/policy.ts";
import { plainObject } from "../shared/values.ts";

async function readAdminState(env: Env) {
  const [subscriptions, configuration] = await Promise.all([
    readAdminSubscriptionCatalog(env),
    readAdminAppSettingsRecord(env),
  ]);
  const updatedAt = [subscriptions.updatedAt, configuration.updatedAt]
    .filter(Boolean).sort((left, right) => Date.parse(right) - Date.parse(left))[0];
  return {
    version: 2,
    subscriptionVersions: subscriptions.subscriptionVersions,
    subscriptionGroups: subscriptions.subscriptionGroups,
    settings: configuration.settings,
    ...(updatedAt ? { updatedAt } : {}),
  };
}

export async function handleAdminState(path: string, request: Request, env: Env) {
  if (path !== ADMIN_STATE_PATH) return null;
  if (request.method === "GET") {
    const section = new URL(request.url).searchParams.get("section");
    return json(section === "update-management" ? await readAdminAppUpdateSettings(env) : await readAdminState(env));
  }
  if (request.method !== "PUT") return null;
  const incoming: unknown = await request.json();
  try {
    if (!plainObject(incoming)) throw new Error("invalid_admin_state");
    const settings = Object.hasOwn(incoming, "settings") ? normalizeSettingsPatch(incoming.settings) : null;
    if (["subscriptionGroups", "subscriptions", "sources"].some((field) => Object.hasOwn(incoming, field))) {
      await saveAdminSubscriptions(env, normalizeSubscriptionGroups(incoming));
    }
    if (settings) await saveAdminAppSettings(env, settings);
    return json({ ok: true, state: await readAdminState(env) });
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    const status = ["subscription_state_conflict", "app_update_operation_in_progress", "download_proxy_sync_conflict"].includes(message) ? 409
      : message.startsWith("download_proxy_worker_") ? 502
        : 400;
    return json({ ok: false, error: message }, status);
  }
}
