export interface DeviceProfile {
  brand?: unknown;
  model?: unknown;
  androidVersion?: unknown;
  androidSdk?: unknown;
  appVersion?: unknown;
}

export type NormalizedDeviceProfile = {
  brand: string;
  model: string;
  androidVersion: string;
  androidSdk: number;
  appVersion: string;
};

export interface AccountDeviceInfo {
  id: number;
  deviceId: string;
  brand: string;
  model: string;
  androidVersion: string;
  androidSdk: number;
  appVersion: string;
  loginAt: string;
  lastActiveAt: string;
  lastSeenAt: string;
  isCurrentDevice: boolean;
}

export interface DeviceLoginPolicy {
  enabled: boolean;
  standardMaxDevices: number;
  vipMaxDevices: number;
}

export interface DeviceLoginQuota {
  enabled: boolean;
  currentDevices: number;
  maxDevices: number | null;
  requiredSignOutCount: number;
}
