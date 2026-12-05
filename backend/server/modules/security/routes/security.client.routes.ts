import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import type { ClientAuth } from "../../../shared/client-auth.ts";
import { normalizeFindingCodes } from "../domain/security.domain.ts";
import { submitSecurityReport } from "../application/security.service.ts";

export async function handleSecurityReport(request: Request, env: Env, auth: ClientAuth) {
  const body = await readJsonObject(request);
  const rawCodes = body.codes;
  if (!Array.isArray(rawCodes) || rawCodes.length < 1 || rawCodes.length > 20) {
    return json({ ok: false, error: "invalid_security_report" }, 400);
  }
  const codes = normalizeFindingCodes(rawCodes);
  if (!codes) return json({ ok: false, error: "invalid_security_finding_code" }, 400);
  return json(await submitSecurityReport(env, auth, codes));
}
