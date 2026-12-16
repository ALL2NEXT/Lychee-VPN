import { ADMIN_API_PREFIX } from "../../contracts/admin-api.ts";
import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { isAdmin, resolveAdminBasePath } from "../infrastructure/http/admin-access.ts";
import { renderAdminPage } from "./admin-ui.ts";
import { corsHeaders, json } from "../infrastructure/http/responses.ts";
import { readUserSchemaVersion, USER_SCHEMA_VERSION } from "../infrastructure/storage/user-schema.ts";
import { handleAccount, handleAccountEntry } from "./account-router.ts";
import { handleAdmin } from "./admin-router.ts";
import { handleManagedSubscription } from "../modules/subscription/routes.ts";
import { handleClientConfiguration, handleAppUpdate, handleRegistrationSettings } from "./client-configuration.ts";
import { handleClientNotifications } from "../modules/notification/routes.ts";
import { handleProxyAppList } from "../modules/configuration/routes.ts";
import { authenticate } from "../middleware/authenticate.ts";
import { isProtectedClientPath } from "../shared/client-api.ts";
import { handlePublicApkDownload } from "./download-proxy.ts";

export async function dispatchBackendRequest(request: Request, env: Env, ctx?: BackendExecutionContext) {
  try {
      if (request.method === "OPTIONS") {
        return new Response(null, { status: 204, headers: corsHeaders() });
      }

      const url = new URL(request.url);
      const path = url.pathname.replace(/\/+$/, "") || "/";
      const adminBasePath = resolveAdminBasePath(env.ADMIN_PATH);

      if (adminBasePath && path === adminBasePath && request.method === "GET") {
        return renderAdminPage(adminBasePath);
      }

      if (path === "/" || path === "/health") {
        const usersSchemaVersion = env.USERS_DB
          ? await readUserSchemaVersion(env.USERS_DB)
          : null;
        return json({
          ok: true,
          service: env.SERVICE_NAME || "vpn-backend",
          bindings: {
            usersDb: Boolean(env.USERS_DB),
            subscriptionsDb: Boolean(env.SUBSCRIPTIONS_DB),
            activityDb: Boolean(env.ACTIVITY_DB),
            adminToken: Boolean(env.ADMIN_TOKEN),
          },
          database: {
            initialized: usersSchemaVersion === USER_SCHEMA_VERSION,
            schemaVersion: usersSchemaVersion,
          },
        });
      }

      if (path.startsWith("/download/")) {
        return await handlePublicApkDownload(request, env, ctx);
      }

      if (path === "/api/app/update" && request.method === "GET") {
        return await handleAppUpdate(env);
      }

      if (path === "/api/app/registration" && request.method === "GET") {
        return await handleRegistrationSettings(env);
      }

      if (path === "/api/app/proxy-packages" && request.method === "GET") {
        return await handleProxyAppList(env);
      }

      if (isProtectedClientPath(path)) {
        const entry = await handleAccountEntry(path, request, env);
        if (entry) return entry;

        const auth = await authenticate(request, env);
        if (auth instanceof Response) return auth;
        if (path === "/api/client" && request.method === "GET") {
          return await handleClientConfiguration(request, env, auth, ctx);
        }
        if (path === "/api/client/notifications" || path.startsWith("/api/client/notifications/")) {
          return await handleClientNotifications(path, request, env, auth);
        }
        if (path.startsWith("/api/subscription/") && request.method === "GET") {
          return await handleManagedSubscription(path, request, env, auth);
        }
        if (path.startsWith("/api/account/")) return await handleAccount(path, request, env, auth);
      }

      if (adminBasePath && path.startsWith(`${adminBasePath}${ADMIN_API_PREFIX}/`)) {
        const authorized = await isAdmin(request, env);
        if (!authorized) {
          return json({ error: "unauthorized" }, 401);
        }
        return await handleAdmin(path.slice(adminBasePath.length), request, env);
      }

      return json({ error: "not_found" }, 404);
    } catch (error) {
      if (error instanceof SyntaxError) return json({ error: "invalid_json" }, 400);
      console.error(JSON.stringify({
        message: "request_failed",
        method: request.method,
        path: new URL(request.url).pathname,
        error: error instanceof Error ? error.name : "Error",
      }));
      return json({ error: "internal_error" }, 500);
    }
}
