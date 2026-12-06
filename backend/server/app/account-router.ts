import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { handleRegistration } from "../modules/registration/routes.ts";
import { handleAccountLogin, handleAccountDelete, handleAccountDevices, handleAccountProfile } from "../modules/account/routes.ts";
import { handleMembershipActivation } from "../modules/membership/routes.ts";
import { handleSecurityReport } from "../modules/security/routes.ts";
import { handleTrafficReport } from "../modules/traffic/routes.ts";

export async function handleAccount(path: string, request: Request, env: Env) {
  if ((path === "/api/account/sync" || path === "/api/account/register") && request.method === "POST") {
    return handleRegistration(path, request, env);
  }
  if (path === "/api/account/login" && request.method === "POST") {
    return handleAccountLogin(request, env);
  }
  if (path === "/api/account/activate-vip" && request.method === "POST") {
    return handleMembershipActivation(request, env);
  }
  if (path === "/api/account/delete" && request.method === "POST") {
    return handleAccountDelete(request, env);
  }
  if (path === "/api/account/profile" && request.method === "PATCH") {
    return handleAccountProfile(request, env);
  }
  if (path === "/api/account/devices" && request.method === "POST") {
    return handleAccountDevices(request, env);
  }
  if (path === "/api/account/security-report" && request.method === "POST") {
    return handleSecurityReport(request, env);
  }
  if (path === "/api/account/report" && request.method === "POST") {
    return handleTrafficReport(request, env);
  }

  return json({ error: "account_route_not_found" }, 404);
}
