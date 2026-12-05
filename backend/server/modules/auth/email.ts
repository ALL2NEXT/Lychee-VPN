import { createHmac, randomInt } from "node:crypto";
import type { Env } from "../../infrastructure/runtime/env.ts";
import type { Database } from "../../infrastructure/storage/contracts.ts";
import { isCredential, unixTime } from "./auth-crypto.ts";
import { authEvent } from "./session.repository.ts";

export type EmailPurpose = "register" | "verify" | "reset";

export function mailAvailable(env: Env) {
  if (!env.AUTH_MAIL_ENDPOINT || !env.AUTH_MAIL_FROM?.trim() ||
      !env.AUTH_MAIL_TOKEN?.trim() || !isCredential(env.AUTH_EMAIL_CODE_SECRET)) return false;
  try {
    const endpoint = new URL(env.AUTH_MAIL_ENDPOINT);
    return endpoint.protocol === "https:" && !endpoint.username && !endpoint.password && !endpoint.hash;
  } catch {
    return false;
  }
}

export function emailCodeHash(env: Env, email: string, purpose: EmailPurpose, code: unknown) {
  if (!mailAvailable(env) || typeof code !== "string" || !/^\d{8}$/.test(code)) return null;
  return createHmac("sha256", env.AUTH_EMAIL_CODE_SECRET!).update(JSON.stringify([purpose, email, code])).digest("base64url");
}

export function queueEmailCode(env: Env, db: Database, email: string, purpose: EmailPurpose, userId: number | null) {
  return writeAndSendCode(env, db, email, purpose, userId).catch(async () => {
    await authEvent(db, "email_delivery_failed", userId, "");
  });
}

export function notifyRefreshReuse(env: Env, db: Database, user: { email: string; user_id: number; device_id: string }) {
  if (!mailAvailable(env)) return;
  const task = deliverMail(env, user.email, "Lychee VPN 登录安全提醒",
    "检测到此账户的刷新凭据被重复使用，受影响的设备会话已失效。若此操作并非您本人发起，请登录账户并修改密码。")
    .catch(async () => { await authEvent(db, "email_delivery_failed", user.user_id, user.device_id); })
    .catch(() => { console.error("auth_email_task_failed"); });
  env.defer?.(task);
}

async function writeAndSendCode(env: Env, db: Database, email: string, purpose: EmailPurpose, userId: number | null) {
  const code = randomInt(100_000_000).toString().padStart(8, "0");
  const hash = emailCodeHash(env, email, purpose, code);
  if (!hash) throw new Error("mail_not_configured");
  const issued = await db.prepare(`INSERT INTO auth_email_codes_mb (email, purpose, user_id, code_hash, expires_at)
    SELECT ?, ?, ?, ?, ? WHERE ? IS NULL OR EXISTS (
      SELECT 1 FROM users_mb WHERE id = ? AND email = ? AND status = 'active'
    )
    ON CONFLICT(email, purpose) DO UPDATE SET user_id = excluded.user_id,
      code_hash = excluded.code_hash, expires_at = excluded.expires_at`)
    .bind(email, purpose, userId, hash, unixTime() + 600, userId, userId, email).run();
  if (issued.meta?.changes !== 1) return;
  try {
    await deliverMail(env, email, "Lychee VPN 邮箱验证码",
      `您的 Lychee VPN 验证码是 ${code}，10 分钟内有效。若非您本人发起，请忽略此邮件。`);
  } catch {
    await db.prepare("DELETE FROM auth_email_codes_mb WHERE email = ? AND purpose = ? AND code_hash = ?")
      .bind(email, purpose, hash).run();
    throw new Error("mail_delivery_failed");
  }
}

async function deliverMail(env: Env, email: string, subject: string, text: string) {
  // Resend-compatible HTTPS adapter. Redirect responses never receive API credentials.
  const response = await fetch(env.AUTH_MAIL_ENDPOINT!, {
    method: "POST", redirect: "manual", signal: AbortSignal.timeout(10_000),
    headers: { authorization: `Bearer ${env.AUTH_MAIL_TOKEN}`, "content-type": "application/json" },
    body: JSON.stringify({ from: env.AUTH_MAIL_FROM, to: [email], subject, text }),
  });
  await response.body?.cancel();
  if (!response.ok) throw new Error("mail_delivery_failed");
}
