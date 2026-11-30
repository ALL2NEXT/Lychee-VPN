import type { Env } from "../runtime/env.ts";

import { cleanText, constantTimeBytesEqual } from "../../shared/values.ts";

export async function isAdmin(request: Request, env: Env) {
  const token = cleanText(env.ADMIN_TOKEN);
  const authorization = cleanText(request.headers.get("authorization"));
  if (!token) return false;

  const encoder = new TextEncoder();
  const [providedHash, expectedHash] = await Promise.all([
    crypto.subtle.digest("SHA-256", encoder.encode(authorization)),
    crypto.subtle.digest("SHA-256", encoder.encode(`Bearer ${token}`)),
  ]);
  return constantTimeBytesEqual(new Uint8Array(providedHash), new Uint8Array(expectedHash));
}

export function resolveAdminBasePath(value: unknown): string | null {
  const route = String(value || "").trim().replace(/^\/+|\/+$/g, "");
  return /^[A-Za-z0-9_-]{1,128}$/.test(route)
    ? `/${route}`
    : null;
}
