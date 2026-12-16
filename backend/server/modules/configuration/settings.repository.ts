import type { Env } from "../../infrastructure/runtime/env.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { describeAppUpdatePublication, resolveDistributionUrl } from "./download-link.ts";
import type { AppUpdateSettings, DownloadProxyAuthorization, Settings, SettingsPatch } from "./settings.types.ts";

type RegistrationPolicy = Pick<Settings, "registrationEnabled" | "requireAdminRegistrationCode">;
type UpdateRow = AppUpdateSettings & {
  cdnProxySyncKey: string;
  pendingSyncKey: string;
  updatedAt: string;
};
type RegistrationRow = { [Field in keyof RegistrationPolicy]: number };
type SettingsRow = Omit<Settings, "appDownloadUrl" | keyof RegistrationRow> & RegistrationRow & {
  cdnProxySyncKey: string;
  updatedAt: string;
};
const registrationColumns = `registration_enabled AS registrationEnabled,
  require_admin_registration_code AS requireAdminRegistrationCode`;
const updateColumns = `latest_app_version AS latestAppVersion, resource_source AS resourceSource,
  distribution_strategy AS distributionStrategy, remote_source_url AS remoteSourceUrl,
  remote_app_version AS remoteAppVersion, managed_resource_key AS managedResourceKey,
  managed_object_identity AS managedResourceIdentity, managed_sha256 AS managedSha256,
  migration_status AS migrationStatus, migration_fallback_url AS migrationFallbackUrl,
  migration_legacy_json AS migrationLegacyJson, cdn_proxy_sync_key AS cdnProxySyncKey`;
const updateFields = ["latestAppVersion", "resourceSource", "distributionStrategy", "remoteSourceUrl"] as const;

function registrationFlags(row: RegistrationRow) {
  return {
    registrationEnabled: row.registrationEnabled === 1,
    requireAdminRegistrationCode: row.requireAdminRegistrationCode === 1,
  };
}

export async function readRegistrationPolicy(env: Env): Promise<RegistrationPolicy> {
  const row = await usersDb(env).prepare(
    `SELECT ${registrationColumns} FROM app_settings_mb WHERE id = 1`,
  ).first<RegistrationRow>();
  if (!row) throw new Error("app_settings_mb_missing");
  return registrationFlags(row);
}

export async function readAppUpdateRecord(env: Env): Promise<UpdateRow> {
  const row = await usersDb(env).prepare(
    `SELECT ${updateColumns}, cdn_proxy_pending_sync_key AS pendingSyncKey, updated_at AS updatedAt
       FROM app_update_settings WHERE id = 1`,
  ).first<UpdateRow>();
  if (!row) throw new Error("app_update_settings_missing");
  return { ...row, cdnProxySyncKey: row.cdnProxySyncKey || "", pendingSyncKey: row.pendingSyncKey || "" };
}

export async function readAppUpdateSettings(env: Env) {
  const row = await readAppUpdateRecord(env);
  const resolution = await resolveDistributionUrl(row, env);
  return { latestAppVersion: resolution.url ? row.latestAppVersion : "", appDownloadUrl: resolution.url };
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
        COALESCE(strftime('%Y-%m-%dT%H:%M:%fZ',NULLIF(MAX(display.display_updated_at,
          COALESCE(ROUND((julianday(updates.updated_at)-2440587.5)*86400000),0), display.registration_updated_at),0)/1000.0,
          'unixepoch'),'') AS updatedAt
     FROM app_settings_mb display
     JOIN app_update_settings updates USING (id)
     WHERE display.id = 1`,
  ).first<SettingsRow>();
  if (!row) throw new Error("app_settings_missing");

  const { updatedAt, cdnProxySyncKey, ...settings } = row;
  const resolution = await resolveDistributionUrl({ ...settings, cdnProxySyncKey }, env);
  return {
    settings: {
      ...settings,
      appDownloadUrl: resolution.url,
      cdnProxyStatus: resolution.status,
      storageAvailability: storageAvailability(env),
      ...registrationFlags(row),
    },
    updatedAt,
  };
}

function storageAvailability(env: Env) {
  const status = (source: "r2" | "local_file") => {
    if (env.APK_STORAGES?.[source]) return { status: "connected" as const, message: "" };
    if (source === "local_file" && env.runtimePlatform === "worker" ||
        source === "r2" && env.runtimePlatform === "worker" && !env.APK_BUCKET) {
      return { status: "unsupported" as const, message: source === "local_file" ? "apk_local_file_not_supported" : "apk_storage_not_configured" };
    }
    if (source === "r2" && env.runtimePlatform === "linux" &&
        ![env.R2_ACCOUNT_ID, env.R2_BUCKET, env.R2_ACCESS_KEY_ID, env.R2_SECRET_ACCESS_KEY].every((value) => value?.trim())) {
      return { status: "unconfigured" as const, message: "apk_r2_s3_not_configured" };
    }
    return { status: "unconfigured" as const, message: "apk_storage_not_configured" };
  };
  return { r2: status("r2"), local_file: status("local_file") };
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
  display: {
    websiteUrl: "website_url", feedbackEmail: "feedback_email", feedbackUrl: "feedback_url",
    githubUrl: "github_url", telegramUrl: "telegram_url",
  },
  registration: {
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
  if (hasUpdateField && settings.resourceSource !== "remote_url") throw new Error("managed_release_required");

  const db = usersDb(env);
  if (hasUpdateField) {
    const guard = release ? lockOwned : `${lockAvailable} AND cdn_proxy_pending_sync_key = ''`;
    const ownership = release ? [release.lockToken, Date.now()] : [Date.now()];
    const result = await db.prepare(
      `UPDATE app_update_settings
          SET latest_app_version = ?, resource_source = 'remote_url', distribution_strategy = ?,
              remote_app_version = ?, remote_source_url = ?, cdn_proxy_sync_key = ?, cdn_proxy_pending_sync_key = '',
              managed_resource_key = '', managed_object_identity = '', managed_sha256 = '',
              migration_status = '', migration_fallback_url = '', migration_legacy_json = '', updated_at = ?
        WHERE id = 1 AND ${guard}`,
    ).bind(settings.latestAppVersion, settings.distributionStrategy, settings.latestAppVersion,
      settings.remoteSourceUrl, release?.proxySyncKey || "", timestamp, ...ownership).run();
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
      `UPDATE app_settings_mb SET ${assignments.join(", ")}, ${table}_updated_at = ?
       WHERE id = 1 AND (${fields.map(([, column]) => `${column} IS NOT ?`).join(" OR ")})`,
    ).bind(...values, Date.parse(timestamp), ...values)];
  });
  if (statements.length) await db.batch(statements);
}

/** One-time offline cutover only; regular admin writes cannot publish a managed release. */
export async function importMigratedAppSettings(env: Env, settings: Settings, timestamp = beijingTimestamp()) {
  const baseSettings = Object.fromEntries(Object.entries(settings).filter(([field]) =>
    !new Set([
      "latestAppVersion", "resourceSource", "distributionStrategy", "remoteSourceUrl", "remoteAppVersion",
      "managedResourceKey", "managedResourceIdentity", "managedSha256", "migrationStatus",
      "migrationFallbackUrl", "migrationLegacyJson", "appDownloadUrl",
    ]).has(field),
  )) as SettingsPatch;
  await writeAppSettings(env, baseSettings, timestamp);
  const result = await usersDb(env).prepare(
    `UPDATE app_update_settings
        SET latest_app_version = ?, resource_source = ?, distribution_strategy = ?, remote_app_version = ?,
            remote_source_url = ?, managed_resource_key = ?, managed_object_identity = ?, managed_sha256 = ?,
            migration_status = ?, migration_fallback_url = ?, migration_legacy_json = ?,
            cdn_proxy_sync_key = '', cdn_proxy_pending_sync_key = '', updated_at = ?
      WHERE id = 1 AND ${lockAvailable}`,
  ).bind(settings.latestAppVersion, settings.resourceSource, settings.distributionStrategy,
    settings.remoteAppVersion, settings.remoteSourceUrl, settings.managedResourceKey,
    settings.managedResourceIdentity, settings.managedSha256, settings.migrationStatus,
    settings.migrationFallbackUrl, settings.migrationLegacyJson, timestamp, Date.now()).run();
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

export async function publishAppRelease(
  env: Env,
  source: "r2" | "local_file",
  strategy: "direct" | "cdn_proxy",
  version: string,
  resourceKey: string,
  objectIdentity: string,
  sha256: string,
  lockToken: string,
  proxySyncKey: string,
) {
  const result = await usersDb(env).prepare(
    `UPDATE app_update_settings
        SET latest_app_version = ?, resource_source = ?, distribution_strategy = ?,
            managed_resource_key = ?, managed_object_identity = ?, managed_sha256 = ?,
            cdn_proxy_sync_key = ?, cdn_proxy_pending_sync_key = '', migration_status = '',
            migration_fallback_url = '', migration_legacy_json = '', updated_at = ?
      WHERE id = 1 AND ${lockOwned}`,
  ).bind(version, source, strategy, resourceKey, objectIdentity, sha256, proxySyncKey, beijingTimestamp(),
    lockToken, Date.now()).run();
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
    `SELECT enabled, latest_app_version AS latestAppVersion, remote_source_url AS sourceUrl,
        resource_source AS resourceSource, resource_id AS resourceId, resource_identity AS resourceIdentity,
        resource_sha256 AS resourceSha256, source_etag AS sourceEtag,
        source_last_modified AS sourceLastModified, source_size AS sourceSize,
        sync_key AS syncKey
       FROM download_proxy_authorizations WHERE id = 1`,
  ).first<DownloadProxyAuthorization & { enabled: number | boolean; resourceSha256: string; sourceSize: number | string }>();
  if (!row) throw new Error("download_proxy_authorization_missing");
  return { ...row, enabled: row.enabled === true || Number(row.enabled) === 1, sourceSize: Number(row.sourceSize) || 0 };
}

export async function writeDownloadProxyAuthorization(
  env: Env,
  update: DownloadProxyAuthorization & { resourceSha256?: string },
  expectedSyncKey: string,
) {
  const current = await readDownloadProxyAuthorization(env);
  if (current.syncKey === update.syncKey) return;
  const result = await usersDb(env).prepare(
    `UPDATE download_proxy_authorizations
        SET enabled = ?, latest_app_version = ?, remote_source_url = ?, resource_source = ?,
            resource_id = ?, resource_identity = ?, resource_sha256 = ?, source_etag = ?, source_last_modified = ?, source_size = ?,
            sync_key = ?, updated_at = ?
      WHERE id = 1 AND sync_key = ?`,
  ).bind(Number(update.enabled), update.latestAppVersion, update.sourceUrl, update.resourceSource || "remote_url",
    update.resourceId, update.resourceIdentity, update.resourceSha256 || "", update.sourceEtag,
    update.sourceLastModified, update.sourceSize, update.syncKey, beijingTimestamp(), expectedSyncKey).run();
  if ((result.meta?.changes || 0) !== 1) throw new Error("download_proxy_sync_conflict");
}
