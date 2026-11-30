import type { Env } from "../infrastructure/runtime/env.ts";
import { isAdmin, resolveAdminBasePath } from "../infrastructure/http/admin-access.ts";
import { adminHtml } from "../admin-ui/app/render.ts";
import { corsHeaders, json } from "../infrastructure/http/responses.ts";
import { initializeUserSchema, USER_SCHEMA_VERSION } from "../infrastructure/storage/user-schema.ts";
import { handleAccount } from "./account-router.ts";
import { handleAdmin } from "./admin-router.ts";
import { handleClient, handleManagedSubscription } from "../modules/subscription/client.routes.ts";
import { handleAppUpdate } from "../modules/subscription/state.client.routes.ts";
import { handleClientNotifications } from "../modules/notification/notification.client.routes.ts";
import { handleProxyAppList } from "../modules/configuration/proxy-packages.routes.ts";

export async function dispatchBackendRequest(request: Request, env: Env) {
  try {
      if (request.method === "OPTIONS") {
        return new Response(null, { status: 204, headers: corsHeaders() });
      }

      const url = new URL(request.url);
      const path = url.pathname.replace(/\/+$/, "") || "/";
      const adminBasePath = resolveAdminBasePath(env.ADMIN_PATH);

      if (adminBasePath && path === adminBasePath && request.method === "GET") {
        return new Response(adminHtml(adminBasePath), {
          headers: {
            "content-type": "text/html; charset=utf-8",
            "cache-control": "no-store, no-cache, must-revalidate",
          },
        });
      }

      if (path === "/" || path === "/health") {
        const usersSchemaVersion = env.USERS_DB
          ? await initializeUserSchema(env)
          : null;
        return json({
          ok: true,
          service: env.SERVICE_NAME || "vpn-backend-worker",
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

      if (path === "/api/client" && request.method === "GET") {
        return handleClient(request, env);
      }

      if (path === "/api/app/update" && request.method === "GET") {
        return handleAppUpdate(env);
      }

      if (path.startsWith("/api/client/notifications")) {
        return handleClientNotifications(path, request, env);
      }

      if (path === "/api/app/proxy-packages" && request.method === "GET") {
        return handleProxyAppList(env);
      }

      if (path.startsWith("/api/subscription/") && request.method === "GET") {
        return handleManagedSubscription(path, request, env);
      }

      if (path.startsWith("/api/account/")) {
        return handleAccount(path, request, env);
      }

      if (adminBasePath && path.startsWith(`${adminBasePath}/api/`)) {
        const authorized = await isAdmin(request, env);
        if (!authorized) {
          return json({ error: "unauthorized" }, 401);
        }
        return handleAdmin(path.slice(adminBasePath.length), request, env);
      }

      return json({ error: "not_found" }, 404);
    } catch (error) {
      console.error(JSON.stringify({
        message: "request_failed",
        method: request.method,
        path: new URL(request.url).pathname,
        error: error instanceof Error ? error.message : String(error),
      }));
      return json({ error: "internal_error" }, 500);
    }
}
