import { beijingTimestamp } from "../../shared/time.ts";
import { boundedBytes, megabytesToBytes } from "../../shared/traffic-bytes.ts";

export function normalizeReportTimestamp(value: unknown, fallback: string | null = ""): string | null {
  if (value === undefined || value === null || value === "") return fallback;
  const date = typeof value === "number"
    ? new Date(value)
    : new Date(String(value));
  return Number.isFinite(date.getTime()) ? beijingTimestamp(date) : null;
}


export function reportBytes(bytesValue: unknown, legacyMegabytesValue: unknown) {
  if (bytesValue !== undefined && bytesValue !== null && bytesValue !== "") {
    return boundedBytes(bytesValue);
  }
  return megabytesToBytes(legacyMegabytesValue);
}
