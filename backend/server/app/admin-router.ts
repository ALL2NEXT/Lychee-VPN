import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { handleAdminAccess } from "../modules/system-log/routes.ts";
import { handleAdminSecurity } from "../modules/security/routes.ts";
import { handleAdminNotifications } from "../modules/notification/routes.ts";
import { handleAdminAnalytics } from "../modules/analytics/routes.ts";
import { handleAdminRegistrationCodes } from "../modules/registration/routes.ts";
import { handleAdminVipCodes } from "../modules/membership/routes.ts";
import { handleAdminUsers } from "../modules/account/routes.ts";
import { handleAdminSubscriptions } from "../modules/subscription/routes.ts";
import { handleAdminDevices } from "../modules/device/routes.ts";
import { handleAdminCdnProxySync, handleAdminGithubRelease, handleAdminManagedApks } from "../modules/configuration/routes.ts";
import { handleAdminState } from "./admin-state.ts";

const handlers = [
  handleAdminAccess,
  handleAdminSecurity,
  handleAdminDevices,
  handleAdminNotifications,
  handleAdminAnalytics,
  handleAdminRegistrationCodes,
  handleAdminVipCodes,
  handleAdminUsers,
  handleAdminSubscriptions,
  handleAdminCdnProxySync,
  handleAdminGithubRelease,
  handleAdminManagedApks,
  handleAdminState,
];

export async function handleAdmin(path: string, request: Request, env: Env) {
  for (const handler of handlers) {
    const response = await handler(path, request, env);
    if (response) return response;
  }
  return json({ error: "admin_route_not_found" }, 404);
}
