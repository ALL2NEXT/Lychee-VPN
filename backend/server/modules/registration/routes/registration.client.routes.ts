import type { Env } from "../../../infrastructure/runtime/env.ts";
import { normalizeClientIp } from "../../../infrastructure/http/client-ip.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { cleanText } from "../../../shared/values.ts";
import { newPasswordError, normalizeAccountEmail, readPassword } from "../../account/index.ts";
import { authError, consumeEnrollment, emailCodeHash, limitRegistration, mailAvailable, readAuthInput, throttled } from "../../auth/index.ts";
import { normalizeDeviceId } from "../../device/index.ts";
import { normalizeRegistrationCode } from "../domain/registration.domain.ts";
import { registerAccount } from "../application/registration.service.ts";

export async function handleRegistration(request: Request, env: Env) {
  const body = await readAuthInput(request.clone());
  const deviceId = normalizeDeviceId(body.deviceId);
  const email = normalizeAccountEmail(body.email);
  const password = readPassword(body.password);
  if (!deviceId || !email || !password) return authError("invalid_registration_credentials", 400);
  const limit = await limitRegistration(env, request, email, deviceId);
  if (limit) return throttled(limit);
  const passwordError = newPasswordError(password, email);
  if (passwordError) return authError(passwordError, 400);
  const proof = await consumeEnrollment(env, request, "register", email, deviceId, body.challenge);
  if (!proof) return authError("invalid_device_proof", 401);
  if (!mailAvailable(env)) return authError("mail_unavailable", 503);
  const codeHash = emailCodeHash(env, email, "register", body.emailCode);
  if (!codeHash) return authError("invalid_email_code", 400);
  const rawCode = cleanText(body.registrationCode);
  const registrationCode = normalizeRegistrationCode(rawCode);
  if (rawCode && !registrationCode) return json({ ok: false, error: "invalid_registration_code" }, 400);

  const registrationIp = normalizeClientIp(request.headers.get("CF-Connecting-IP") || "");
  const result = await registerAccount(env, { deviceId, email, password, registrationCode, registrationIp, profile: body, codeHash, proof });
  const errorStatuses = {
    account_banned: 403, device_banned: 403, registration_disabled: 409, registration_code_required: 400,
    invalid_email_code: 400, invalid_registration_code: 409, device_binding_conflict: 403,
  };
  return json(result, result.ok ? 200 : errorStatuses[result.error]);
}
