import type { Env } from "../infrastructure/runtime/env.ts";
import { normalizeClientIp } from "../infrastructure/http/client-ip.ts";
import { json } from "../infrastructure/http/responses.ts";
import { AUTH_ENTRY_LIMITS } from "../shared/client-api.ts";
import { handleRegistration } from "../modules/registration/routes.ts";
import {
  handleAccountPassword, handleAccountLogin, handleAccountLoginComplete, handleAccountDelete, handleAccountDevices,
  handleAccountDeviceQuota, handleAccountDeviceRevoke, handleAccountDeviceRevokeOthers,
  handleAccountProfile, handleAccountSync,
} from "../modules/account/routes.ts";
import { rateLimitAuth, type AuthContext } from "../modules/session/index.ts";
import { handleSessionLogout, handleSessionRefresh } from "../modules/session/routes.ts";
import { handleMembershipActivation } from "../modules/membership/routes.ts";
import { handleTrafficReport } from "../modules/traffic/routes.ts";

export async function handleAccountEntry(path: string, request: Request, env: Env) {
  const limit = AUTH_ENTRY_LIMITS.get(path);
  if (request.method !== "POST" || !limit) return null;
  const retryAfter = await rateLimitAuth(env, path, env.requestIp ?? normalizeClientIp(request.headers.get("cf-connecting-ip")), limit);
  if (retryAfter) {
    const response = json({ ok: false, error: "rate_limited" }, 429);
    response.headers.set("Retry-After", String(retryAfter));
    return response;
  }
  if (path === "/api/account/login") return handleAccountLogin(request, env);
  if (path === "/api/account/login/complete") return handleAccountLoginComplete(request, env);
  if (path === "/api/account/register") return handleRegistration(request, env);
  return handleSessionRefresh(request, env);
}

export async function handleAccount(path: string, request: Request, env: Env, auth: AuthContext) {
  if (path === "/api/account/sync" && request.method === "POST") return handleAccountSync(request, env, auth);
  if (path === "/api/account/logout" && request.method === "POST") return handleSessionLogout(env, auth);
  if (path === "/api/account/activate-vip" && request.method === "POST") {
    return handleMembershipActivation(request, env, auth);
  }
  if (path === "/api/account/password" && request.method === "POST") {
    if (await rateLimitAuth(env,path,auth.uid,5)) return json({error:"rate_limited"},429);
    return handleAccountPassword(request, env, auth);
  }
  if (path === "/api/account/delete" && request.method === "POST") {
    return handleAccountDelete(request, env, auth);
  }
  if (path === "/api/account/profile" && request.method === "PATCH") {
    return handleAccountProfile(request, env, auth);
  }
  if (path === "/api/account/devices" && request.method === "POST") {
    return handleAccountDevices(env, auth);
  }
  if (path === "/api/account/devices/revoke" && request.method === "POST") {
    return handleAccountDeviceRevoke(request, env, auth);
  }
  if (path === "/api/account/devices/revoke-others" && request.method === "POST") {
    return handleAccountDeviceRevokeOthers(env, auth);
  }
  if (path === "/api/account/device-quota" && request.method === "POST") {
    return handleAccountDeviceQuota(env, auth);
  }
  if (path === "/api/account/report" && request.method === "POST") {
    return handleTrafficReport(request, env, auth);
  }

  return json({ error: "account_route_not_found" }, 404);
}
