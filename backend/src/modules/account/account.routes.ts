import type { UserRow } from "./account.rows.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { observeRequestUser, readJsonObject } from "../../infrastructure/http/request.ts";
import {
  normalizeAccountId,
  normalizeNickname,
  normalizeAccountEmail,
  normalizeAccountPassword,
  verifyAccountPassword,
  normalizeUid,
} from "./account.domain.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { resolveDeviceIdentity, readDeviceContextFromDb, attachDeviceToUser } from "./device/device.repository.ts";
import { readUser, readUserWithTraffic, publicAccount } from "./account.repository.ts";
import { cleanText } from "../../shared/values.ts";

export async function handleAccountLogin(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeAccountId(body && body.deviceId);
  const email = normalizeAccountEmail(body && body.email);
  const password = normalizeAccountPassword(body && body.password);
  if (!deviceId || !email || !password) {
    return json({ ok: false, error: "invalid_login_credentials" }, 400);
  }

  const db = await ensureUserSchema(env);
  const currentDevice = await readDeviceContextFromDb(db, deviceId);
  if (currentDevice && currentDevice.deviceBanned) {
    return json({ ok: false, error: "device_banned" }, 403);
  }
  const row = await db.prepare(
    "SELECT id, uid, status, email, password_hash FROM users_mb WHERE email = ?",
  ).bind(email).first<Pick<UserRow, "id" | "uid" | "status" | "email" | "password_hash">>();
  if (!row || !(await verifyAccountPassword(password, cleanText(row.password_hash)))) {
    return json({ ok: false, error: "invalid_login_credentials" }, 401);
  }
  if (cleanText(row.status) === "banned") {
    return json({ ok: false, error: "account_banned" }, 403);
  }

  const attached = await attachDeviceToUser(db, Number(row.id), deviceId, body || {}, true);
  if (!attached) return json({ ok: false, error: "device_banned" }, 403);
  observeRequestUser(env, { userId: Number(row.id), uid: row.uid, deviceId }, "login");
  return json({
    ok: true,
    account: publicAccount(await readUserWithTraffic(env, Number(row.id))),
  });
}

export async function handleAccountDelete(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeAccountId(body && body.deviceId);
  const requestedUid = normalizeUid(body && body.uid);
  const password = typeof body.password === "string" ? body.password : "";
  if (!deviceId) return json({ ok: false, error: "invalid_delete_request" }, 400);

  const db = await ensureUserSchema(env);
  const identity = await readDeviceContextFromDb(db, deviceId);
  if (!identity || (requestedUid && requestedUid !== identity.uid)) {
    return json({ ok: false, error: "account_not_found" }, 404);
  }
  if (identity.userStatus === "banned") {
    return json({ ok: false, error: "account_banned" }, 403);
  }
  if (identity.deviceBanned) {
    return json({ ok: false, error: "device_banned" }, 403);
  }
  const user = await readUser(env, identity.userId);
  if (!user) return json({ ok: false, error: "account_not_found" }, 404);
  if (user.accountType === "banned") {
    return json({ ok: false, error: "account_banned" }, 403);
  }
  const stored = await db.prepare(
    "SELECT email, password_hash FROM users_mb WHERE id = ?",
  ).bind(identity.userId).first<Pick<UserRow, "email" | "password_hash">>();
  if (!stored || !cleanText(stored.email) ||
      !(await verifyAccountPassword(password, cleanText(stored.password_hash)))) {
    return json({ ok: false, error: "invalid_account_password" }, 401);
  }

  const deleteResult = await db.prepare("DELETE FROM users_mb WHERE id = ?")
    .bind(identity.userId).run();
  if (!deleteResult.meta || Number(deleteResult.meta.changes) < 1) {
    return json({ ok: false, error: "account_not_found" }, 404);
  }
  return json({ ok: true });
}

export async function handleAccountProfile(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeAccountId(body && body.deviceId);
  const nickname = normalizeNickname(body && body.nickname);
  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity || !nickname) return json({ ok: false, error: "invalid_profile" }, 400);

  const db = await ensureUserSchema(env);
  const result = await db.prepare(
    "UPDATE users_mb SET nickname = ? WHERE id = ?",
  ).bind(nickname, identity.userId).run();
  if (!result.meta || Number(result.meta.changes) < 1) {
    return json({ ok: false, error: "account_not_found" }, 404);
  }
  return json({
    ok: true,
    account: publicAccount(await readUserWithTraffic(env, identity.userId)),
  });
}
