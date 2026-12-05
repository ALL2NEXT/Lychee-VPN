import { ADMIN_API_PREFIX } from "../../contracts/admin-api.ts";
import type { Env } from "../infrastructure/runtime/env.ts";
import { isAdmin, resolveAdminBasePath } from "../infrastructure/http/admin-access.ts";
import { renderAdminPage } from "./admin-ui.ts";
import { corsHeaders, json } from "../infrastructure/http/responses.ts";
import { initializeUserSchema, USER_SCHEMA_VERSION } from "../infrastructure/storage/user-schema.ts";
import { handleAccount } from "./account-router.ts";
import { isClientPath } from "../infrastructure/http/client-paths.ts";
import { handleAdmin } from "./admin-router.ts";
import { handleManagedSubscription } from "../modules/subscription/routes.ts";
import { handleClientConfiguration, handleAppUpdate } from "./client-configuration.ts";
import { handleClientNotifications } from "../modules/notification/routes.ts";
import { handleProxyAppList } from "../modules/configuration/routes.ts";
import { handleRegistration } from "../modules/registration/routes.ts";
import { authenticateClient, handleClientAuth, handlePublicAuth } from "../modules/auth/routes.ts";

export async function dispatchBackendRequest(request: Request, env: Env) {
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, "") || "/";
  try {
      if (request.method === "OPTIONS") {
        return new Response(null, { status: 204, headers: corsHeaders() });
      }

      const adminBasePath = resolveAdminBasePath(env.ADMIN_PATH);

      if (adminBasePath && path === adminBasePath && request.method === "GET") {
        return renderAdminPage(adminBasePath);
      }

      if (path === "/" || path === "/health") {
        const usersSchemaVersion = env.USERS_DB
          ? await initializeUserSchema(env)
          : null;
        return json({
          ok: true,
          service: env.SERVICE_NAME || "vpn-backend",
          bindings: {
            config: Boolean(env.CONFIG),
            usersDb: Boolean(env.USERS_DB),
            adminToken: Boolean(env.ADMIN_TOKEN),
          },
          database: {
            initialized: usersSchemaVersion === USER_SCHEMA_VERSION,
            schemaVersion: usersSchemaVersion,
          },
        });
      }

      if (adminBasePath && path.startsWith(`${adminBasePath}${ADMIN_API_PREFIX}/`)) {
        const authorized = await isAdmin(request, env);
        if (!authorized) {
          return json({ error: "unauthorized" }, 401);
        }
        return await handleAdmin(path.slice(adminBasePath.length), request, env);
      }

      if (isClientPath(path)) {
        if (path === "/api/app/update" && request.method === "GET") return await handleAppUpdate(env);
        if (path === "/api/app/proxy-packages" && request.method === "GET") return await handleProxyAppList(env);
        if (path === "/api/account/register" && request.method === "POST") return await handleRegistration(request, env);
        const publicAuth = await handlePublicAuth(path, request, env);
        if (publicAuth) return publicAuth;

        const auth = await authenticateClient(request, env);
        if (auth instanceof Response) return auth;
        if (path === "/api/client" && request.method === "GET") return await handleClientConfiguration(request, env, auth);
        if (path.startsWith("/api/client/notifications")) return await handleClientNotifications(path, request, env, auth);
        if (path.startsWith("/api/subscription/") && request.method === "GET") return await handleManagedSubscription(path, env, auth);
        if (path.startsWith("/api/account/")) return await handleAccount(path, request, env, auth);
        if (path.startsWith("/api/auth/")) return await handleClientAuth(path, request, env, auth);
      }

      return json({ error: "not_found" }, 404);
    } catch (error) {
      console.error(JSON.stringify({
        message: "request_failed",
        method: request.method,
        path,
        error: isClientPath(path) ? "client_request_failed" : error instanceof Error ? error.message : String(error),
      }));
      return json({ error: "internal_error" }, 500);
    }
}
