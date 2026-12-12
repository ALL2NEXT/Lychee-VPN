export const RESOURCE_MODES = ["remote", "managed"] as const;
export type ResourceMode = typeof RESOURCE_MODES[number];
export type DistributionStrategy = "direct" | "cdn_proxy";
export type StorageBackend = "r2" | "filesystem";

export interface DownloadProxyAuthorization {
  enabled: boolean;
  latestAppVersion: string;
  remoteSourceUrl: string;
  resourceId: string;
  syncKey: string;
}

export interface Settings {
  websiteUrl: string;
  feedbackEmail: string;
  feedbackUrl: string;
  githubUrl: string;
  telegramUrl: string;
  latestAppVersion: string;
  resourceMode: ResourceMode;
  remoteSourceUrl: string;
  cdnEnabled: boolean;
  managedResourceKey: string;
  managedSha256: string;
  migrationStatus: string;
  migrationFallbackUrl: string;
  migrationLegacyJson: string;
  /** Resolved for the client; never persisted in app_update_settings. */
  appDownloadUrl: string;
  registrationEnabled: boolean;
  requireAdminRegistrationCode: boolean;
}

export type AppUpdateSettings = Pick<Settings,
  "latestAppVersion" | "resourceMode" | "remoteSourceUrl" | "cdnEnabled" |
  "managedResourceKey" | "managedSha256" | "migrationStatus" | "migrationFallbackUrl" | "migrationLegacyJson"
> & { cdnProxySyncKey?: string };

export type SettingsPatch = Partial<Omit<Settings, "appDownloadUrl" | "migrationStatus" |
  "migrationFallbackUrl" | "migrationLegacyJson" | "managedSha256">>;

export interface AdminSettings extends Settings {
  remoteAppVersion: string;
  storageBackend: StorageBackend | "";
  managedStorageStatus: "configured" | "unconfigured";
  cdnProxyStatus: string;
}
