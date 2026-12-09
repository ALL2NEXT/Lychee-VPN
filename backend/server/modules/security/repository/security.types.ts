import type { SubscriptionSecurityMode } from "../domain/security.domain.ts";

export interface SecurityDevice {
  deviceId: string;
  brand: string;
  model: string;
  androidVersion: string;
  androidSdk: number;
  appVersion: string;
  current: boolean;
  blocked: boolean;
  firstBoundAt: string;
  lastBoundAt: string;
  lastSeenAt: string;
}

export interface SecurityAccountRow {
  id: number;
  uid: string;
  nickname: string;
  email: string | null;
  status: string;
  created_at: string;
  historical_device_count: number;
  banned_device_count: number;
}

export interface SecurityDeviceRow {
  user_id: number | null;
  device_id: string;
  brand: string;
  model: string;
  android_version: string;
  android_sdk: number;
  app_version: string;
  first_bound_at: string;
  last_bound_at: string;
  last_seen_at: string;
  is_current: number;
  blocked: number;
}

export type SecurityReportStatus = "pending" | "banned" | "dismissed";

export interface SecurityPolicySettings {
  subscriptionSecurityMode: SubscriptionSecurityMode;
  updatedAt: string;
}

export interface ClientReportFilters {
  limit: number;
  offset: number;
  status: SecurityReportStatus | "";
  findingCode: string;
  q: string;
}
