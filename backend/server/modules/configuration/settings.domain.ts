import type { Settings } from "./settings.types.ts";
import { cleanText, parseFlag, plainObject } from "../../shared/values.ts";
import { normalizeMinimumAppVersion } from "../../shared/app-version.ts";

const LEGACY_APP_UPDATE_VERSION_ALIAS = "27.0.0";
const NUMERIC_SEMVER_PATTERN = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
const LEGACY_CALVER_PATTERN = /^26\.12\.(?:0|[1-9]\d*)$/;

export function normalizeSettings(value: unknown): Settings {
  const settings = plainObject(value) ? value : {};
  // 旧版状态没有注册控制字段，升级时采用新的邮箱绑定经验默认值。
  const latestAppVersion = normalizeLatestAppVersion(settings.latestAppVersion);
  const appDownloadUrl = normalizeAppDownloadUrl(settings.appDownloadUrl);
  if (Boolean(latestAppVersion) !== Boolean(appDownloadUrl)) {
    throw new Error("incomplete_app_update_config");
  }
  return {
    websiteUrl: cleanText(settings.websiteUrl),
    feedbackEmail: cleanText(settings.feedbackEmail),
    feedbackUrl: cleanText(settings.feedbackUrl),
    githubUrl: cleanText(settings.githubUrl),
    telegramUrl: cleanText(settings.telegramUrl),
    latestAppVersion,
    appDownloadUrl,
    registrationEnabled: parseFlag(
      settings.registrationEnabled ?? settings.formalRegistrationEnabled,
      true,
    ),
    requireAdminRegistrationCode: parseFlag(
      settings.requireAdminRegistrationCode,
      false,
    ),
  };
}

function normalizeAppDownloadUrl(value: unknown) {
  const raw = cleanText(value);
  if (!raw) return "";
  if (raw.length > 2048) throw new Error("invalid_app_download_url");
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error("invalid_app_download_url");
  }
  if (!new Set(["http:", "https:"]).has(url.protocol) || !url.hostname || url.username || url.password) {
    throw new Error("invalid_app_download_url");
  }
  return url.toString();
}

function normalizeLatestAppVersion(value: unknown) {
  try {
    const version = normalizeMinimumAppVersion(value);
    if (!version) return "";
    if (NUMERIC_SEMVER_PATTERN.test(version) || LEGACY_CALVER_PATTERN.test(version)) return version;
    throw new Error("invalid_latest_app_version");
  } catch {
    throw new Error("invalid_latest_app_version");
  }
}

export function publicClientSettings(settings: Settings) {
  return normalizeSettings(settings);
}

export function publicAppUpdate(settings: Settings, versionAwareClient = false) {
  const isSemVer = NUMERIC_SEMVER_PATTERN.test(settings.latestAppVersion) &&
    !LEGACY_CALVER_PATTERN.test(settings.latestAppVersion);
  return {
    latestAppVersion: !versionAwareClient && isSemVer
      ? LEGACY_APP_UPDATE_VERSION_ALIAS
      : settings.latestAppVersion,
    appDownloadUrl: settings.appDownloadUrl,
  };
}
