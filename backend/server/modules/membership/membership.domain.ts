import { cleanText } from "../../shared/values.ts";

export function normalizeVipActivationCode(value: unknown) {
  const code = cleanText(value).toUpperCase().replace(/[\s-]/g, "");
  return /^VIP[A-HJ-NP-Z2-9]{12}$/.test(code) ? code : "";
}
