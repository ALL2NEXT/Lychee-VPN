import type { Settings } from "./settings.types.ts";
import { cleanText, parseFlag, plainObject } from "../../shared/values.ts";
import { normalizeMinimumAppVersion } from "../../shared/app-version.ts";

const NUMERIC_SEMVER_PATTERN = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;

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

export function normalizeSettingsPatch(value: unknown): Partial<Settings> {
  if (!plainObject(value)) throw new Error("invalid_app_settings");
  const settings = normalizeSettings(value);
  if (Object.hasOwn(value, "latestAppVersion") !== Object.hasOwn(value, "appDownloadUrl")) {
    throw new Error("incomplete_app_update_config");
  }
  return Object.fromEntries(Object.entries(settings).filter(([field]) =>
    Object.hasOwn(value, field) ||
    (field === "registrationEnabled" && Object.hasOwn(value, "formalRegistrationEnabled")),
  ));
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
    if (NUMERIC_SEMVER_PATTERN.test(version)) return version;
    throw new Error("invalid_latest_app_version");
  } catch {
    throw new Error("invalid_latest_app_version");
  }
}
