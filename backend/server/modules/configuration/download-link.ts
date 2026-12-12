import type { Env } from "../../infrastructure/runtime/env.ts";
import type { AppUpdateSettings } from "./settings.types.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";
import type { StoredApkObject } from "../../infrastructure/storage/managed-apk.ts";
import { configuredCertificate, currentEvidence, isPublishedObjectTrusted } from "./apk-storage/apk-verification.ts";

const RESOURCE_HASH_PREFIX = "lychee-apk-resource-v1";
const SYNC_HASH_PREFIX = "lychee-apk-worker-sync-v2";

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
  const resourceId = settings.resourceMode === "remote" && settings.cdnEnabled
    ? await createDownloadResourceId(settings.latestAppVersion, settings.remoteSourceUrl)
    : "";
  return sha256([
    SYNC_HASH_PREFIX,
    settings.resourceMode,
    settings.latestAppVersion,
    settings.cdnEnabled ? "1" : "0",
    settings.remoteSourceUrl,
    resourceId,
    publicBaseUrl,
    adminUrl,
  ].join("\n"));
}

export async function resolveFinalDownloadUrl(
  settings: AppUpdateSettings,
  env: Env,
  managedObject?: StoredApkObject | null,
  allowPublicationRepair = false,
): Promise<{ url: string; status: string }> {
  if (!settings.latestAppVersion) return { url: "", status: "version_not_configured" };
  const path = versionedApkPath(settings.latestAppVersion);
  if (settings.resourceMode === "remote") {
    if (!settings.remoteSourceUrl) return { url: "", status: "download_source_incomplete" };
    if (!settings.cdnEnabled) return { url: settings.remoteSourceUrl, status: "ready" };
    const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
    if (!publicBaseUrl) return { url: "", status: "worker_public_url_not_configured" };
    if (env.runtimePlatform !== "worker") {
      const adminUrl = workerAdminUrl(env);
      if (!adminUrl || !env.DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN?.trim()) {
        return { url: "", status: "worker_connection_not_configured" };
      }
      const expectedKey = await createDownloadSyncKey(settings, publicBaseUrl, adminUrl);
      if (!settings.cdnProxySyncKey || settings.cdnProxySyncKey !== expectedKey) {
        return { url: "", status: "worker_sync_required" };
      }
    }
    const resourceId = await createDownloadResourceId(settings.latestAppVersion, settings.remoteSourceUrl);
    return {
      url: `${publicBaseUrl}/download/v${settings.latestAppVersion}/${resourceId}/${APK_FILENAME}`,
      status: "ready",
    };
  }

  if (settings.migrationStatus === "managed_migration_pending" && settings.migrationFallbackUrl) {
    return { url: `${settings.migrationFallbackUrl.replace(/\/+$/, "")}/${path}`, status: "managed_migration_pending" };
  }
  if (settings.migrationStatus === "remote_source_conflict") return { url: "", status: "remote_source_conflict" };
  if (!env.APK_STORAGE) return { url: "", status: "managed_storage_not_configured" };
  const expectedKey = path;
  if (settings.managedResourceKey !== expectedKey) return { url: "", status: "managed_resource_unavailable" };
  let object: StoredApkObject | null;
  try { object = managedObject === undefined ? await env.APK_STORAGE.statObject(expectedKey, true) : managedObject; } catch {
    return { url: "", status: "managed_storage_unavailable" };
  }
  if (!object) return { url: "", status: "managed_resource_unavailable" };
  const certificate = configuredCertificate(env.APK_SIGNING_CERT_SHA256);
  const validated = currentEvidence(object, certificate, settings.latestAppVersion)?.result;
  const trusted = allowPublicationRepair
    ? Boolean(validated && validated.sha256 === settings.managedSha256)
    : isPublishedObjectTrusted(object, certificate, settings.latestAppVersion, settings.managedSha256);
  if (object.key !== expectedKey || !trusted) {
    return { url: "", status: "managed_publication_integrity_failed" };
  }
  const configuredBase = env.APK_STORAGE.backend === "r2" ? env.R2_PUBLIC_BASE_URL : env.APK_PUBLIC_BASE_URL;
  const publicBaseUrl = normalizePublicBaseUrl(configuredBase || "");
  if (!publicBaseUrl) return { url: "", status: "managed_public_url_not_configured" };
  return { url: `${publicBaseUrl}/${expectedKey}`, status: "ready" };
}

export async function describeAppUpdatePublication(
  settings: AppUpdateSettings, env: Env, managedObject?: StoredApkObject | null, allowPublicationRepair = false,
) {
  const resolution = await resolveFinalDownloadUrl(settings, env, managedObject, allowPublicationRepair);
  return {
    latestAppVersion: settings.latestAppVersion,
    resourceMode: settings.resourceMode,
    cdnEnabled: settings.cdnEnabled,
    appDownloadUrl: resolution.url,
    cdnProxyStatus: resolution.status,
    migrationStatus: settings.migrationStatus,
    storageBackend: env.APK_STORAGE?.backend || (env.runtimePlatform === "worker" ? "r2" : "filesystem"),
  };
}

async function sha256(value: string) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
}
