import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { normalizeDeviceId } from "../../device/index.ts";
import type { AuthContext } from "../../session/index.ts";
import { normalizeAccountEmail, normalizeAccountPassword, normalizeNickname } from "../domain/account.domain.ts";
import {
  changePassword, completeLoginWithDeviceSelection, deleteOwnAccount, listOwnAccountDevices, loginAccount,
  readOwnAccountDeviceQuota,
  revokeOwnAccountDevice, revokeOwnOtherAccountDevices, syncAccount, updateOwnProfile,
} from "../application/account.service.ts";

export async function handleAccountLogin(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  const email = normalizeAccountEmail(body.email);
  const password = normalizeAccountPassword(body.password);
  if (!deviceId || !email || !password) return json({ ok: false, error: "invalid_login_credentials" }, 400);

  const result = await loginAccount(env, deviceId, email, password, body);
  const status = result.ok ? 200 : result.error === "device_limit_reached" ? 409
    : result.error === "invalid_login_credentials" ? 401 : 403;
  return json(result, status);
}

export async function handleAccountLoginComplete(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const challengeToken = body.challengeToken;
  const rawIds = body.selectedDeviceRowIds;
  const selectedDeviceRowIds = Array.isArray(rawIds) ? rawIds.map(Number) : [];
  if (
    !challengeToken || !Array.isArray(rawIds) || selectedDeviceRowIds.length > 10_000 ||
    selectedDeviceRowIds.some((id) => !Number.isSafeInteger(id) || id < 1) ||
    new Set(selectedDeviceRowIds).size !== selectedDeviceRowIds.length
  ) return json({ ok: false, error: "invalid_login_challenge_request" }, 400);

  const result = await completeLoginWithDeviceSelection(env, challengeToken, selectedDeviceRowIds, body);
  const status = result.ok ? 200 : result.error === "device_limit_reached" ? 409
    : result.error === "login_challenge_expired" ? 410
      : result.error === "account_banned" || result.error === "device_banned" ? 403
        : 401;
  return json(result, status);
}

export async function handleAccountPassword(request: Request, env: Env, auth: AuthContext) {
  const body = await readJsonObject(request);
  const password = normalizeAccountPassword(body.password);
  const next = normalizeAccountPassword(body.newPassword);
  if (!password || !next || password === next) return json({ok:false,error:"invalid_password_change"},400);
  return await changePassword(env,auth,password,next)
    ? json({ok:true}) : json({ok:false,error:"invalid_account_password"},401);
}

export async function handleAccountDelete(request: Request, env: Env, auth: AuthContext) {
  const body = await readJsonObject(request);
  const password = typeof body.password === "string" ? body.password : "";
  const result = await deleteOwnAccount(env, auth, password);
  return json(result, result.ok ? 200 : 401);
}

export async function handleAccountProfile(request: Request, env: Env, auth: AuthContext) {
  const body = await readJsonObject(request);
  const result = await updateOwnProfile(env, auth, normalizeNickname(body.nickname));
  return json(result, result.ok ? 200 : result.error === "invalid_profile" ? 400 : 404);
}

export async function handleAccountDevices(env: Env, auth: AuthContext) {
  const result = await listOwnAccountDevices(env, auth);
  return json(result, result.ok ? 200 : 401);
}

export async function handleAccountDeviceQuota(env: Env, auth: AuthContext) {
  return json(await readOwnAccountDeviceQuota(env, auth));
}

export async function handleAccountDeviceRevoke(request: Request, env: Env, auth: AuthContext) {
  const body = await readJsonObject(request);
  const result = await revokeOwnAccountDevice(env, auth, Number(body.deviceRowId));
  return json(result, result.ok ? 200 : 400);
}

export async function handleAccountDeviceRevokeOthers(env: Env, auth: AuthContext) {
  return json(await revokeOwnOtherAccountDevices(env, auth));
}

export async function handleAccountSync(request: Request, env: Env, auth: AuthContext) {
  const result = await syncAccount(env, auth, await readJsonObject(request));
  return json(result, result.ok ? 200 : 401);
}
