import { ADMIN_STATE_PATH } from "../../contracts/admin-api.ts";
import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { normalizeSubscriptionGroups, readAdminSubscriptionCatalog, saveAdminSubscriptions } from "../modules/subscription/index.ts";
import {
  markAppUpdateWorkerSynchronized, normalizePublicBaseUrl, readAdminAppSettingsRecord,
  readAppUpdateRecord, synchronizeDownloadSettingsWithWorker, writeAppSettings,
} from "../modules/configuration/index.ts";
import { normalizeSettingsPatch } from "../modules/configuration/policy.ts";
import { plainObject } from "../shared/values.ts";
import type { AppUpdateSettings } from "../modules/configuration/index.ts";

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
        "latestAppVersion", "resourceMode", "remoteSourceUrl", "cdnEnabled",
      ].some((field) => Object.hasOwn(settings, field));
      let currentUpdate: AppUpdateSettings | null = null;
      let nextUpdate: AppUpdateSettings | null = null;
      let syncKey = "";
      if (updateFieldsPresent) {
        const current = await readAppUpdateRecord(env);
        currentUpdate = {
          latestAppVersion: current.latestAppVersion,
          resourceMode: current.resourceMode,
          remoteSourceUrl: current.remoteSourceUrl,
          cdnEnabled: current.cdnEnabled,
          managedResourceKey: current.managedResourceKey,
          managedSha256: current.managedSha256,
          migrationStatus: current.migrationStatus,
          migrationFallbackUrl: current.migrationFallbackUrl,
          migrationLegacyJson: current.migrationLegacyJson,
          cdnProxySyncKey: current.cdnProxySyncKey,
        };
        nextUpdate = {
          latestAppVersion: settings.latestAppVersion!,
          resourceMode: settings.resourceMode!,
          remoteSourceUrl: settings.remoteSourceUrl!,
          cdnEnabled: settings.cdnEnabled!,
          managedResourceKey: current.managedResourceKey,
          managedSha256: current.managedSha256,
          migrationStatus: current.migrationStatus,
          migrationFallbackUrl: current.migrationFallbackUrl,
          migrationLegacyJson: current.migrationLegacyJson,
        };
        if (nextUpdate.resourceMode !== "remote") throw new Error("managed_release_required");
        if (env.runtimePlatform === "worker" && nextUpdate.cdnEnabled &&
            !normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "")) {
          throw new Error("download_proxy_worker_public_url_not_configured");
        }
        if (env.runtimePlatform !== "worker" &&
            (currentUpdate.cdnEnabled || nextUpdate.cdnEnabled || Boolean(currentUpdate.cdnProxySyncKey))) {
          syncKey = await synchronizeDownloadSettingsWithWorker(env, nextUpdate, currentUpdate.cdnProxySyncKey || "");
        }
      }

      try {
        await writeAppSettings(env, settings);
        if (syncKey) await markAppUpdateWorkerSynchronized(env, syncKey);
      } catch (error) {
        if (syncKey && currentUpdate) {
          try {
            const rollbackKey = await synchronizeDownloadSettingsWithWorker(env, currentUpdate, syncKey);
            await markAppUpdateWorkerSynchronized(env, rollbackKey);
          } catch {}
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
