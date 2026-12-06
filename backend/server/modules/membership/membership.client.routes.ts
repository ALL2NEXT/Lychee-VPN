import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import type { AuthContext } from "../session/index.ts";
import { normalizeVipActivationCode } from "./membership.domain.ts";
import { activateMembership } from "./membership.service.ts";

export async function handleMembershipActivation(request: Request, env: Env, auth: AuthContext) {
  const body = await readJsonObject(request);
  const code = normalizeVipActivationCode(body.code);
  if (!code) return json({ ok: false, error: "invalid_vip_activation_request" }, 400);

  const result = await activateMembership(env, auth, code);
  return json(result, result.ok ? 200 : 409);
}
