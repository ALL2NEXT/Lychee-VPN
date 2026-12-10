import type { Env } from "../../infrastructure/runtime/env.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { createDownloadSyncKey, resolveFinalDownloadUrl, versionedApkPath } from "./download-link.ts";
import type { AppUpdateSettings, Settings, SettingsPatch } from "./settings.types.ts";

type RegistrationPolicy = Pick<Settings, "registrationEnabled" | "requireAdminRegistrationCode">;
type UpdateRow = AppUpdateSettings & { cdnProxySyncKey: string; updatedAt: string };
type RegistrationRow = { [Field in keyof RegistrationPolicy]: number };
type SettingsRow = Omit<Settings, "appDownloadUrl" | keyof RegistrationRow> & RegistrationRow & {
  cdnProxySyncKey: string;
  updatedAt: string;
};

const registrationColumns = `registration_enabled AS registrationEnabled,
  require_admin_registration_code AS requireAdminRegistrationCode`;
const updateColumns = `latest_app_version AS latestAppVersion, download_mode AS downloadMode,
  direct_url AS directUrl, cdn_source_url AS cdnSourceUrl, r2_base_url AS r2BaseUrl,
  local_file_base_url AS localFileBaseUrl, cdn_proxy_sync_key AS cdnProxySyncKey`;
const updateFields = [
  "latestAppVersion", "downloadMode", "directUrl", "cdnSourceUrl", "r2BaseUrl", "localFileBaseUrl",
] as const;

function registrationFlags(row: RegistrationRow) {
  return {
    registrationEnabled: row.registrationEnabled === 1,
    requireAdminRegistrationCode: row.requireAdminRegistrationCode === 1,
  };
}

export async function readRegistrationPolicy(env: Env): Promise<RegistrationPolicy> {
  const row = await usersDb(env).prepare(
    `SELECT ${registrationColumns} FROM registration_settings WHERE id = 1`,
  ).first<RegistrationRow>();
  if (!row) throw new Error("registration_settings_missing");
  return registrationFlags(row);
}

export async function readAppUpdateRecord(env: Env): Promise<UpdateRow> {
  const row = await usersDb(env).prepare(
    `SELECT ${updateColumns}, updated_at AS updatedAt FROM app_update_settings WHERE id = 1`,
  ).first<UpdateRow>();
  if (!row) throw new Error("app_update_settings_missing");
  return row;
}

export async function readAppUpdateSettings(env: Env) {
  const row = await readAppUpdateRecord(env);
  const { url } = await resolveFinalDownloadUrl(row, env, row.cdnProxySyncKey);
  return {
    latestAppVersion: url ? row.latestAppVersion : "",
    appDownloadUrl: url,
  };
}

export async function readAdminAppSettingsRecord(env: Env) {
  const row = await usersDb(env).prepare(
    `SELECT website_url AS websiteUrl, feedback_email AS feedbackEmail, feedback_url AS feedbackUrl,
        github_url AS githubUrl, telegram_url AS telegramUrl, ${updateColumns}, ${registrationColumns},
        MAX(display.updated_at, updates.updated_at, registration.updated_at) AS updatedAt
     FROM app_display_settings display
     JOIN app_update_settings updates USING (id)
     JOIN registration_settings registration USING (id)
     WHERE display.id = 1`,
  ).first<SettingsRow>();
  if (!row) throw new Error("app_settings_missing");

  const { updatedAt, cdnProxySyncKey, ...settings } = row;
  const updateSettings: AppUpdateSettings = {
    latestAppVersion: settings.latestAppVersion,
    downloadMode: settings.downloadMode,
    directUrl: settings.directUrl,
    cdnSourceUrl: settings.cdnSourceUrl,
    r2BaseUrl: settings.r2BaseUrl,
    localFileBaseUrl: settings.localFileBaseUrl,
  };
  const resolution = await resolveFinalDownloadUrl(updateSettings, env, cdnProxySyncKey);
  return {
    settings: {
      ...settings,
      appDownloadUrl: resolution.url,
      r2ObjectPath: settings.latestAppVersion ? versionedApkPath(settings.latestAppVersion) : "",
      localFilePath: settings.latestAppVersion ? versionedApkPath(settings.latestAppVersion) : "",
      cdnProxyStatus: resolution.status,
      ...registrationFlags(row),
    },
    updatedAt,
  };
}

export async function readClientAppSettingsRecord(env: Env) {
  const { settings, updatedAt } = await readAdminAppSettingsRecord(env);
  return {
    settings: {
      websiteUrl: settings.websiteUrl,
      feedbackEmail: settings.feedbackEmail,
      feedbackUrl: settings.feedbackUrl,
      githubUrl: settings.githubUrl,
      telegramUrl: settings.telegramUrl,
      latestAppVersion: settings.appDownloadUrl ? settings.latestAppVersion : "",
      appDownloadUrl: settings.appDownloadUrl,
      registrationEnabled: settings.registrationEnabled,
      requireAdminRegistrationCode: settings.requireAdminRegistrationCode,
    },
    updatedAt,
  };
}

/** Kept as the client-safe settings reader for existing internal callers. */
export const readAppSettingsRecord = readClientAppSettingsRecord;

const configurationFields = {
  app_display_settings: {
    websiteUrl: "website_url", feedbackEmail: "feedback_email", feedbackUrl: "feedback_url",
    githubUrl: "github_url", telegramUrl: "telegram_url",
  },
  app_update_settings: {
    latestAppVersion: "latest_app_version", downloadMode: "download_mode", directUrl: "direct_url",
    cdnSourceUrl: "cdn_source_url", r2BaseUrl: "r2_base_url", localFileBaseUrl: "local_file_base_url",
  },
  registration_settings: {
    registrationEnabled: "registration_enabled", requireAdminRegistrationCode: "require_admin_registration_code",
  },
} satisfies Record<string, Partial<Record<keyof SettingsPatch, string>>>;

export async function writeAppSettings(env: Env, settings: SettingsPatch, timestamp = beijingTimestamp()) {
  const hasUpdateField = updateFields.some((field) => settings[field] !== undefined);
  if (hasUpdateField && !updateFields.every((field) => settings[field] !== undefined)) {
    throw new Error("incomplete_app_update_config");
  }

  const db = usersDb(env);
  const statements = Object.entries(configurationFields).flatMap(([table, columns]) => {
    const fields = (Object.entries(columns) as [keyof SettingsPatch, string][])
      .filter(([field]) => settings[field] !== undefined);
    if (!fields.length) return [];
    const values = fields.map(([field]) => {
      const value = settings[field];
      return typeof value === "boolean" ? Number(value) : value;
    });
    const isUpdateSettings = table === "app_update_settings";
    const assignments = fields.map(([, column]) => `${column} = ?`);
    if (isUpdateSettings) assignments.push("cdn_proxy_sync_key = ''");
    return [db.prepare(
      `UPDATE ${table} SET ${assignments.join(", ")}, updated_at = ?
       WHERE id = 1 AND (${fields.map(([, column]) => `${column} IS NOT ?`).join(" OR ")})`,
    ).bind(...values, timestamp, ...values)];
  });
  if (statements.length) await db.batch(statements);
}

export async function markAppUpdateWorkerSynchronized(env: Env, syncKey: string) {
  await usersDb(env).prepare(
    "UPDATE app_update_settings SET cdn_proxy_sync_key = ? WHERE id = 1",
  ).bind(syncKey).run();
}

export async function readAppSettingsSyncKey(env: Env) {
  return (await readAppUpdateRecord(env)).cdnProxySyncKey;
}
