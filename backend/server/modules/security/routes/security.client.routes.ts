import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { normalizeDeviceId } from "../../device/index.ts";
import { normalizeFindingCodes } from "../domain/security.domain.ts";
import { submitSecurityReport } from "../application/security.service.ts";

export async function handleSecurityReport(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  const rawCodes = body.codes;
  if (!deviceId || !Array.isArray(rawCodes) || rawCodes.length < 1 || rawCodes.length > 20) {
    return json({ ok: false, error: "invalid_security_report" }, 400);
  }
  const codes = normalizeFindingCodes(rawCodes);
  if (!codes) return json({ ok: false, error: "invalid_security_finding_code" }, 400);
  const result = await submitSecurityReport(env, deviceId, codes);
  return json(result, result.ok ? 200 : 404);
}
