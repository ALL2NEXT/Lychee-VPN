import type { Env } from "../../infrastructure/runtime/env.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import type { Settings } from "./settings.types.ts";

type RegistrationPolicy = Pick<Settings, "registrationEnabled" | "requireAdminRegistrationCode">;
type UpdateSettings = Pick<Settings, "latestAppVersion" | "appDownloadUrl">;
type RegistrationRow = { [Field in keyof RegistrationPolicy]: number };
type SettingsRow = Omit<Settings, keyof RegistrationRow> & RegistrationRow & { updatedAt: string };

const registrationColumns = `registration_enabled AS registrationEnabled,
  require_admin_registration_code AS requireAdminRegistrationCode`;
const updateColumns = "latest_app_version AS latestAppVersion, app_download_url AS appDownloadUrl";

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

export async function readAppUpdateSettings(env: Env): Promise<UpdateSettings> {
  const row = await usersDb(env).prepare(
    `SELECT ${updateColumns} FROM app_update_settings WHERE id = 1`,
  ).first<UpdateSettings>();
  if (!row) throw new Error("app_update_settings_missing");
  return row;
}

export async function readAppSettingsRecord(env: Env) {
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
  const { updatedAt, ...settings } = row;
  return { settings: { ...settings, ...registrationFlags(row) }, updatedAt };
}

const configurationFields = {
  app_display_settings: {
    websiteUrl: "website_url", feedbackEmail: "feedback_email", feedbackUrl: "feedback_url",
    githubUrl: "github_url", telegramUrl: "telegram_url",
  },
  app_update_settings: { latestAppVersion: "latest_app_version", appDownloadUrl: "app_download_url" },
  registration_settings: {
    registrationEnabled: "registration_enabled", requireAdminRegistrationCode: "require_admin_registration_code",
  },
} satisfies Record<string, Partial<Record<keyof Settings, string>>>;

export async function writeAppSettings(env: Env, settings: Partial<Settings>, timestamp = beijingTimestamp()) {
  if ((settings.latestAppVersion === undefined) !== (settings.appDownloadUrl === undefined)) {
    throw new Error("incomplete_app_update_config");
  }
  const db = usersDb(env);
  const statements = Object.entries(configurationFields).flatMap(([table, columns]) => {
    const fields = (Object.entries(columns) as [keyof Settings, string][])
      .filter(([field]) => settings[field] !== undefined);
    if (!fields.length) return [];
    const values = fields.map(([field]) => {
      const value = settings[field];
      return typeof value === "boolean" ? Number(value) : value;
    });
    return [db.prepare(
      `UPDATE ${table} SET ${fields.map(([, column]) => `${column} = ?`).join(", ")}, updated_at = ?
       WHERE id = 1 AND (${fields.map(([, column]) => `${column} IS NOT ?`).join(" OR ")})`,
    ).bind(...values, timestamp, ...values)];
  });
  if (statements.length) await db.batch(statements);
}
