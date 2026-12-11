import type { Env } from "../../infrastructure/runtime/env.ts";
import { createDownloadResourceId, createDownloadSyncKey, normalizePublicBaseUrl, workerAdminUrl } from "./download-link.ts";
import type { AppUpdateSettings } from "./settings.types.ts";

export async function synchronizeDownloadSettingsWithWorker(
  env: Env,
  settings: AppUpdateSettings,
  expectedSyncKey: string,
) {
  const adminUrl = workerAdminUrl(env);
  const token = env.DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN?.trim() || "";
  const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
  if (!adminUrl || !token || !publicBaseUrl) throw new Error("download_proxy_worker_not_configured");

  const syncKey = await createDownloadSyncKey(settings, publicBaseUrl, adminUrl);
  const enabled = settings.resourceMode === "remote" && settings.cdnEnabled;
  const resourceId = enabled
    ? await createDownloadResourceId(settings.latestAppVersion, settings.remoteSourceUrl)
    : "";
  let response: Response;
  try {
    response = await fetch(adminUrl, {
      method: "PUT",
      headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
      body: JSON.stringify({
        enabled,
        latestAppVersion: enabled ? settings.latestAppVersion : "",
        remoteSourceUrl: enabled ? settings.remoteSourceUrl : "",
        resourceId,
        expectedSyncKey,
        syncKey,
      }),
      redirect: "error",
      signal: AbortSignal.timeout(12_000),
    });
  } catch {
    throw new Error("download_proxy_worker_sync_failed");
  }

  let result: { ok?: boolean; syncKey?: string; error?: string } = {};
  try { result = await response.json() as typeof result; } catch {}
  if (!response.ok || result.ok !== true || result.syncKey !== syncKey) {
    if (result.error === "download_proxy_sync_conflict") throw new Error(result.error);
    throw new Error("download_proxy_worker_sync_failed");
  }
  return syncKey;
}
