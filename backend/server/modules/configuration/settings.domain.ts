import {
  RESOURCE_SOURCES,
  type AppUpdateSettings,
  type DistributionStrategy,
  type ResourceSource,
  type Settings,
  type SettingsPatch,
} from "./settings.types.ts";
import { cleanText, parseFlag, plainObject } from "../../shared/values.ts";
import { parsePublicHttpUrl } from "../../shared/public-http-url.ts";

const NUMERIC_SEMVER_PATTERN = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
export const UPDATE_FIELDS = ["resourceSource", "distributionStrategy", "latestAppVersion", "remoteSourceUrl"] as const;

export function normalizeSettings(value: unknown): Settings {
  const settings = plainObject(value) ? value : {};
  const update = normalizeAppUpdateSettings(settings);
  return {
    websiteUrl: cleanText(settings.websiteUrl),
    feedbackEmail: cleanText(settings.feedbackEmail),
    feedbackUrl: cleanText(settings.feedbackUrl),
    githubUrl: cleanText(settings.githubUrl),
    telegramUrl: cleanText(settings.telegramUrl),
    ...update,
    appDownloadUrl: "",
    registrationEnabled: parseFlag(settings.registrationEnabled ?? settings.formalRegistrationEnabled, true),
    requireAdminRegistrationCode: parseFlag(settings.requireAdminRegistrationCode, false),
  };
}

export function normalizeSettingsPatch(value: unknown): SettingsPatch {
  if (!plainObject(value)) throw new Error("invalid_app_settings");
  const settings = normalizeSettings(value);
  const hasUpdateField = UPDATE_FIELDS.some((field) => Object.hasOwn(value, field));
  if (hasUpdateField && !UPDATE_FIELDS.every((field) => Object.hasOwn(value, field))) {
    throw new Error("incomplete_app_update_config");
  }
  const excluded = new Set([
    "appDownloadUrl", "managedSha256", "managedResourceIdentity", "migrationStatus", "migrationFallbackUrl",
    "migrationLegacyJson",
  ]);
  return Object.fromEntries(Object.entries(settings).filter(([field]) =>
    !excluded.has(field) && (Object.hasOwn(value, field) ||
      (field === "registrationEnabled" && Object.hasOwn(value, "formalRegistrationEnabled"))),
  ));
}

export function normalizeAppUpdateSettings(value: unknown): AppUpdateSettings {
  const settings = plainObject(value) ? value : {};
  const resourceSource = normalizeResourceSource(settings.resourceSource, true);
  const distributionStrategy = normalizeDistributionStrategy(settings.distributionStrategy);
  const latestAppVersion = normalizeLatestAppVersion(settings.latestAppVersion);
  const remoteSourceUrl = normalizeRemoteSourceUrl(settings.remoteSourceUrl);
  if (resourceSource === "remote_url" && latestAppVersion && !remoteSourceUrl) {
    throw new Error("incomplete_app_update_config");
  }
  if (resourceSource === "remote_url" && distributionStrategy === "cdn_proxy" && remoteSourceUrl) {
    const url = parsePublicHttpUrl(remoteSourceUrl, "invalid_remote_source_url");
    if (url.hash) throw new Error("invalid_remote_source_url");
  }
  return {
    resourceSource,
    distributionStrategy,
    latestAppVersion,
    remoteSourceUrl,
    remoteAppVersion: normalizeLatestAppVersion(settings.remoteAppVersion),
    managedResourceKey: cleanText(settings.managedResourceKey),
    managedResourceIdentity: cleanText(settings.managedResourceIdentity),
    managedSha256: cleanText(settings.managedSha256),
    migrationStatus: cleanText(settings.migrationStatus),
    migrationFallbackUrl: cleanText(settings.migrationFallbackUrl),
    migrationLegacyJson: cleanText(settings.migrationLegacyJson),
    ...(typeof settings.cdnProxySyncKey === "string" ? { cdnProxySyncKey: settings.cdnProxySyncKey } : {}),
  };
}

export function normalizeResourceSource(value: unknown, allowUnresolved = false): ResourceSource | null {
  if (value == null || value === "") {
    if (allowUnresolved) return null;
    throw new Error("invalid_resource_source");
  }
  const source = cleanText(value);
  if (!(RESOURCE_SOURCES as readonly string[]).includes(source)) throw new Error("invalid_resource_source");
  return source as ResourceSource;
}

export function normalizeDistributionStrategy(value: unknown): DistributionStrategy {
  const strategy = cleanText(value) || "direct";
  if (strategy !== "direct" && strategy !== "cdn_proxy") throw new Error("invalid_distribution_strategy");
  return strategy;
}

export function normalizeCdnProxySyncSettings(value: unknown) {
  if (!plainObject(value) || !["latestAppVersion", "resourceSource", "sourceUrl", "resourceId", "resourceIdentity"]
    .every((field) => Object.hasOwn(value, field))) throw new Error("invalid_download_proxy_sync");
  const latestAppVersion = normalizeLatestAppVersion(value.latestAppVersion);
  const resourceSource = normalizeResourceSource(value.resourceSource);
  if (!latestAppVersion || !resourceSource) throw new Error("invalid_download_proxy_sync");
  const sourceUrl = cleanText(value.sourceUrl);
  const parsed = parsePublicHttpUrl(sourceUrl, "invalid_download_proxy_sync");
  if (parsed.hash) throw new Error("invalid_download_proxy_sync");
  return { latestAppVersion, resourceSource, sourceUrl: parsed.href, resourceId: cleanText(value.resourceId),
    resourceIdentity: cleanText(value.resourceIdentity) };
}

function normalizeRemoteSourceUrl(value: unknown) {
  const raw = cleanText(value);
  if (!raw) return "";
  if (raw.length > 4096) throw new Error("invalid_remote_source_url");
  let url: URL;
  try { url = new URL(raw); } catch { throw new Error("invalid_remote_source_url"); }
  if (!new Set(["http:", "https:"]).has(url.protocol) || !url.hostname || url.username || url.password) {
    throw new Error("invalid_remote_source_url");
  }
  return raw;
}

export { parsePublicHttpUrl } from "../../shared/public-http-url.ts";

export function normalizeLatestAppVersion(value: unknown) {
  const version = cleanText(value);
  if (!version) return "";
  if (!NUMERIC_SEMVER_PATTERN.test(version)) throw new Error("invalid_latest_app_version");
  return version;
}
