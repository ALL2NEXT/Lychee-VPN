import type { Env } from "../../../infrastructure/runtime/env.ts";
import { normalizeClientIp } from "../../../infrastructure/http/client-ip.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { cleanText } from "../../../shared/values.ts";
import { normalizeAccountEmail, normalizeAccountPassword } from "../../account/index.ts";
import { normalizeDeviceId } from "../../device/index.ts";
import { normalizeRegistrationCode } from "../domain/registration.domain.ts";
import { registerAccount, syncRegisteredDevice } from "../application/registration.service.ts";

export async function handleRegistration(path: string, request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  if (!deviceId) return json({ ok: false, error: "invalid_device_id" }, 400);
  if (path === "/api/account/sync" || (!body.email && !body.password)) {
    const result = await syncRegisteredDevice(env, deviceId, body);
    return json(result, result.ok ? 200 : result.error === "account_not_found" ? 404 : 403);
  }

  const email = normalizeAccountEmail(body.email);
  const password = normalizeAccountPassword(body.password);
  const rawCode = cleanText(body.registrationCode);
  const registrationCode = normalizeRegistrationCode(rawCode);
  if (!email || !password) return json({ ok: false, error: "invalid_registration_credentials" }, 400);
  if (rawCode && !registrationCode) return json({ ok: false, error: "invalid_registration_code" }, 400);

  const registrationIp = normalizeClientIp(request.headers.get("CF-Connecting-IP") || "");
  const result = await registerAccount(env, { deviceId, email, password, registrationCode, registrationIp, profile: body });
  const errorStatuses = {
    account_banned: 403, device_banned: 403, registration_disabled: 409, registration_code_required: 400,
    email_already_bound: 409, invalid_registration_code: 409,
  };
  return json(result, result.ok ? 200 : errorStatuses[result.error]);
}
