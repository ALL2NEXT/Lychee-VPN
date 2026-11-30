import { cleanText } from "./values.ts";

export function normalizeHexIdentifier(value: unknown) {
  const id = cleanText(value).toLowerCase();
  return /^[a-f0-9]{64}$/.test(id) ? id : "";
}

export function normalizeUid(value: unknown) {
  const uid = cleanText(value).toLowerCase();
  return /^[a-f0-9]{8}-[a-f0-9]{4}-[1-5][a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/.test(uid)
    ? uid
    : "";
}

// Historic persisted user IDs may be UUIDs or 64-digit hex identifiers.
export function normalizeStoredUid(value: unknown) {
  return normalizeUid(value) || normalizeHexIdentifier(value);
}
