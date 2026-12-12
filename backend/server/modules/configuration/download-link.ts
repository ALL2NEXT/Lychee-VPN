import type { Env } from "../../infrastructure/runtime/env.ts";
import type { StoredApkObject } from "../../infrastructure/storage/managed-apk.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";
import { configuredCertificate, currentEvidence, isPublishedObjectTrusted } from "./apk-storage/apk-verification.ts";
import type { AppUpdateSettings, DistributionStrategy, ResourceSource } from "./settings.types.ts";

const RESOURCE_HASH_PREFIX = "lychee-apk-resource-v1";
const MANAGED_RESOURCE_HASH_PREFIX = "lychee-apk-resource-v2";
const SYNC_HASH_PREFIX = "lychee-apk-worker-sync-v2";
const MANAGED_SYNC_HASH_PREFIX = "lychee-apk-worker-sync-v3";

export interface SourceUrlResolution {
  url: string;
  status: string;
  resourceSource: ResourceSource | null;
  resourceIdentity: string;
  resourceSha256: string;
  sourceEtag: string;
  sourceSize: number;
  object: StoredApkObject | null;
}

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

export async function createDownloadResourceId(version: string, sourceUrl: string): Promise<string>;
export async function createDownloadResourceId(settings: AppUpdateSettings, source: SourceUrlResolution): Promise<string>;
export async function createDownloadResourceId(
  input: string | AppUpdateSettings,
  sourceOrUrl: SourceUrlResolution | string,
) {
  if (typeof input === "string") return sha256(`${RESOURCE_HASH_PREFIX}\n${input}\n${sourceOrUrl as string}`);
  const source = sourceOrUrl as SourceUrlResolution;
  if (input.resourceSource === "remote_url") {
    // Keeps existing remote URL resource IDs stable across v45 deployment.
    return sha256(`${RESOURCE_HASH_PREFIX}\n${input.latestAppVersion}\n${source.url}`);
  }
  return sha256([
    MANAGED_RESOURCE_HASH_PREFIX,
    input.resourceSource || "",
    input.latestAppVersion,
    source.url,
    source.resourceIdentity,
    source.resourceSha256,
    String(source.sourceSize),
  ].join("\n"));
}

export async function createDownloadSyncKey(
  settings: AppUpdateSettings,
  publicBaseUrl: string,
  adminUrl = "",
  source?: SourceUrlResolution,
) {
  const enabled = settings.distributionStrategy === "cdn_proxy" && Boolean(source?.url);
  const resolved = source || emptySource(settings.resourceSource);
  const resourceId = enabled ? await createDownloadResourceId(settings, resolved) : "";
  if (settings.resourceSource === "remote_url") {
    // Existing remote CDN grants keep their old key and therefore survive the schema-only model split.
    return sha256([
      SYNC_HASH_PREFIX,
      "remote",
      settings.latestAppVersion,
      enabled ? "1" : "0",
      resolved.url,
      resourceId,
      publicBaseUrl,
      adminUrl,
    ].join("\n"));
  }
  return sha256([
    MANAGED_SYNC_HASH_PREFIX,
    settings.resourceSource || "",
    settings.latestAppVersion,
    enabled ? "cdn_proxy" : "direct",
    resolved.url,
    resourceId,
    resolved.resourceIdentity,
    resolved.resourceSha256,
    String(resolved.sourceSize),
    publicBaseUrl,
    adminUrl,
  ].join("\n"));
}

export async function resolveSourceUrl(
  settings: AppUpdateSettings,
  env: Env,
  managedObject?: StoredApkObject | null,
  allowPublicationRepair = false,
): Promise<SourceUrlResolution> {
  const empty = (status: string): SourceUrlResolution => ({
    url: "", status, resourceSource: settings.resourceSource, resourceIdentity: "", resourceSha256: "",
    sourceEtag: "", sourceSize: 0, object: null,
  });
  if (!settings.latestAppVersion) return empty("version_not_configured");
  if (settings.migrationStatus === "remote_source_conflict") return empty("remote_source_conflict");
  if (settings.migrationStatus === "resource_source_migration_pending") return empty("resource_source_migration_pending");
  if (!settings.resourceSource) return empty("resource_source_migration_pending");

  if (settings.resourceSource === "remote_url") {
    if (!settings.remoteSourceUrl) return empty("download_source_incomplete");
    let url: URL;
    try { url = new URL(settings.remoteSourceUrl); } catch { return empty("download_source_incomplete"); }
    if (!new Set(["http:", "https:"]).has(url.protocol) || !url.hostname || url.username || url.password || url.hash) {
      return empty("download_source_incomplete");
    }
    return { ...empty("ready"), url: settings.remoteSourceUrl };
  }

  const storage = env.APK_STORAGES?.[settings.resourceSource];
  if (!storage) return empty(settings.resourceSource === "local_file" && env.runtimePlatform === "worker"
    ? "apk_local_file_not_supported" : "managed_storage_not_configured");
  const expectedKey = versionedApkPath(settings.latestAppVersion);
  if (settings.managedResourceKey !== expectedKey) return empty("managed_resource_unavailable");
  let object: StoredApkObject | null;
  try { object = managedObject === undefined ? await storage.statObject(expectedKey, true) : managedObject; } catch {
    return empty("managed_storage_unavailable");
  }
  if (!object) return empty("managed_resource_unavailable");
  if (object.backend !== settings.resourceSource || object.key !== expectedKey ||
      (settings.managedResourceIdentity && object.identity !== settings.managedResourceIdentity)) {
    return empty("managed_publication_integrity_failed");
  }
  const certificate = configuredCertificate(env.APK_SIGNING_CERT_SHA256);
  const validated = currentEvidence(object, certificate, settings.latestAppVersion)?.result;
  const trusted = allowPublicationRepair
    ? Boolean(validated && validated.sha256 === settings.managedSha256)
    : isPublishedObjectTrusted(object, certificate, settings.latestAppVersion, settings.managedSha256);
  if (!trusted || !validated) return empty("managed_publication_integrity_failed");
  const publicBaseUrl = normalizePublicBaseUrl((settings.resourceSource === "r2"
    ? env.R2_PUBLIC_BASE_URL : env.APK_PUBLIC_BASE_URL) || "");
  if (!publicBaseUrl) return empty("managed_public_url_not_configured");
  return {
    url: `${publicBaseUrl}/${expectedKey}`,
    status: "ready",
    resourceSource: settings.resourceSource,
    resourceIdentity: object.identity,
    resourceSha256: validated.sha256,
    sourceEtag: object.etag,
    sourceSize: object.size,
    object,
  };
}

export async function resolveDistributionUrl(
  settings: AppUpdateSettings,
  env: Env,
  managedObject?: StoredApkObject | null,
  allowPublicationRepair = false,
) {
  const source = await resolveSourceUrl(settings, env, managedObject, allowPublicationRepair);
  if (!source.url) return { url: "", status: source.status, source };
  if (settings.distributionStrategy === "direct") return { url: source.url, status: "ready", source };
  const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
  if (!publicBaseUrl) return { url: "", status: "worker_public_url_not_configured", source };
  if (env.runtimePlatform !== "worker") {
    const adminUrl = workerAdminUrl(env);
    if (!adminUrl || !env.DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN?.trim()) {
      return { url: "", status: "worker_connection_not_configured", source };
    }
    const expectedKey = await createDownloadSyncKey(settings, publicBaseUrl, adminUrl, source);
    if (!settings.cdnProxySyncKey || settings.cdnProxySyncKey !== expectedKey) {
      return { url: "", status: "worker_sync_required", source };
    }
  }
  const resourceId = await createDownloadResourceId(settings, source);
  return {
    url: `${publicBaseUrl}/download/v${settings.latestAppVersion}/${resourceId}/${APK_FILENAME}`,
    status: "ready",
    source,
  };
}

export async function describeAppUpdatePublication(
  settings: AppUpdateSettings, env: Env, managedObject?: StoredApkObject | null, allowPublicationRepair = false,
) {
  const resolution = await resolveDistributionUrl(settings, env, managedObject, allowPublicationRepair);
  return {
    latestAppVersion: settings.latestAppVersion,
    resourceSource: settings.resourceSource,
    distributionStrategy: settings.distributionStrategy,
    appDownloadUrl: resolution.url,
    cdnProxyStatus: resolution.status,
    migrationStatus: settings.migrationStatus,
    managedResourceKey: settings.managedResourceKey,
    managedResourceIdentity: settings.managedResourceIdentity,
    managedSha256: settings.managedSha256,
  };
}

function emptySource(resourceSource: ResourceSource | null): SourceUrlResolution {
  return { url: "", status: "", resourceSource, resourceIdentity: "", resourceSha256: "", sourceEtag: "", sourceSize: 0, object: null };
}

async function sha256(value: string) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
}
