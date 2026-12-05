import type { UserIdentityType, UserStatus } from "../types/account.types.ts";

export interface DeviceFields {
  brand: string;
  model: string;
  android_version: string;
  android_sdk: number;
  app_version: string;
}

export interface TrafficFields {
  today_upload_bytes: number;
  today_download_bytes: number;
  month_upload_bytes: number;
  month_download_bytes: number;
  total_upload_bytes: number;
  total_download_bytes: number;
  last_report_at: string | null;
  active_today: number;
  active_this_month: number;
}

export interface UserRow extends Partial<DeviceFields>, Partial<TrafficFields> {
  id: number;
  uid: string;
  nickname: string;
  status: UserStatus;
  email: string | null;
  email_verified?: number;
  password_hash: string;
  vip_expires_at?: string | null;
  identity_type?: UserIdentityType;
  created_at: string;
  registration_ip?: string | null;
  device_brand?: string | null;
  device_model?: string | null;
  device_android_version?: string | null;
  device_android_sdk?: number | null;
  device_app_version?: string | null;
}

export type AccountRow = Pick<UserRow, "uid" | "nickname" | "status" | "email" | "created_at"> &
  Partial<Omit<UserRow, "uid" | "nickname" | "status" | "email" | "created_at">>;
