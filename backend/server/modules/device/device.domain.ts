import { normalizeHexIdentifier } from "../../shared/identifiers.ts";
import { cleanText } from "../../shared/values.ts";
import type { DeviceLoginPolicy, DeviceProfile, NormalizedDeviceProfile } from "./device.types.ts";

export const normalizeDeviceId = normalizeHexIdentifier;

export function normalizeAndroidSdk(value: unknown, fallback: unknown = 0) {
  const sdk = Number(value);
  if (Number.isInteger(sdk) && sdk >= 0 && sdk <= 1000) return sdk;
  const fallbackSdk = Number(fallback);
  return Number.isInteger(fallbackSdk) && fallbackSdk >= 0 && fallbackSdk <= 1000
    ? fallbackSdk
    : 0;
}

export function normalizeDeviceProfile(profile: DeviceProfile): NormalizedDeviceProfile {
  return {
    brand: cleanText(profile.brand).slice(0, 80),
    model: cleanText(profile.model).slice(0, 120),
    androidVersion: cleanText(profile.androidVersion).slice(0, 80),
    androidSdk: normalizeAndroidSdk(profile.androidSdk),
    appVersion: cleanText(profile.appVersion).slice(0, 40),
  };
}

export function normalizeDeviceLoginPolicy(value: unknown): DeviceLoginPolicy | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const policy = value as Record<string, unknown>;
  const standardMaxDevices = Number(policy.standardMaxDevices);
  const vipMaxDevices = Number(policy.vipMaxDevices);
  if (
    typeof policy.enabled !== "boolean" ||
    !Number.isSafeInteger(standardMaxDevices) || standardMaxDevices < 1 || standardMaxDevices > 1000 ||
    !Number.isSafeInteger(vipMaxDevices) || vipMaxDevices < 1 || vipMaxDevices > 1000
  ) return null;
  return { enabled: policy.enabled, standardMaxDevices, vipMaxDevices };
}
