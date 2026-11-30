import { randomCode } from "../../../shared/random-code.ts";
import { cleanText } from "../../../shared/values.ts";

export function normalizeRegistrationCode(value: unknown) {
  const code = cleanText(value).toUpperCase().replace(/[\s-]/g, "");
  return /^[A-HJ-NP-Z2-9]{15}$/.test(code) ? code : "";
}

export function randomRegistrationCode() {
  return randomCode("REG");
}
