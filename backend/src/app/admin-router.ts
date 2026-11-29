import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { handleAdminAccess } from "../modules/system-log/system-log.admin.routes.ts";
import { handleAdminSecurity } from "../modules/security/security.admin.routes.ts";
import { handleAdminNotifications } from "../modules/notification/notification.admin.routes.ts";
import { handleAdminAnalytics } from "../modules/analytics/analytics.admin.routes.ts";
import { handleAdminRegistrationCodes } from "../modules/registration/registration.admin.routes.ts";
import { handleAdminVipCodes } from "../modules/membership/membership.admin.routes.ts";
import { handleAdminUsers } from "../modules/account/account.admin.routes.ts";
import { handleAdminState } from "../modules/subscription/state.admin.routes.ts";

const handlers = [
  handleAdminAccess,
  handleAdminSecurity,
  handleAdminNotifications,
  handleAdminAnalytics,
  handleAdminRegistrationCodes,
  handleAdminVipCodes,
  handleAdminUsers,
  handleAdminState,
];

export async function handleAdmin(path: string, request: Request, env: Env) {
  for (const handler of handlers) {
    const response = await handler(path, request, env);
    if (response) return response;
  }
  return json({ error: "admin_route_not_found" }, 404);
}
