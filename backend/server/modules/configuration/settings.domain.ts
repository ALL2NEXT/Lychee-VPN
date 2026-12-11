import { RESOURCE_MODES, type AppUpdateSettings, type ResourceMode, type Settings, type SettingsPatch } from "./settings.types.ts";
import { cleanText, parseFlag, plainObject } from "../../shared/values.ts";
import { parsePublicHttpUrl } from "../../shared/public-http-url.ts";

const NUMERIC_SEMVER_PATTERN = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
export const UPDATE_FIELDS = ["latestAppVersion", "resourceMode", "remoteSourceUrl", "cdnEnabled"] as const;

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
    registrationEnabled: parseFlag(
      settings.registrationEnabled ?? settings.formalRegistrationEnabled,
      true,
    ),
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
  return Object.fromEntries(Object.entries(settings).filter(([field]) =>
    field !== "appDownloadUrl" && !new Set(["migrationStatus", "migrationFallbackUrl", "migrationLegacyJson", "managedSha256", "managedResourceKey"]).has(field) && (
      Object.hasOwn(value, field) ||
      (field === "registrationEnabled" && Object.hasOwn(value, "formalRegistrationEnabled"))
    ),
  ));
}

export function normalizeAppUpdateSettings(value: unknown): AppUpdateSettings {
  const settings = plainObject(value) ? value : {};
  const latestAppVersion = normalizeLatestAppVersion(settings.latestAppVersion);
  const resourceMode = normalizeResourceMode(settings.resourceMode);
  const cdnEnabled = parseFlag(settings.cdnEnabled, false);
  const remoteSourceUrl = normalizeRemoteSourceUrl(settings.remoteSourceUrl, cdnEnabled);
  if (resourceMode === "remote" && latestAppVersion && !remoteSourceUrl) {
    throw new Error("incomplete_app_update_config");
  }
  return {
    latestAppVersion,
    resourceMode,
    remoteSourceUrl,
    cdnEnabled,
    managedResourceKey: cleanText(settings.managedResourceKey),
    managedSha256: cleanText(settings.managedSha256),
    migrationStatus: cleanText(settings.migrationStatus),
    migrationFallbackUrl: cleanText(settings.migrationFallbackUrl),
    migrationLegacyJson: cleanText(settings.migrationLegacyJson),
    ...(typeof settings.cdnProxySyncKey === "string" ? { cdnProxySyncKey: settings.cdnProxySyncKey } : {}),
  };
}

export function normalizeCdnProxySyncSettings(value: unknown): AppUpdateSettings {
  if (!plainObject(value) || !["latestAppVersion", "resourceMode", "remoteSourceUrl", "cdnEnabled"].every((field) => Object.hasOwn(value, field))) {
    throw new Error("incomplete_app_update_config");
  }
  const settings = normalizeAppUpdateSettings(value);
  if (settings.resourceMode !== "remote" || !settings.cdnEnabled || !settings.remoteSourceUrl) {
    throw new Error("invalid_download_proxy_sync");
  }
  return settings;
}

export function normalizeResourceMode(value: unknown): ResourceMode {
  const mode = cleanText(value) || "remote";
  if (!(RESOURCE_MODES as readonly string[]).includes(mode)) throw new Error("invalid_resource_mode");
  return mode as ResourceMode;
}

function normalizeRemoteSourceUrl(value: unknown, cdnEnabled: boolean) {
  const raw = cleanText(value);
  if (!raw) return "";
  if (raw.length > 4096) throw new Error("invalid_remote_source_url");
  if (!cdnEnabled) {
    let url: URL;
    try { url = new URL(raw); } catch { throw new Error("invalid_remote_source_url"); }
    if (!new Set(["http:", "https:"]).has(url.protocol) || !url.hostname || url.username || url.password) {
      throw new Error("invalid_remote_source_url");
    }
    return raw;
  }
  const url = parsePublicHttpUrl(raw, "invalid_remote_source_url");
  if (url.hash) throw new Error("invalid_remote_source_url");
  return raw;
}

export { parsePublicHttpUrl } from "../../shared/public-http-url.ts";

export function normalizeLatestAppVersion(value: unknown) {
  const version = cleanText(value);
  if (!version) return "";
  if (!NUMERIC_SEMVER_PATTERN.test(version)) throw new Error("invalid_latest_app_version");
  return version;
}
