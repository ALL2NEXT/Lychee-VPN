import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import type { ClientAuth } from "../shared/client-auth.ts";
import { handleAccountSync, handleAccountDelete, handleAccountProfile } from "../modules/account/routes.ts";
import { handleMembershipActivation } from "../modules/membership/routes.ts";
import { handleSecurityReport } from "../modules/security/routes.ts";
import { handleTrafficReport } from "../modules/traffic/routes.ts";

export async function handleAccount(path: string, request: Request, env: Env, auth: ClientAuth) {
  if (path === "/api/account/sync" && request.method === "POST") {
    return handleAccountSync(request, env, auth);
  }
  if (path === "/api/account/activate-vip" && request.method === "POST") {
    return handleMembershipActivation(request, env, auth);
  }
  if (path === "/api/account/delete" && request.method === "POST") {
    return handleAccountDelete(request, env, auth);
  }
  if (path === "/api/account/profile" && request.method === "PATCH") {
    return handleAccountProfile(request, env, auth);
  }
  if (path === "/api/account/security-report" && request.method === "POST") {
    return handleSecurityReport(request, env, auth);
  }
  if (path === "/api/account/report" && request.method === "POST") {
    return handleTrafficReport(request, env, auth);
  }

  return json({ error: "account_route_not_found" }, 404);
}
