import type { Env } from "../../infrastructure/runtime/env.ts";
import type { AppUpdateSettings } from "./settings.types.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";

const RESOURCE_HASH_PREFIX = "lychee-apk-resource-v1";
const SYNC_HASH_PREFIX = "lychee-apk-worker-sync-v1";

export function versionedApkPath(version: string) {
  return `v${version}/${APK_FILENAME}`;
}

export function normalizePublicBaseUrl(value: string) {
  const raw = value.trim();
  if (!raw || raw.length > 2048) return "";
  try {
    const url = new URL(raw);
    if (!new Set(["https:", "http:"]).has(url.protocol) || !url.hostname || url.username || url.password ||
        url.pathname !== "/" || url.search || url.hash) return "";
    return url.origin;
  } catch {
    return "";
  }
}

export function workerAdminUrl(env: Env) {
  const raw = env.DOWNLOAD_PROXY_WORKER_ADMIN_URL?.trim() || "";
  if (!raw || raw.length > 4096) return "";
  try {
    const url = new URL(raw);
    if (url.protocol !== "https:" || !url.hostname || url.username || url.password || url.search || url.hash) return "";
    return url.toString();
  } catch {
    return "";
  }
}

export async function createDownloadResourceId(version: string, sourceUrl: string) {
  return sha256(`${RESOURCE_HASH_PREFIX}\n${version}\n${sourceUrl}`);
}

export async function createDownloadSyncKey(
  settings: AppUpdateSettings,
  publicBaseUrl: string,
  adminUrl = "",
) {
  return sha256([
    SYNC_HASH_PREFIX,
    settings.latestAppVersion,
    settings.downloadMode,
    settings.directUrl,
    settings.cdnSourceUrl,
    settings.r2BaseUrl,
    settings.localFileBaseUrl,
    publicBaseUrl,
    adminUrl,
  ].join("\n"));
}

export async function resolveFinalDownloadUrl(
  settings: AppUpdateSettings,
  env: Env,
  syncedKey = "",
): Promise<{ url: string; status: string }> {
  if (!settings.latestAppVersion) return { url: "", status: "version_not_configured" };
  const path = versionedApkPath(settings.latestAppVersion);
  switch (settings.downloadMode) {
    case "direct_url":
      return settings.directUrl
        ? { url: settings.directUrl, status: "ready" }
        : { url: "", status: "download_source_incomplete" };
    case "r2":
      return settings.r2BaseUrl
        ? { url: `${settings.r2BaseUrl}/${path}`, status: "ready" }
        : { url: "", status: "download_source_incomplete" };
    case "local_file":
      return settings.localFileBaseUrl
        ? { url: `${settings.localFileBaseUrl}/${path}`, status: "ready" }
        : { url: "", status: "download_source_incomplete" };
    case "cdn_proxy_url": {
      if (!settings.cdnSourceUrl) return { url: "", status: "download_source_incomplete" };
      const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
      if (!publicBaseUrl) return { url: "", status: "worker_public_url_not_configured" };
      if (env.runtimePlatform !== "worker") {
        const adminUrl = workerAdminUrl(env);
        if (!adminUrl || !env.DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN?.trim()) {
          return { url: "", status: "worker_connection_not_configured" };
        }
        const expectedKey = await createDownloadSyncKey(settings, publicBaseUrl, adminUrl);
        if (!syncedKey || syncedKey !== expectedKey) return { url: "", status: "worker_sync_required" };
      }
      const resourceId = await createDownloadResourceId(settings.latestAppVersion, settings.cdnSourceUrl);
      return {
        url: `${publicBaseUrl}/download/v${settings.latestAppVersion}/${resourceId}/${APK_FILENAME}`,
        status: "ready",
      };
    }
    default:
      return { url: "", status: "invalid_download_mode" };
  }
}

async function sha256(value: string) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
}
