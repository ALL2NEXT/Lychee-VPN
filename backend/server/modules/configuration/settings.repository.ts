import type { Env } from "../../infrastructure/runtime/env.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { describeAppUpdatePublication, resolveFinalDownloadUrl } from "./download-link.ts";
import type { AppUpdateSettings, DownloadProxyAuthorization, Settings, SettingsPatch } from "./settings.types.ts";

type RegistrationPolicy = Pick<Settings, "registrationEnabled" | "requireAdminRegistrationCode">;
type UpdateRow = AppUpdateSettings & {
  remoteAppVersion: string;
  cdnProxySyncKey: string;
  pendingSyncKey: string;
  updatedAt: string;
};
type RegistrationRow = { [Field in keyof RegistrationPolicy]: number };
type SettingsRow = Omit<Settings, "appDownloadUrl" | keyof RegistrationRow> & RegistrationRow & {
  cdnProxySyncKey: string;
  remoteAppVersion: string;
  updatedAt: string;
};
const registrationColumns = `registration_enabled AS registrationEnabled,
  require_admin_registration_code AS requireAdminRegistrationCode`;
const updateColumns = `latest_app_version AS latestAppVersion, resource_mode AS resourceMode,
  remote_source_url AS remoteSourceUrl, remote_app_version AS remoteAppVersion, cdn_enabled AS cdnEnabled,
  managed_resource_key AS managedResourceKey, managed_sha256 AS managedSha256,
  migration_status AS migrationStatus, migration_fallback_url AS migrationFallbackUrl,
  migration_legacy_json AS migrationLegacyJson, cdn_proxy_sync_key AS cdnProxySyncKey`;
const updateFields = ["latestAppVersion", "resourceMode", "remoteSourceUrl", "cdnEnabled"] as const;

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
    `SELECT ${updateColumns}, cdn_proxy_pending_sync_key AS pendingSyncKey, updated_at AS updatedAt
       FROM app_update_settings WHERE id = 1`,
  ).first<UpdateRow>();
  if (!row) throw new Error("app_update_settings_missing");
  return { ...row, cdnEnabled: row.cdnEnabled === true || Number(row.cdnEnabled) === 1 };
}

export async function readAppUpdateSettings(env: Env) {
  const row = await readAppUpdateRecord(env);
  const resolution = await resolveFinalDownloadUrl(row, env);
  return {
    latestAppVersion: resolution.url ? row.latestAppVersion : "",
    appDownloadUrl: resolution.url,
  };
}

export async function readAdminAppUpdateSettings(env: Env) {
  const row = await readAppUpdateRecord(env);
  return {
    settings: {
      ...await describeAppUpdatePublication(row, env),
      remoteAppVersion: row.remoteAppVersion,
      remoteSourceUrl: row.remoteSourceUrl,
    },
    updatedAt: row.updatedAt,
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
  settings.cdnEnabled = settings.cdnEnabled === true || Number(settings.cdnEnabled) === 1;
  const resolution = await resolveFinalDownloadUrl({ ...settings, cdnProxySyncKey }, env);
  const storageBackend = env.runtimePlatform === "worker" ? "r2" : env.runtimePlatform === "linux" ? "filesystem" : "";
  const managedStorageStatus = env.runtimePlatform === "worker"
    ? env.APK_STORAGE && env.R2_PUBLIC_BASE_URL ? "configured" : "unconfigured"
    : env.runtimePlatform === "linux"
      ? env.APK_STORAGE_DIR && env.APK_PUBLIC_BASE_URL ? "configured" : "unconfigured"
      : "unconfigured";
  return {
    settings: {
      ...settings,
      appDownloadUrl: resolution.url,
      cdnProxyStatus: resolution.status,
      storageBackend,
      managedStorageStatus,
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
  registration_settings: {
    registrationEnabled: "registration_enabled", requireAdminRegistrationCode: "require_admin_registration_code",
  },
} satisfies Record<string, Partial<Record<keyof SettingsPatch, string>>>;

const lockAvailable = "(managed_operation_lock = '' OR managed_operation_expires_at <= ?)";
const lockOwned = "managed_operation_lock = ? AND managed_operation_expires_at > ?";
const leaseMs = 5 * 60 * 1000;

export async function writeAppSettings(
  env: Env,
  settings: SettingsPatch,
  timestamp = beijingTimestamp(),
  release?: { lockToken: string; proxySyncKey: string },
) {
  const hasUpdateField = updateFields.some((field) => settings[field] !== undefined);
  if (hasUpdateField && !updateFields.every((field) => settings[field] !== undefined)) {
    throw new Error("incomplete_app_update_config");
  }
  if (hasUpdateField && settings.resourceMode !== "remote") {
    throw new Error("managed_release_required");
  }

  const db = usersDb(env);
  if (hasUpdateField) {
    const guard = release ? lockOwned : `${lockAvailable} AND cdn_proxy_pending_sync_key = ''`;
    const ownership = release ? [release.lockToken, Date.now()] : [Date.now()];
    const result = await db.prepare(
      `UPDATE app_update_settings
          SET latest_app_version = ?, resource_mode = 'remote', remote_app_version = ?, remote_source_url = ?,
              cdn_enabled = ?, cdn_proxy_sync_key = ?, cdn_proxy_pending_sync_key = '', managed_resource_key = '',
              managed_sha256 = '', migration_status = '', migration_fallback_url = '', migration_legacy_json = '',
              updated_at = ?
        WHERE id = 1 AND ${guard}`,
    ).bind(settings.latestAppVersion, settings.latestAppVersion, settings.remoteSourceUrl, Number(settings.cdnEnabled),
      release?.proxySyncKey || "", timestamp, ...ownership).run();
    requireLockUpdate(result.meta?.changes);
  }
  const statements = Object.entries(configurationFields).flatMap(([table, columns]) => {
    const fields = (Object.entries(columns) as [keyof SettingsPatch, string][])
      .filter(([field]) => settings[field] !== undefined);
    if (!fields.length) return [];
    const values = fields.map(([field]) => {
      const value = settings[field];
      return typeof value === "boolean" ? Number(value) : value;
    });
    const assignments = fields.map(([, column]) => `${column} = ?`);
    return [db.prepare(
      `UPDATE ${table} SET ${assignments.join(", ")}, updated_at = ?
       WHERE id = 1 AND (${fields.map(([, column]) => `${column} IS NOT ?`).join(" OR ")})`,
    ).bind(...values, timestamp, ...values)];
  });
  if (statements.length) await db.batch(statements);
}

/** One-time offline cutover only; regular admin writes cannot publish a managed release. */
export async function importMigratedAppSettings(env: Env, settings: Settings, timestamp = beijingTimestamp()) {
  const baseSettings = Object.fromEntries(Object.entries(settings).filter(([field]) =>
    !new Set([
      "latestAppVersion", "resourceMode", "remoteSourceUrl", "cdnEnabled", "managedResourceKey",
      "managedSha256", "migrationStatus", "migrationFallbackUrl", "migrationLegacyJson", "appDownloadUrl",
    ]).has(field),
  )) as SettingsPatch;
  await writeAppSettings(env, baseSettings, timestamp);
  const result = await usersDb(env).prepare(
    `UPDATE app_update_settings
        SET latest_app_version = ?, resource_mode = ?, remote_app_version = ?, remote_source_url = ?, cdn_enabled = ?,
            managed_resource_key = ?, managed_sha256 = ?, migration_status = ?, migration_fallback_url = ?,
            migration_legacy_json = ?, cdn_proxy_sync_key = '', cdn_proxy_pending_sync_key = '', updated_at = ?
      WHERE id = 1 AND ${lockAvailable}`,
  ).bind(settings.latestAppVersion, settings.resourceMode, settings.resourceMode === "remote" ? settings.latestAppVersion : "",
    settings.remoteSourceUrl, Number(settings.cdnEnabled),
    settings.managedResourceKey, settings.managedSha256, settings.migrationStatus, settings.migrationFallbackUrl,
    settings.migrationLegacyJson, timestamp, Date.now()).run();
  requireLockUpdate(result.meta?.changes);
}

export async function acquireManagedOperationLock(env: Env, token: string) {
  const now = Date.now();
  const result = await usersDb(env).prepare(
    `UPDATE app_update_settings SET managed_operation_lock = ?,
        managed_operation_expires_at = ?
      WHERE id = 1 AND ${lockAvailable}`,
  ).bind(token, now + leaseMs, now).run();
  return (result.meta?.changes || 0) === 1;
}

function requireLockUpdate(changes: number | undefined) {
  if (changes !== 1) throw new Error("app_update_operation_in_progress");
}

export async function renewManagedOperationLock(env: Env, token: string) {
  const now = Date.now();
  const result = await usersDb(env).prepare(
    `UPDATE app_update_settings SET managed_operation_expires_at = ? WHERE id = 1 AND ${lockOwned}`,
  ).bind(now + leaseMs, token, now).run();
  requireLockUpdate(result.meta?.changes);
}

export async function releaseManagedOperationLock(env: Env, token: string) {
  await usersDb(env).prepare(
    `UPDATE app_update_settings SET managed_operation_lock = '', managed_operation_expires_at = 0
      WHERE id = 1 AND managed_operation_lock = ?`,
  ).bind(token).run();
}

export async function publishManagedAppRelease(
  env: Env,
  version: string,
  resourceKey: string,
  sha256: string,
  lockToken: string,
  proxySyncKey: string,
) {
  const result = await usersDb(env).prepare(
    `UPDATE app_update_settings
        SET latest_app_version = ?, resource_mode = 'managed',
            managed_resource_key = ?, managed_sha256 = ?, cdn_proxy_sync_key = ?, cdn_proxy_pending_sync_key = '',
            migration_status = '', migration_fallback_url = '', migration_legacy_json = '', updated_at = ?
      WHERE id = 1 AND ${lockOwned}`,
  ).bind(version, resourceKey, sha256, proxySyncKey, beijingTimestamp(), lockToken, Date.now()).run();
  requireLockUpdate(result.meta?.changes);
}

export async function recordWorkerSyncAttempt(env: Env, token: string, nextSyncKey: string) {
  const result = await usersDb(env).prepare(
    `UPDATE app_update_settings SET cdn_proxy_pending_sync_key = ? WHERE id = 1 AND ${lockOwned}`,
  ).bind(nextSyncKey, token, Date.now()).run();
  requireLockUpdate(result.meta?.changes);
}

export async function finishWorkerSyncRecovery(env: Env, token: string, syncKey: string) {
  const result = await usersDb(env).prepare(
    `UPDATE app_update_settings SET cdn_proxy_sync_key = ?, cdn_proxy_pending_sync_key = ''
       WHERE id = 1 AND ${lockOwned}`,
  ).bind(syncKey, token, Date.now()).run();
  requireLockUpdate(result.meta?.changes);
}

export async function readAppSettingsSyncKey(env: Env) {
  return (await readAppUpdateRecord(env)).cdnProxySyncKey || "";
}

export async function readDownloadProxyAuthorization(env: Env): Promise<DownloadProxyAuthorization> {
  const row = await usersDb(env).prepare(
    `SELECT enabled, latest_app_version AS latestAppVersion, remote_source_url AS remoteSourceUrl,
        resource_id AS resourceId, sync_key AS syncKey
       FROM download_proxy_authorizations WHERE id = 1`,
  ).first<DownloadProxyAuthorization & { enabled: number | boolean }>();
  if (!row) throw new Error("download_proxy_authorization_missing");
  return { ...row, enabled: row.enabled === true || Number(row.enabled) === 1 };
}

export async function writeDownloadProxyAuthorization(
  env: Env,
  update: DownloadProxyAuthorization,
  expectedSyncKey: string,
) {
  const current = await readDownloadProxyAuthorization(env);
  if (current.syncKey === update.syncKey) return;
  const result = await usersDb(env).prepare(
    `UPDATE download_proxy_authorizations
        SET enabled = ?, latest_app_version = ?, remote_source_url = ?, resource_id = ?, sync_key = ?, updated_at = ?
      WHERE id = 1 AND sync_key = ?`,
  ).bind(Number(update.enabled), update.latestAppVersion, update.remoteSourceUrl,
    update.resourceId, update.syncKey, beijingTimestamp(), expectedSyncKey).run();
  if ((result.meta?.changes || 0) !== 1) throw new Error("download_proxy_sync_conflict");
}
