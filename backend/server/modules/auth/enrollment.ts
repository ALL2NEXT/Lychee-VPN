import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../infrastructure/runtime/observability.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import {
  hashAccountPassword, normalizeAccountEmail, passwordNeedsUpgrade, publicAccount,
  readLoginCredentials, readPassword, readUserWithTraffic, verifyAccountPassword,
} from "../account/index.ts";
import { normalizeDeviceId } from "../device/index.ts";
import { digest, isCredential, randomCredential, unixTime, verifyDeviceProof } from "./auth-crypto.ts";
import { issueLoginSession, readEnrollmentDevice } from "./enrollment.repository.ts";
import { authRateLimit } from "./rate-limit.ts";
import { authEvent, createCredentials, maxDevices } from "./session.repository.ts";

type Enrollment = "login" | "register";

export async function readAuthInput(request: Request) {
  if (request.headers.get("content-type")?.split(";", 1)[0].trim().toLowerCase() !== "application/json") return {};
  return readJsonObject(request).catch(() => ({} as Record<string, unknown>));
}

export function authError(error: string, status: number) {
  return json({ ok: false, error }, status);
}

export function throttled(seconds: number) {
  const response = authError("auth_rate_limited", 429);
  response.headers.set("retry-after", String(seconds));
  return response;
}

export async function handleChallenge(request: Request, env: Env) {
  const body = await readAuthInput(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  const email = normalizeAccountEmail(body.email);
  if (!deviceId || !email || (body.purpose !== "login" && body.purpose !== "register")) {
    return authError("invalid_challenge_request", 400);
  }
  const db = await ensureUserSchema(env);
  const limit = await authRateLimit(db, request.headers.get("CF-Connecting-IP"), "challenge", { deviceId, email });
  if (limit) return throttled(limit);
  const challenge = randomCredential();
  await db.prepare(`INSERT INTO auth_challenges_mb (nonce_hash, purpose, email_hash, device_id, expires_at)
    VALUES (?, ?, ?, ?, ?)`).bind(await digest(challenge), body.purpose, await digest(email), deviceId, unixTime() + 180).run();
  return json({ ok: true, challenge, expiresIn: 180 });
}

export async function consumeEnrollment(
  env: Env, request: Request, purpose: Enrollment, email: string, deviceId: string, challenge: unknown,
) {
  if (!isCredential(challenge)) return null;
  const proof = await verifyDeviceProof(request, { nonce: challenge });
  if (!proof) return null;
  const db = await ensureUserSchema(env);
  const result = await db.prepare(`DELETE FROM auth_challenges_mb
    WHERE nonce_hash = ? AND purpose = ? AND email_hash = ? AND device_id = ? AND expires_at > unixepoch()`)
    .bind(await digest(challenge), purpose, await digest(email), deviceId).run();
  return result.meta?.changes === 1 ? proof : null;
}

export async function handleLogin(request: Request, env: Env) {
  const body = await readAuthInput(request.clone());
  const deviceId = normalizeDeviceId(body.deviceId);
  const email = normalizeAccountEmail(body.email);
  const password = readPassword(body.password);
  if (!deviceId || !email || !password) return authError("invalid_login_credentials", 401);
  const db = await ensureUserSchema(env);
  const limit = await authRateLimit(db, request.headers.get("CF-Connecting-IP"), "login", { email, deviceId });
  if (limit) return throttled(limit);
  const proof = await consumeEnrollment(env, request, "login", email, deviceId, body.challenge);
  if (!proof) return authError("invalid_device_proof", 401);
  const row = await readLoginCredentials(db, email);
  const passwordValid = await verifyAccountPassword(password, row?.password_hash);
  if (!row || !passwordValid) {
    await authEvent(db, "login_failed", row?.id ?? null, deviceId);
    return authError("invalid_login_credentials", 401);
  }
  if (row.status === "banned") {
    await authEvent(db, "login_account_banned", row.id, deviceId);
    return authError("account_banned", 403);
  }

  const maximum = maxDevices(env);
  const upgradedHash = passwordNeedsUpgrade(row.password_hash) ? await hashAccountPassword(password) : undefined;
  const credentials = await createCredentials(env);
  const sessionId = crypto.randomUUID();
  const issued = await issueLoginSession(db, {
    uid: row.uid, userId: row.id, deviceId, storedHash: row.password_hash,
    upgradedHash, profile: body, proof, sessionId, credentials, maxDevices: maximum,
  });
  if (!issued) {
    const state = await readEnrollmentDevice(db, deviceId, row.id, proof, maximum);
    const reason = state?.device_banned ? "device_banned" : state && !state.binding_allowed ? "device_binding_conflict"
      : state && !state.slot_available ? "device_limit_reached" : "login_state_changed";
    await authEvent(db, reason, row.id, deviceId);
    return authError(reason, 403);
  }
  observeRequestUser(env, { userId: row.id, uid: row.uid, deviceId }, "login");
  return json({ ok: true, account: publicAccount(await readUserWithTraffic(env, row.id)), sessionId, ...credentials.tokens });
}
