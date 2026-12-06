import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { normalizeDeviceId } from "../../device/index.ts";
import type { AuthContext } from "../../session/index.ts";
import { normalizeAccountEmail, normalizeAccountPassword, normalizeNickname } from "../domain/account.domain.ts";
import { deleteOwnAccount, listOwnAccountDevices, loginAccount, syncAccount, updateOwnProfile } from "../application/account.service.ts";

export async function handleAccountLogin(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  const email = normalizeAccountEmail(body.email);
  const password = normalizeAccountPassword(body.password);
  if (!deviceId || !email || !password) return json({ ok: false, error: "invalid_login_credentials" }, 400);

  const result = await loginAccount(env, deviceId, email, password, body);
  return json(result, result.ok ? 200 : result.error === "invalid_login_credentials" ? 401 : 403);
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

export async function handleAccountSync(request: Request, env: Env, auth: AuthContext) {
  const result = await syncAccount(env, auth, await readJsonObject(request));
  return json(result, result.ok ? 200 : 401);
}
