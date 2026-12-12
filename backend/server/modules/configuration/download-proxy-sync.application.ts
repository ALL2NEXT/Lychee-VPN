import type { Env } from "../../infrastructure/runtime/env.ts";
import { createDownloadResourceId, createDownloadSyncKey, normalizePublicBaseUrl, workerAdminUrl } from "./download-link.ts";
import type { AppUpdateSettings } from "./settings.types.ts";
import {
  finishWorkerSyncRecovery, readAppUpdateRecord, recordWorkerSyncAttempt, renewManagedOperationLock,
} from "./settings.repository.ts";

function workerConnection(env: Env) {
  const adminUrl = workerAdminUrl(env);
  const token = env.DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN?.trim() || "";
  const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
  if (!adminUrl || !token || !publicBaseUrl) throw new Error("download_proxy_worker_not_configured");

  return { adminUrl, token, publicBaseUrl };
}

export async function synchronizeDownloadSettingsWithWorker(
  env: Env,
  settings: AppUpdateSettings,
  expectedSyncKey: string,
) {
  const { adminUrl, token, publicBaseUrl } = workerConnection(env);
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
        publicBaseUrl,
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

  let result: { ok?: boolean; syncKey?: string; publicBaseUrl?: string; error?: string } = {};
  try { result = await response.json() as typeof result; } catch {}
  if (["download_proxy_public_base_mismatch", "download_proxy_worker_public_url_not_configured", "download_proxy_sync_conflict"]
    .includes(result.error || "")) throw new Error(result.error);
  if (!response.ok || result.ok !== true || result.syncKey !== syncKey) {
    throw new Error("download_proxy_worker_sync_failed");
  }
  if (normalizePublicBaseUrl(result.publicBaseUrl || "") !== publicBaseUrl) {
    throw new Error("download_proxy_public_base_mismatch");
  }
  return syncKey;
}

export async function recoverDownloadProxySync(env: Env, lockToken: string) {
  const current = await readAppUpdateRecord(env);
  if (!current.pendingSyncKey) return current;
  await renewManagedOperationLock(env, lockToken);
  let syncKey: string;
  try {
    syncKey = await synchronizeDownloadSettingsWithWorker(env, current, current.pendingSyncKey);
  } catch (error) {
    if (!(error instanceof Error) || error.message !== "download_proxy_sync_conflict") throw error;
    // The previous request may have failed before the Worker received it.
    syncKey = await synchronizeDownloadSettingsWithWorker(env, current, current.cdnProxySyncKey);
  }
  await finishWorkerSyncRecovery(env, lockToken, syncKey);
  return { ...current, cdnProxySyncKey: syncKey, pendingSyncKey: "" };
}

export async function prepareDownloadProxySync(
  env: Env, current: AppUpdateSettings, next: AppUpdateSettings, lockToken: string,
) {
  if (env.runtimePlatform === "worker") return "";
  const currentEnabled = current.resourceMode === "remote" && current.cdnEnabled;
  const nextEnabled = next.resourceMode === "remote" && next.cdnEnabled;
  if (!currentEnabled && !nextEnabled) return current.cdnProxySyncKey || "";
  const { adminUrl, publicBaseUrl } = workerConnection(env);
  const nextKey = await createDownloadSyncKey(next, publicBaseUrl, adminUrl);
  // Persist the attempted key before crossing the database boundary. It also covers
  // an accepted request whose response never reached Linux.
  await recordWorkerSyncAttempt(env, lockToken, nextKey);
  return synchronizeDownloadSettingsWithWorker(env, next, current.cdnProxySyncKey || "");
}
