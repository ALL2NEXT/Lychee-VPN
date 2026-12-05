import { normalizeHexIdentifier, normalizeStoredUid, normalizeUid } from "../../../shared/identifiers.ts";
import type { AccountType, UserIdentityType } from "../types/account.types.ts";
import { cleanText } from "../../../shared/values.ts";

export { constantTimeBytesEqual, TEXT_ENCODER } from "../../../shared/values.ts";

export function normalizeUserReference(value: unknown) {
  return normalizeUid(value) || normalizeHexIdentifier(value);
}

export function normalizeNickname(value: unknown, fallback = "") {
  const nickname = cleanText(value).replace(/[\u0000-\u001f\u007f]/g, "").slice(0, 24);
  return nickname || fallback;
}

export const ACCOUNT_TYPE_BANNED = "banned";

export const ACCOUNT_TYPE_FORMAL = "formal";

export function normalizeAccountType(value: unknown, fallback: AccountType = ACCOUNT_TYPE_FORMAL): AccountType {
  const normalized = cleanText(value);
  return normalized === ACCOUNT_TYPE_BANNED || normalized === ACCOUNT_TYPE_FORMAL
    ? normalized
    : fallback;
}

export function normalizeUserIdentityType(value: unknown): UserIdentityType {
  const normalized = cleanText(value);
  return normalized === "bot" ? "bot" : "human";
}

export function isFormalAccount(user: { email?: unknown } | null | undefined) {
  return Boolean(user && cleanText(user.email));
}

export function accountTypeForUser(user: { email?: unknown; status?: unknown; deviceBlocked?: boolean } | null | undefined): AccountType {
  if (!isFormalAccount(user) || user?.deviceBlocked || cleanText(user?.status) === "banned") {
    return ACCOUNT_TYPE_BANNED;
  }
  return ACCOUNT_TYPE_FORMAL;
}

export function defaultNickname(accountId: unknown) {
  return `用户${cleanText(accountId).slice(-6).toUpperCase()}`;
}

export function normalizeAccountEmail(value: unknown) {
  const email = cleanText(value).toLowerCase();
  return email.length <= 254 && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)
    ? email
    : "";
}

export function base64EncodeBytes(bytes: Uint8Array) {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}

export function base64DecodeBytes(value: string) {
  const binary = atob(value);
  const bytes = new Uint8Array(binary.length);
  for (let index = 0; index < binary.length; index += 1) {
    bytes[index] = binary.charCodeAt(index);
  }
  return bytes;
}

export function randomPublicUid() {
  return crypto.randomUUID().toLowerCase();
}

export function describeAccountIdentity(account: { uid: unknown; nickname: unknown; email: unknown; status: unknown }) {
  const uid = normalizeStoredUid(account.uid);
  return {
    uid,
    nickname: normalizeNickname(account.nickname, defaultNickname(uid)),
    accountType: accountTypeForUser(account),
    email: cleanText(account.email),
  };
}
