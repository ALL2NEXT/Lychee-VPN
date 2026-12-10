import type { Env } from "../infrastructure/runtime/env.ts";
import { createDownloadSyncKey, normalizePublicBaseUrl, workerAdminUrl } from "../modules/configuration/index.ts";
import type { AppUpdateSettings } from "../modules/configuration/index.ts";

export async function synchronizeDownloadSettingsWithWorker(env: Env, settings: AppUpdateSettings) {
  const adminUrl = workerAdminUrl(env);
  const token = env.DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN?.trim() || "";
  const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
  if (!adminUrl || !token || !publicBaseUrl) throw new Error("download_proxy_worker_not_configured");

  const syncKey = await createDownloadSyncKey(settings, publicBaseUrl, adminUrl);
  let response: Response;
  try {
    response = await fetch(adminUrl, {
      method: "PUT",
      headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
      body: JSON.stringify({ ...settings, syncKey }),
      redirect: "error",
      signal: AbortSignal.timeout(12_000),
    });
  } catch {
    throw new Error("download_proxy_worker_sync_failed");
  }

  let result: { ok?: boolean; syncKey?: string } = {};
  try { result = await response.json() as typeof result; } catch {}
  if (!response.ok || result.ok !== true || result.syncKey !== syncKey) {
    throw new Error("download_proxy_worker_sync_failed");
  }
  return syncKey;
}
