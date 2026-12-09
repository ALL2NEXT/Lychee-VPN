import { TEXT_ENCODER } from "../../../shared/values.ts";
import { MAX_MANAGED_SUBSCRIPTION_BYTES } from "./subscription.constants.ts";

const MAX_PART_BYTES = 1024 * 1024;
const decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });

async function hashBytes(bytes: Uint8Array) {
  // TextEncoder.encode allocates an ArrayBuffer-backed byte array.
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", bytes as Uint8Array<ArrayBuffer>));
  return Array.from(digest, (byte) => byte.toString(16).padStart(2, "0")).join("");
}

export async function prepareSubscriptionBody(content: string) {
  const bytes = TEXT_ENCODER.encode(content);
  if (bytes.length > MAX_MANAGED_SUBSCRIPTION_BYTES) throw new Error("managed_subscription_too_large");
  if (decoder.decode(bytes) !== content) throw new Error("invalid_subscription_unicode");
  const parts: string[] = [];
  for (let start = 0; start < bytes.length;) {
    let end = Math.min(start + MAX_PART_BYTES, bytes.length);
    while (end < bytes.length && (bytes[end] & 0xc0) === 0x80) end -= 1;
    parts.push(decoder.decode(bytes.subarray(start, end)));
    start = end;
  }
  if (!parts.length) parts.push("");
  return { contentHash: await hashBytes(bytes), byteCount: bytes.length, parts };
}

export async function verifySubscriptionBody(
  rows: { part_index: number | null; part_count: number; byte_count: number; content_hash: string; content: string }[],
) {
  const manifest = rows[0];
  if (!manifest || manifest.part_count !== rows.length ||
    rows.some(({ part_index }, index) => part_index !== index)) {
    throw new Error("subscription_content_unavailable");
  }
  const content = rows.map((row) => row.content).join("");
  const bytes = TEXT_ENCODER.encode(content);
  if (bytes.length !== manifest.byte_count || await hashBytes(bytes) !== manifest.content_hash) {
    throw new Error("subscription_content_integrity_error");
  }
  return content;
}

export type SubscriptionBody = Awaited<ReturnType<typeof prepareSubscriptionBody>>;
