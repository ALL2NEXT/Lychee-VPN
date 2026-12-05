import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import type { ClientAuth } from "../../shared/client-auth.ts";
import { normalizeVipActivationCode } from "./membership.domain.ts";
import { activateMembership } from "./membership.service.ts";

export async function handleMembershipActivation(request: Request, env: Env, auth: ClientAuth) {
  const body = await readJsonObject(request);
  const code = normalizeVipActivationCode(body.code);
  if (!code) return json({ ok: false, error: "invalid_vip_activation_request" }, 400);

  const result = await activateMembership(env, auth, code);
  const errorStatuses = { account_not_found: 404, account_banned: 403, invalid_or_used_vip_card: 409 };
  return json(result, result.ok ? 200 : errorStatuses[result.error]);
}
