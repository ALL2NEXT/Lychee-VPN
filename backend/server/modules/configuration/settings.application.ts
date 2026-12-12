import type { Env } from "../../infrastructure/runtime/env.ts";
import { normalizePublicBaseUrl, resolveSourceUrl } from "./download-link.ts";
import { prepareDownloadProxySync, recoverDownloadProxySync } from "./download-proxy-sync.application.ts";
import { UPDATE_FIELDS } from "./settings.domain.ts";
import {
  acquireManagedOperationLock, releaseManagedOperationLock, writeAppSettings,
} from "./settings.repository.ts";
import type { SettingsPatch } from "./settings.types.ts";

export async function saveAdminAppSettings(env: Env, settings: SettingsPatch) {
  if (!UPDATE_FIELDS.some((field) => Object.hasOwn(settings, field))) return writeAppSettings(env, settings);
  // An empty first-run or legacy update panel is a no-op; it must not block saving unrelated settings.
  if (!settings.latestAppVersion && !settings.remoteSourceUrl) {
    const baseSettings = Object.fromEntries(Object.entries(settings).filter(([field]) =>
      !UPDATE_FIELDS.includes(field as typeof UPDATE_FIELDS[number]) && field !== "remoteAppVersion")) as SettingsPatch;
    return writeAppSettings(env, baseSettings);
  }
  if (settings.resourceSource !== "remote_url") throw new Error("managed_release_required");
  if (env.runtimePlatform === "worker" && settings.distributionStrategy === "cdn_proxy" &&
      !normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "")) {
    throw new Error("download_proxy_worker_public_url_not_configured");
  }
  const lockToken = crypto.randomUUID();
  if (!await acquireManagedOperationLock(env, lockToken)) throw new Error("app_update_operation_in_progress");
  try {
    const current = await recoverDownloadProxySync(env, lockToken);
    const next = {
      ...current,
      resourceSource: "remote_url" as const,
      distributionStrategy: settings.distributionStrategy!,
      latestAppVersion: settings.latestAppVersion!,
      remoteSourceUrl: settings.remoteSourceUrl!,
      remoteAppVersion: settings.latestAppVersion!,
    };
    const source = await resolveSourceUrl(next, env);
    if (!source.url) throw new Error(source.status);
    const proxySyncKey = await prepareDownloadProxySync(env, current, next, lockToken, source);
    await writeAppSettings(env, settings, undefined, { lockToken, proxySyncKey });
  } catch (error) {
    await recoverDownloadProxySync(env, lockToken).catch(() => undefined);
    throw error;
  } finally {
    await releaseManagedOperationLock(env, lockToken);
  }
}
