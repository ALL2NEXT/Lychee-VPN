import { cleanText } from "../../../shared/values.ts";

export type SubscriptionSecurityMode = "record_only" | "require_clean";

export type OfficialSecurityAssessment = {
  status: "clean" | "flagged";
  codes: string[];
};

export type ParsedOfficialSecurityAssessment =
  | { ok: true; assessment: OfficialSecurityAssessment | null }
  | { ok: false };

export function parseOfficialSecurityAssessment(
  status: string | null,
  codesJson: string | null,
): ParsedOfficialSecurityAssessment {
  if (status === null && codesJson === null) return { ok: true, assessment: null };
  if (status !== "clean" && status !== "flagged") return { ok: false };

  let rawCodes: unknown;
  try {
    rawCodes = codesJson === null ? [] : JSON.parse(codesJson);
  } catch {
    return { ok: false };
  }
  if (!Array.isArray(rawCodes) || rawCodes.length > 128 ||
      rawCodes.some((value) => typeof value !== "string")) return { ok: false };

  const codes = Array.from(new Set(rawCodes.map((value) => cleanText(value))));
  if (codes.some((code) => !code || code.length > 200) ||
      (status === "clean" && codes.length !== 0) ||
      (status === "flagged" && codes.length === 0)) return { ok: false };
  return { ok: true, assessment: { status, codes } };
}
