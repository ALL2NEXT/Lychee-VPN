import { normalizeClientIp } from "../../infrastructure/http/client-ip.ts";
import type { Database } from "../../infrastructure/storage/contracts.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { digest, unixTime } from "./auth-crypto.ts";

const policies = {
  challenge: { seconds: 300, global: 6000, ip: 90, device: 30, email: 30 },
  login: { seconds: 600, global: 3000, ip: 30, device: 15, email: 10 },
  register: { seconds: 600, global: 1000, ip: 15, device: 8, email: 6 },
  email_send: { seconds: 900, global: 1000, ip: 20, device: 10, email: 3 },
  email_verify: { seconds: 900, global: 2000, ip: 25, device: 12, email: 8 },
  password_reset: { seconds: 900, global: 2000, ip: 25, device: 12, email: 8 },
  password_change: { seconds: 900, global: 2000, ip: 25, device: 12, email: 8 },
};

export async function authRateLimit(
  db: Database, address: string | null, kind: keyof typeof policies, fields: { email?: string; deviceId?: string },
) {
  const policy = policies[kind];
  const now = unixTime();
  const window = now - now % policy.seconds;
  const expiresAt = window + policy.seconds;
  const ip = normalizeClientIp(address) || "unknown";
  // Fold IPv6 clients to /64. Expand compression before taking the network prefix.
  const [left, right] = ip.split("::");
  const leftParts = left ? left.split(":") : [];
  const rightParts = right ? right.split(":") : [];
  const network = ip.includes(":")
    ? [...leftParts, ...Array(right === undefined ? 0 : 8 - leftParts.length - rightParts.length).fill("0"), ...rightParts]
      .slice(0, 4).map((part) => Number.parseInt(part, 16).toString(16)).join(":")
    : ip;
  const dimensions = [
    { name: "global", value: "all", limit: policy.global },
    { name: "ip", value: network, limit: policy.ip },
    ...(fields.deviceId ? [{ name: "device", value: fields.deviceId, limit: policy.device }] : []),
    ...(fields.email ? [{ name: "email", value: fields.email, limit: policy.email }] : []),
  ];
  const statements = await Promise.all(dimensions.map(async ({ name, value, limit }, index) => db.prepare(
    `INSERT INTO api_rate_limits_mb (bucket_key, window_start, hit_count, expires_at)
      SELECT ?, ?, 1, ? WHERE ${index === 0 ? "1" : "changes() = 1"}
      ON CONFLICT(bucket_key, window_start) DO UPDATE SET hit_count = hit_count + 1 WHERE hit_count < ?`,
  ).bind(`auth:${kind}:${name}:${await digest(value)}`, window, expiresAt, limit)));
  const results = await db.batch(statements);
  return results.every((result) => result.meta?.changes === 1) ? 0 : expiresAt - now;
}

export async function limitRegistration(env: Env, request: Request, email: string, deviceId: string) {
  return authRateLimit(await ensureUserSchema(env), request.headers.get("CF-Connecting-IP"), "register", { email, deviceId });
}
