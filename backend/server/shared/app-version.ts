import { cleanText } from "./values.ts";

export function normalizeMinimumAppVersion(value: unknown) {
  const version = cleanText(value).replace(/^v/i, "").slice(0, 40);
  if (!version) return "";
  if (!/^\d+(?:\.\d+)*$/.test(version)) {
    throw new Error("invalid_min_app_version");
  }
  return version;
}

export function appVersionParts(value: unknown) {
  const version = cleanText(value).replace(/^v/i, "");
  if (!/^\d+(?:\.\d+)*$/.test(version)) return null;
  return version.split(".").map((part) => BigInt(part));
}

export function isAppVersionAtLeast(currentVersion: unknown, minimumVersion: unknown) {
  const current = appVersionParts(currentVersion);
  const minimum = appVersionParts(minimumVersion);
  if (!current || !minimum) return false;

  const currentIsLegacyCalVer = isLegacyCalVer(currentVersion);
  const minimumIsLegacyCalVer = isLegacyCalVer(minimumVersion);
  if (currentIsLegacyCalVer !== minimumIsLegacyCalVer) return !currentIsLegacyCalVer;

  const length = Math.max(current.length, minimum.length);
  for (let index = 0; index < length; index += 1) {
    const currentPart = current[index] ?? 0n;
    const minimumPart = minimum[index] ?? 0n;
    if (currentPart !== minimumPart) return currentPart > minimumPart;
  }
  return true;
}

function isLegacyCalVer(value: unknown) {
  const version = cleanText(value).replace(/^v/i, "");
  return /^26\.12\.(?:0|[1-9]\d*)$/.test(version);
}
