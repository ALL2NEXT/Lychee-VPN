import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { normalizeDeviceId } from "../device/index.ts";
import { normalizeVipActivationCode } from "./membership.domain.ts";
import { activateMembership } from "./membership.service.ts";

export async function handleMembershipActivation(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeDeviceId(body.deviceId);
  const code = normalizeVipActivationCode(body.code);
  if (!deviceId || !code) return json({ ok: false, error: "invalid_vip_activation_request" }, 400);

  const result = await activateMembership(env, deviceId, code);
  const errorStatuses = { account_not_found: 404, account_banned: 403, device_banned: 403, invalid_or_used_vip_card: 409 };
  return json(result, result.ok ? 200 : errorStatuses[result.error]);
}
