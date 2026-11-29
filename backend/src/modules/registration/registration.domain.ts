import { cleanText } from "../../shared/values.ts";

const REGISTRATION_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

export function normalizeRegistrationCode(value: unknown) {
  const code = cleanText(value).toUpperCase().replace(/[\s-]/g, "");
  return /^[A-HJ-NP-Z2-9]{15}$/.test(code) ? code : "";
}

export function randomRegistrationCode() {
  const bytes = new Uint8Array(12);
  crypto.getRandomValues(bytes);
  return `REG${Array.from(
    bytes,
    (byte) => REGISTRATION_CODE_ALPHABET[byte % REGISTRATION_CODE_ALPHABET.length],
  ).join("")}`;
}
