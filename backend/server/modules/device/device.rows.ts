interface DeviceFields {
  brand: string;
  model: string;
  android_version: string;
  android_sdk: number;
  app_version: string;
}

export interface DeviceContextRow extends DeviceFields {
  device_row_id: number;
  device_id: string;
  user_id: number | null;
  uid: string | null;
  user_status: string | null;
  user_registered: number;
  device_banned: number;
  block_reason: string;
}

export interface AccountDeviceRow extends DeviceFields {
  id: number;
  last_seen_at: string | null;
  is_current_device: number;
}

export interface DeviceLinkRow extends DeviceFields {
  user_id: number | null;
  user_uid: string;
  device_id: string;
  first_bound_at: string;
  last_bound_at: string;
  last_seen_at: string;
  is_current: number;
  blocked: number;
}

export interface DeviceRelationRow extends Omit<DeviceLinkRow, "user_uid"> {
  account_uid: string;
  account_nickname: string | null;
  account_status: string | null;
}

export interface DeviceInventoryRow extends DeviceFields {
  device_id: string;
  current_uid: string | null;
  current_account_status: string | null;
  active_ban_count: number;
  active_bans: string;
  historical_account_count: number;
  linked_uids: string;
  created_at: string;
  last_seen_at: string;
}
