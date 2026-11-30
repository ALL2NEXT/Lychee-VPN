import { normalizeHexIdentifier, normalizeStoredUid, normalizeUid } from "../../../shared/identifiers.ts";
import type { AccountType, UserIdentityType } from "../types/account.types.ts";
import { cleanText, constantTimeBytesEqual, TEXT_ENCODER } from "../../../shared/values.ts";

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

export function normalizeAccountPassword(value: unknown) {
  if (typeof value !== "string") return "";
  return value.length >= 8 && value.length <= 128 ? value : "";
}

export async function hashAccountPassword(password: string) {
  const iterations = 100000;
  const salt = new Uint8Array(16);
  crypto.getRandomValues(salt);
  const key = await crypto.subtle.importKey(
    "raw",
    TEXT_ENCODER.encode(password),
    "PBKDF2",
    false,
    ["deriveBits"],
  );
  const derived = await crypto.subtle.deriveBits(
    {
      name: "PBKDF2",
      salt,
      iterations,
      hash: "SHA-256",
    },
    key,
    256,
  );
  return `pbkdf2-sha256$${iterations}$${base64EncodeBytes(salt)}$${base64EncodeBytes(new Uint8Array(derived))}`;
}

export async function verifyAccountPassword(password: string, storedHash: unknown) {
  const parts = String(storedHash || "").split("$");
  if (parts.length !== 4 || parts[0] !== "pbkdf2-sha256") return false;
  const iterations = Number(parts[1]);
  if (!Number.isInteger(iterations) || iterations < 10000 || iterations > 1000000) {
    return false;
  }

  let salt;
  let expected;
  try {
    salt = base64DecodeBytes(parts[2]);
    expected = base64DecodeBytes(parts[3]);
  } catch (_) {
    return false;
  }
  if (salt.length !== 16 || expected.length !== 32) return false;

  const key = await crypto.subtle.importKey(
    "raw",
    TEXT_ENCODER.encode(password),
    "PBKDF2",
    false,
    ["deriveBits"],
  );
  const derived = await crypto.subtle.deriveBits(
    { name: "PBKDF2", salt, iterations, hash: "SHA-256" },
    key,
    expected.length * 8,
  );
  return constantTimeBytesEqual(new Uint8Array(derived), expected);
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
