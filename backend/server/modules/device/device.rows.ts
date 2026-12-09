interface DeviceFields {
  brand: string;
  model: string;
  android_version: string;
  android_sdk: number;
  app_version: string;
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
  active_bans: string | null;
  historical_account_count: number;
  linked_uids: string;
  first_seen_at: string;
  last_seen_at: string;
}
