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
