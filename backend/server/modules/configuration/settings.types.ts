export const APP_DOWNLOAD_MODES = [
  "direct_url",
  "cdn_proxy_url",
  "r2",
  "local_file",
] as const;

export type AppDownloadMode = typeof APP_DOWNLOAD_MODES[number];

export interface Settings {
  websiteUrl: string;
  feedbackEmail: string;
  feedbackUrl: string;
  githubUrl: string;
  telegramUrl: string;
  latestAppVersion: string;
  downloadMode: AppDownloadMode;
  directUrl: string;
  cdnSourceUrl: string;
  r2BaseUrl: string;
  localFileBaseUrl: string;
  /** Resolved for the client; never persisted in app_update_settings. */
  appDownloadUrl: string;
  registrationEnabled: boolean;
  requireAdminRegistrationCode: boolean;
}

export type AppUpdateSettings = Pick<Settings,
  "latestAppVersion" | "downloadMode" | "directUrl" | "cdnSourceUrl" | "r2BaseUrl" | "localFileBaseUrl"
>;

export type SettingsPatch = Partial<Omit<Settings, "appDownloadUrl">>;

export interface AdminSettings extends Settings {
  r2ObjectPath: string;
  localFilePath: string;
  cdnProxyStatus: string;
}
