import { createHash, pbkdf2 } from "node:crypto";
import { constantTimeBytesEqual } from "../../../shared/values.ts";
import { base64DecodeBytes, base64EncodeBytes } from "../domain/account.domain.ts";
import { blockedPasswords } from "../domain/password-blocklist.ts";
import { breachedPasswordHashes } from "../domain/breached-password-hashes.ts";

const workFactor = 600_000;
const currentAlgorithm = "pbkdf2-sha256-nfc";
const legacyAlgorithm = "pbkdf2-sha256";
const dummySalt = new Uint8Array(16);

export function readPassword(value: unknown) {
  return typeof value === "string" && value.length <= 256 ? value : "";
}

export function newPasswordError(password: string, email: string) {
  const normalized = password.normalize("NFC");
  const length = Array.from(normalized).length;
  if (length < 15 || length > 128) return "password_length";
  const candidate = normalized.toLowerCase();
  const accountName = email.split("@", 1)[0];
  const prefix = createHash("sha256").update(candidate).digest("hex").slice(0, 16);
  if (blockedPasswords.has(candidate) || breachedPasswordHashes.has(prefix) || candidate === email || candidate === accountName ||
      /^(.)\1+$/su.test(candidate)) return "password_blocked";
  return null;
}

function derive(password: string, salt: Uint8Array, iterations: number): Promise<Uint8Array> {
  // The Workers Web Crypto PBKDF2 API caps iterations. Use the native Node-compatible implementation.
  return new Promise((resolve, reject) => pbkdf2(password, salt, iterations, 32, "sha256",
    (error, bytes) => error ? reject(error) : resolve(bytes)));
}

export async function hashAccountPassword(password: string) {
  const salt = crypto.getRandomValues(new Uint8Array(16));
  const bits = await derive(password.normalize("NFC"), salt, workFactor);
  return `${currentAlgorithm}$${workFactor}$${base64EncodeBytes(salt)}$${base64EncodeBytes(bits)}`;
}

function parseHash(storedHash: string) {
  const [algorithm, count, saltB64, digestB64, extra] = storedHash.split("$");
  const iterations = Number(count);
  if (extra !== undefined || ![legacyAlgorithm, currentAlgorithm].includes(algorithm) ||
      !Number.isSafeInteger(iterations) || iterations < 10_000 || iterations > 1_000_000 ||
      saltB64?.length !== 24 || digestB64?.length !== 44) return null;
  try {
    const salt = base64DecodeBytes(saltB64);
    const expected = base64DecodeBytes(digestB64);
    return salt.length === 16 && expected.length === 32 ? { algorithm, iterations, salt, expected } : null;
  } catch {
    return null;
  }
}

export async function verifyAccountPassword(password: string, storedHash = "") {
  const stored = parseHash(storedHash);
  if (!stored) {
    await derive(password, dummySalt, workFactor);
    return false;
  }
  const actual = await derive(stored.algorithm === legacyAlgorithm ? password : password.normalize("NFC"),
    stored.salt, stored.iterations);
  const matches = constantTimeBytesEqual(actual, stored.expected);
  if (!matches && stored.iterations < workFactor) {
    await derive(password, dummySalt, workFactor - stored.iterations);
  }
  return matches;
}

export function passwordNeedsUpgrade(storedHash: string) {
  const stored = parseHash(storedHash);
  return Boolean(stored && (stored.algorithm === legacyAlgorithm || stored.iterations < workFactor));
}
