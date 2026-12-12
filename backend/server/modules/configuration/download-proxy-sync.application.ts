import type { Env } from "../../infrastructure/runtime/env.ts";
import type { SourceUrlResolution } from "./download-link.ts";
import { createDownloadResourceId, createDownloadSyncKey, normalizePublicBaseUrl, resolveSourceUrl, workerAdminUrl } from "./download-link.ts";
import type { AppUpdateSettings, ResourceSource } from "./settings.types.ts";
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
  source: SourceUrlResolution,
  expectedSyncKey: string,
) {
  const { adminUrl, token, publicBaseUrl } = workerConnection(env);
  const syncKey = await createDownloadSyncKey(settings, publicBaseUrl, adminUrl, source);
  const enabled = settings.distributionStrategy === "cdn_proxy" && Boolean(source.url);
  const resourceId = enabled ? await createDownloadResourceId(settings, source) : "";
  let response: Response;
  try {
    response = await fetch(adminUrl, {
      method: "PUT",
      headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
      body: JSON.stringify({
        enabled,
        publicBaseUrl,
        latestAppVersion: enabled ? settings.latestAppVersion : "",
        sourceUrl: enabled ? source.url : "",
        resourceSource: enabled ? settings.resourceSource : "",
        resourceId,
        resourceIdentity: enabled ? source.resourceIdentity : "",
        resourceSha256: enabled ? source.resourceSha256 : "",
        sourceEtag: "",
        sourceLastModified: "",
        sourceSize: enabled ? source.sourceSize : 0,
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
  let settings = current;
  let source = await resolveSourceUrl(current, env);
  if (current.distributionStrategy === "cdn_proxy" && !source.url) {
    settings = { ...current, distributionStrategy: "direct" };
    source = emptySource(current.resourceSource);
  }
  try {
    syncKey = await synchronizeDownloadSettingsWithWorker(env, settings, source, current.pendingSyncKey);
  } catch (error) {
    if (!(error instanceof Error) || error.message !== "download_proxy_sync_conflict") throw error;
    // The prior request may have reached Worker before its response was lost.
    syncKey = await synchronizeDownloadSettingsWithWorker(env, settings, source, current.cdnProxySyncKey);
  }
  await finishWorkerSyncRecovery(env, lockToken, syncKey);
  return { ...current, cdnProxySyncKey: syncKey, pendingSyncKey: "" };
}

export async function prepareDownloadProxySync(
  env: Env,
  current: AppUpdateSettings,
  next: AppUpdateSettings,
  lockToken: string,
  source?: SourceUrlResolution,
) {
  if (env.runtimePlatform === "worker") return "";
  const currentEnabled = current.distributionStrategy === "cdn_proxy";
  const nextEnabled = next.distributionStrategy === "cdn_proxy";
  if (!currentEnabled && !nextEnabled) return current.cdnProxySyncKey || "";
  const resolved = source || await resolveSourceUrl(next, env);
  if (nextEnabled && !resolved.url) throw new Error(resolved.status);
  const { adminUrl, publicBaseUrl } = workerConnection(env);
  const nextKey = await createDownloadSyncKey(next, publicBaseUrl, adminUrl, resolved);
  // Save the desired proxy binding before crossing the database boundary.
  await recordWorkerSyncAttempt(env, lockToken, nextKey);
  return synchronizeDownloadSettingsWithWorker(env, next, resolved, current.cdnProxySyncKey || "");
}

function emptySource(resourceSource: ResourceSource | null): SourceUrlResolution {
  return { url: "", status: "", resourceSource, resourceIdentity: "", resourceSha256: "", sourceEtag: "", sourceSize: 0, object: null };
}
