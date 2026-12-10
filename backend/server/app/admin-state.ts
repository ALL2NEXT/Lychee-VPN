import { ADMIN_STATE_PATH } from "../../contracts/admin-api.ts";
import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { normalizeSubscriptionGroups, readAdminSubscriptionCatalog, saveAdminSubscriptions } from "../modules/subscription/index.ts";
import {
  markAppUpdateWorkerSynchronized, normalizePublicBaseUrl, readAdminAppSettingsRecord,
  readAppUpdateRecord, writeAppSettings,
} from "../modules/configuration/index.ts";
import { normalizeSettingsPatch } from "../modules/configuration/policy.ts";
import { plainObject } from "../shared/values.ts";
import type { AppUpdateSettings } from "../modules/configuration/index.ts";
import { synchronizeDownloadSettingsWithWorker } from "./download-proxy-sync.ts";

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
  if (request.method === "GET") return json(await readAdminState(env));
  if (request.method !== "PUT") return null;
  const incoming: unknown = await request.json();
  try {
    if (!plainObject(incoming)) throw new Error("invalid_admin_state");
    const settings = Object.hasOwn(incoming, "settings") ? normalizeSettingsPatch(incoming.settings) : null;
    if (["subscriptionGroups", "subscriptions", "sources"].some((field) => Object.hasOwn(incoming, field))) {
      await saveAdminSubscriptions(env, normalizeSubscriptionGroups(incoming));
    }
    if (settings) {
      const updateFieldsPresent = [
        "latestAppVersion", "downloadMode", "directUrl", "cdnSourceUrl", "r2BaseUrl", "localFileBaseUrl",
      ].some((field) => Object.hasOwn(settings, field));
      let currentUpdate: AppUpdateSettings | null = null;
      let nextUpdate: AppUpdateSettings | null = null;
      let syncKey = "";
      if (updateFieldsPresent) {
        const current = await readAppUpdateRecord(env);
        currentUpdate = {
          latestAppVersion: current.latestAppVersion,
          downloadMode: current.downloadMode,
          directUrl: current.directUrl,
          cdnSourceUrl: current.cdnSourceUrl,
          r2BaseUrl: current.r2BaseUrl,
          localFileBaseUrl: current.localFileBaseUrl,
        };
        nextUpdate = {
          latestAppVersion: settings.latestAppVersion!,
          downloadMode: settings.downloadMode!,
          directUrl: settings.directUrl!,
          cdnSourceUrl: settings.cdnSourceUrl!,
          r2BaseUrl: settings.r2BaseUrl!,
          localFileBaseUrl: settings.localFileBaseUrl!,
        };
        if (env.runtimePlatform === "worker" && nextUpdate.downloadMode === "cdn_proxy_url" &&
            !normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "")) {
          throw new Error("download_proxy_worker_public_url_not_configured");
        }
        if (env.runtimePlatform !== "worker" &&
            (currentUpdate.downloadMode === "cdn_proxy_url" || nextUpdate.downloadMode === "cdn_proxy_url")) {
          syncKey = await synchronizeDownloadSettingsWithWorker(env, nextUpdate);
        }
      }

      try {
        await writeAppSettings(env, settings);
        if (syncKey) await markAppUpdateWorkerSynchronized(env, syncKey);
      } catch (error) {
        if (syncKey && currentUpdate) {
          try { await synchronizeDownloadSettingsWithWorker(env, currentUpdate); } catch {}
        }
        throw error;
      }
    }
    return json({ ok: true, state: await readAdminState(env) });
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    const status = message === "subscription_state_conflict" ? 409
      : message.startsWith("download_proxy_worker_") ? 502
        : 400;
    return json({ ok: false, error: message }, status);
  }
}
