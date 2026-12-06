import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { normalizeUid } from "../../../shared/identifiers.ts";
import { normalizeDeviceId } from "../../device/index.ts";
import { normalizeAccountEmail, normalizeAccountPassword, normalizeNickname } from "../domain/account.domain.ts";
import { deleteOwnAccount, listOwnAccountDevices, loginAccount, updateOwnProfile } from "../application/account.service.ts";

export async function handleAccountLogin(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  const email = normalizeAccountEmail(body.email);
  const password = normalizeAccountPassword(body.password);
  if (!deviceId || !email || !password) return json({ ok: false, error: "invalid_login_credentials" }, 400);

  const result = await loginAccount(env, deviceId, email, password, body);
  return json(result, result.ok ? 200 : result.error === "invalid_login_credentials" ? 401 : 403);
}

export async function handleAccountDelete(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  const requestedUid = normalizeUid(body.uid);
  const password = typeof body.password === "string" ? body.password : "";
  if (!deviceId) return json({ ok: false, error: "invalid_delete_request" }, 400);

  const result = await deleteOwnAccount(env, deviceId, requestedUid, password);
  const errorStatuses = { account_not_found: 404, account_banned: 403, device_banned: 403, invalid_account_password: 401 };
  return json(result, result.ok ? 200 : errorStatuses[result.error]);
}

export async function handleAccountProfile(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const result = await updateOwnProfile(env, normalizeDeviceId(body.deviceId), normalizeNickname(body.nickname));
  return json(result, result.ok ? 200 : result.error === "invalid_profile" ? 400 : 404);
}

export async function handleAccountDevices(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  if (!deviceId) return json({ ok: false, error: "device_id_required" }, 400);

  const result = await listOwnAccountDevices(env, deviceId);
  return json(result, result.ok ? 200 : 403);
}
