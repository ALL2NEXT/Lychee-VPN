import type { Env } from "../../infrastructure/runtime/env.ts";
import { normalizePublicBaseUrl } from "./download-link.ts";
import { prepareDownloadProxySync, recoverDownloadProxySync } from "./download-proxy-sync.application.ts";
import { UPDATE_FIELDS } from "./settings.domain.ts";
import {
  acquireManagedOperationLock, releaseManagedOperationLock, writeAppSettings,
} from "./settings.repository.ts";
import type { SettingsPatch } from "./settings.types.ts";

export async function saveAdminAppSettings(env: Env, settings: SettingsPatch) {
  if (!UPDATE_FIELDS.some((field) => Object.hasOwn(settings, field))) return writeAppSettings(env, settings);
  if (settings.resourceMode !== "remote") throw new Error("managed_release_required");
  if (env.runtimePlatform === "worker" && settings.cdnEnabled &&
      !normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "")) {
    throw new Error("download_proxy_worker_public_url_not_configured");
  }
  const lockToken = crypto.randomUUID();
  if (!await acquireManagedOperationLock(env, lockToken)) throw new Error("app_update_operation_in_progress");
  try {
    const current = await recoverDownloadProxySync(env, lockToken);
    const next = {
      ...current,
      resourceMode: settings.resourceMode,
      latestAppVersion: settings.latestAppVersion!,
      remoteSourceUrl: settings.remoteSourceUrl!,
      cdnEnabled: settings.cdnEnabled!,
    };
    const proxySyncKey = await prepareDownloadProxySync(env, current, next, lockToken);
    await writeAppSettings(env, settings, undefined, { lockToken, proxySyncKey });
  } catch (error) {
    await recoverDownloadProxySync(env, lockToken).catch(() => undefined);
    throw error;
  } finally {
    await releaseManagedOperationLock(env, lockToken);
  }
}
