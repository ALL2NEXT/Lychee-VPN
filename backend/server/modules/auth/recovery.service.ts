import type { Env } from "../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import type { ClientAuth } from "../../shared/client-auth.ts";
import { hashAccountPassword, newPasswordError, normalizeAccountEmail, readPassword, readStoredPassword, verifyAccountPassword } from "../account/index.ts";
import { normalizeDeviceId } from "../device/index.ts";
import { readAppSettings } from "../subscription/index.ts";
import { emailCodeHash, mailAvailable, queueEmailCode } from "./email.ts";
import { authRateLimit } from "./rate-limit.ts";
import { authEvent } from "./session.repository.ts";

export async function sendEmailCode(address: string | null, env: Env, body: Record<string, unknown>, auth?: ClientAuth) {
  if (!mailAvailable(env)) return { status: 503, error: "mail_unavailable" };
  const email = auth?.email || normalizeAccountEmail(body.email);
  const deviceId = auth?.deviceId || normalizeDeviceId(body.deviceId);
  const purpose = auth ? "verify" : body.purpose;
  if (!email || (purpose !== "register" && purpose !== "reset" && purpose !== "verify") || (purpose === "verify" && !auth)) {
    return { status: 400, error: "invalid_email_request" };
  }
  const db = await ensureUserSchema(env);
  const limit = await authRateLimit(db, address, "email_send", { email, deviceId });
  if (limit) return { status: 429, error: "auth_rate_limited", retryAfter: limit };
  if (purpose === "register" && !(await readAppSettings(env)).registrationEnabled) return { status: 409, error: "registration_disabled" };
  const deliver = async () => {
    const recipient = await db.prepare(`SELECT u.id, u.status, v.verified_at FROM users_mb u
      LEFT JOIN auth_verified_emails_mb v ON v.user_id = u.id AND v.email = u.email WHERE u.email = ?`)
      .bind(email).first<{ id: number; status: string; verified_at: string | null }>();
    const allowed = purpose === "register" ? !recipient
      : recipient?.status === "active" && (purpose === "reset" ? Boolean(recipient.verified_at) : recipient.id === auth?.userId);
    if (allowed) await queueEmailCode(env, db, email, purpose, recipient?.id ?? null);
  };
  // Eligibility and delivery run off the response path to avoid disclosing account existence.
  const task = deliver().catch(() => { console.error("auth_email_task_failed"); });
  if (env.defer) env.defer(task);
  else await task;
  return { status: 202 };
}

export async function verifyEmail(address: string | null, env: Env, body: Record<string, unknown>, auth: ClientAuth) {
  if (!mailAvailable(env)) return { status: 503, error: "mail_unavailable" };
  const db = await ensureUserSchema(env);
  const limit = await authRateLimit(db, address, "email_verify", { email: auth.email, deviceId: auth.deviceId });
  if (limit) return { status: 429, error: "auth_rate_limited", retryAfter: limit };
  const hash = emailCodeHash(env, auth.email, "verify", body.code);
  if (!hash) return { status: 400, error: "invalid_email_code" };
  const results = await db.batch([
    db.prepare(`DELETE FROM auth_email_codes_mb WHERE email = ? AND purpose = 'verify' AND user_id = ?
      AND code_hash = ? AND expires_at > unixepoch()
      AND EXISTS (SELECT 1 FROM users_mb u JOIN user_sessions_mb s ON s.user_id = u.id
        WHERE u.id = ? AND u.email = ? AND u.status = 'active' AND s.id = ? AND s.revoked_at IS NULL)`)
      .bind(auth.email, auth.userId, hash, auth.userId, auth.email, auth.sessionId),
    db.prepare(`INSERT INTO auth_verified_emails_mb (user_id, email, verified_at)
      SELECT ?, ?, ? WHERE changes() = 1
      ON CONFLICT(user_id) DO UPDATE SET email = excluded.email, verified_at = excluded.verified_at`)
      .bind(auth.userId, auth.email, new Date().toISOString()),
  ]);
  return results[1]?.meta?.changes === 1 ? { status: 200 } : { status: 400, error: "invalid_email_code" };
}

export async function resetPassword(address: string | null, env: Env, body: Record<string, unknown>) {
  if (!mailAvailable(env)) return { status: 503, error: "mail_unavailable" };
  const email = normalizeAccountEmail(body.email);
  const password = readPassword(body.newPassword);
  const db = await ensureUserSchema(env);
  const limit = await authRateLimit(db, address, "password_reset", { email, deviceId: normalizeDeviceId(body.deviceId) });
  if (limit) return { status: 429, error: "auth_rate_limited", retryAfter: limit };
  const policyError = newPasswordError(password, email);
  if (policyError) return { status: 400, error: policyError };
  const hash = emailCodeHash(env, email, "reset", body.code);
  if (!email || !hash) return { status: 400, error: "invalid_email_code" };
  // Match eligibility and the one-time code in the password write. Schema triggers
  // remove that code and revoke all sessions in the same transaction.
  const encoded = await hashAccountPassword(password);
  const result = await db.prepare(`UPDATE users_mb SET password_hash = ? WHERE email = ? AND status = 'active'
    AND EXISTS (SELECT 1 FROM auth_verified_emails_mb v WHERE v.user_id = users_mb.id AND v.email = users_mb.email)
    AND EXISTS (SELECT 1 FROM auth_email_codes_mb c
      WHERE c.user_id = users_mb.id AND c.email = users_mb.email AND c.purpose = 'reset' AND c.code_hash = ?
        AND c.expires_at > unixepoch())
    RETURNING id`).bind(encoded, email, hash).first();
  return result ? { status: 200 } : { status: 400, error: "invalid_email_code" };
}

export async function changePassword(address: string | null, env: Env, body: Record<string, unknown>, auth: ClientAuth) {
  const db = await ensureUserSchema(env);
  const limit = await authRateLimit(db, address, "password_change", { email: auth.email, deviceId: auth.deviceId });
  if (limit) return { status: 429, error: "auth_rate_limited", retryAfter: limit };
  const password = readPassword(body.newPassword);
  const policyError = newPasswordError(password, auth.email);
  if (policyError) return { status: 400, error: policyError };
  const stored = await readStoredPassword(db, auth.userId);
  if (!stored || !await verifyAccountPassword(readPassword(body.currentPassword), stored.password_hash)) {
    await authEvent(db, "password_change_failed", auth.userId, auth.deviceId);
    return { status: 401, error: "invalid_account_password" };
  }
  const result = await db.prepare(`UPDATE users_mb SET password_hash = ? WHERE id = ? AND password_hash = ? AND status = 'active'
    AND EXISTS (SELECT 1 FROM user_sessions_mb s WHERE s.id = ? AND s.user_id = users_mb.id AND s.revoked_at IS NULL)
    RETURNING id`).bind(await hashAccountPassword(password), auth.userId, stored.password_hash, auth.sessionId).first();
  return result ? { status: 200 } : { status: 409, error: "login_state_changed" };
}
