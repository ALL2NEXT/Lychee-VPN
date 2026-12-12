export const RESOURCE_SOURCES = ["remote_url", "r2", "local_file"] as const;
export type ResourceSource = typeof RESOURCE_SOURCES[number];
export type ManagedStorageSource = Exclude<ResourceSource, "remote_url">;
export type DistributionStrategy = "direct" | "cdn_proxy";

export interface DownloadProxyAuthorization {
  enabled: boolean;
  latestAppVersion: string;
  sourceUrl: string;
  resourceSource: ResourceSource | "";
  resourceId: string;
  resourceIdentity: string;
  resourceSha256: string;
  sourceEtag: string;
  sourceLastModified: string;
  sourceSize: number;
  syncKey: string;
}

export interface Settings {
  websiteUrl: string;
  feedbackEmail: string;
  feedbackUrl: string;
  githubUrl: string;
  telegramUrl: string;
  /** Current published release. Null is reserved for unresolved legacy data. */
  resourceSource: ResourceSource | null;
  distributionStrategy: DistributionStrategy;
  latestAppVersion: string;
  remoteSourceUrl: string;
  remoteAppVersion: string;
  managedResourceKey: string;
  managedResourceIdentity: string;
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
  "resourceSource" | "distributionStrategy" | "latestAppVersion" | "remoteSourceUrl" |
  "remoteAppVersion" | "managedResourceKey" | "managedResourceIdentity" | "managedSha256" |
  "migrationStatus" | "migrationFallbackUrl" | "migrationLegacyJson"
> & { cdnProxySyncKey?: string };

export type SettingsPatch = Partial<Omit<Settings, "appDownloadUrl" | "migrationStatus" |
  "migrationFallbackUrl" | "migrationLegacyJson" | "managedSha256" | "managedResourceIdentity">>;

export interface AdminSettings extends Settings {
  storageAvailability: Record<ManagedStorageSource, {
    status: "connected" | "unconfigured" | "unavailable" | "unsupported";
    message: string;
  }>;
  cdnProxyStatus: string;
}
