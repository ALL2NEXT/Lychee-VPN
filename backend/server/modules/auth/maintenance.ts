import type { Env } from "../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { unixTime } from "./auth-crypto.ts";

export async function pruneAuthData(env: Env) {
  if (!env.USERS_DB) return;
  const db = await ensureUserSchema(env);
  const now = unixTime();
  const retention = (days: number) => new Date((now - days * 86400) * 1000).toISOString();
  await db.batch([
    db.prepare("DELETE FROM auth_challenges_mb WHERE expires_at <= ?").bind(now),
    db.prepare("DELETE FROM auth_request_proofs_mb WHERE expires_at <= ?").bind(now),
    db.prepare("DELETE FROM auth_email_codes_mb WHERE expires_at <= ?").bind(now),
    db.prepare("DELETE FROM api_rate_limits_mb WHERE expires_at <= ?").bind(now),
    db.prepare("DELETE FROM auth_events_mb WHERE occurred_at < ?").bind(retention(90)),
    db.prepare("DELETE FROM user_sessions_mb WHERE revoked_at < ? OR absolute_expires_at < ? OR refresh_expires_at < ?")
      .bind(retention(30), retention(30), retention(30)),
  ]);
}
