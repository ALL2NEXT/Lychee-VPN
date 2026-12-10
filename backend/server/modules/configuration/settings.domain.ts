import { APP_DOWNLOAD_MODES, type AppDownloadMode, type AppUpdateSettings, type Settings, type SettingsPatch } from "./settings.types.ts";
import { cleanText, parseFlag, plainObject } from "../../shared/values.ts";
import { parsePublicHttpUrl } from "../../shared/public-http-url.ts";

const NUMERIC_SEMVER_PATTERN = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
const UPDATE_FIELDS = [
  "latestAppVersion", "downloadMode", "directUrl", "cdnSourceUrl", "r2BaseUrl", "localFileBaseUrl",
] as const;

export function normalizeSettings(value: unknown): Settings {
  const settings = plainObject(value) ? value : {};
  // 旧版状态没有注册控制字段，升级时采用新的邮箱绑定经验默认值。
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
    requireAdminRegistrationCode: parseFlag(
      settings.requireAdminRegistrationCode,
      false,
    ),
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
    field !== "appDownloadUrl" && (
      Object.hasOwn(value, field) ||
      (field === "registrationEnabled" && Object.hasOwn(value, "formalRegistrationEnabled"))
    ),
  ));
}

export function normalizeAppUpdateSettings(value: unknown): AppUpdateSettings {
  const settings = plainObject(value) ? value : {};
  const latestAppVersion = normalizeLatestAppVersion(settings.latestAppVersion);
  const downloadMode = normalizeDownloadMode(settings.downloadMode);
  const directUrl = normalizeHttpUrl(settings.directUrl, "invalid_app_download_url");
  const cdnSourceUrl = normalizePublicSourceUrl(settings.cdnSourceUrl);
  const r2BaseUrl = normalizeBaseUrl(settings.r2BaseUrl, "invalid_r2_base_url");
  const localFileBaseUrl = normalizeBaseUrl(settings.localFileBaseUrl, "invalid_local_file_base_url");
  if (r2BaseUrl) {
    const hostname = new URL(r2BaseUrl).hostname.toLowerCase().replace(/\.$/, "");
    if (hostname === "r2.dev" || hostname.endsWith(".r2.dev")) throw new Error("invalid_r2_base_url");
  }

  if (latestAppVersion) {
    const requiredValue = {
      direct_url: directUrl,
      cdn_proxy_url: cdnSourceUrl,
      r2: r2BaseUrl,
      local_file: localFileBaseUrl,
    }[downloadMode];
    if (!requiredValue) throw new Error("incomplete_app_update_config");
  }

  return { latestAppVersion, downloadMode, directUrl, cdnSourceUrl, r2BaseUrl, localFileBaseUrl };
}

export function normalizeCdnProxySyncSettings(value: unknown): AppUpdateSettings {
  if (!plainObject(value) || !UPDATE_FIELDS.every((field) => Object.hasOwn(value, field))) {
    throw new Error("incomplete_app_update_config");
  }
  return normalizeAppUpdateSettings(value);
}

export function normalizeDownloadMode(value: unknown): AppDownloadMode {
  const mode = cleanText(value) || "direct_url";
  if (!(APP_DOWNLOAD_MODES as readonly string[]).includes(mode)) throw new Error("invalid_download_mode");
  return mode as AppDownloadMode;
}

function normalizeHttpUrl(value: unknown, errorCode: string) {
  const raw = cleanText(value);
  if (!raw) return "";
  if (raw.length > 4096) throw new Error(errorCode);
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error(errorCode);
  }
  if (!new Set(["http:", "https:"]).has(url.protocol) || !url.hostname || url.username || url.password) {
    throw new Error(errorCode);
  }
  return raw;
}

function normalizePublicSourceUrl(value: unknown) {
  const raw = cleanText(value);
  if (!raw) return "";
  const url = parsePublicHttpUrl(raw, "invalid_cdn_source_url");
  if (url.hash) throw new Error("invalid_cdn_source_url");
  return raw;
}

function normalizeBaseUrl(value: unknown, errorCode: string) {
  const raw = cleanText(value);
  if (!raw) return "";
  if (raw.length > 2048) throw new Error(errorCode);
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error(errorCode);
  }
  if (!new Set(["http:", "https:"]).has(url.protocol) || !url.hostname || url.username || url.password || url.search || url.hash) {
    throw new Error(errorCode);
  }
  return url.toString().replace(/\/+$/, "");
}

export { parsePublicHttpUrl } from "../../shared/public-http-url.ts";

export function normalizeLatestAppVersion(value: unknown) {
  const version = cleanText(value);
  if (!version) return "";
  if (!NUMERIC_SEMVER_PATTERN.test(version)) throw new Error("invalid_latest_app_version");
  return version;
}
