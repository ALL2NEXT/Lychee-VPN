import { ADMIN_CDN_PROXY_SYNC_PATH } from "../../../contracts/admin-api.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { plainObject } from "../../shared/values.ts";
import { normalizePublicBaseUrl } from "./download-link.ts";
import { writeAppSettings } from "./index.ts";
import { normalizeCdnProxySyncSettings } from "./settings.domain.ts";

export async function handleAdminCdnProxySync(path: string, request: Request, env: Env) {
  if (path !== ADMIN_CDN_PROXY_SYNC_PATH) return null;
  if (env.runtimePlatform !== "worker") return json({ error: "admin_route_not_found" }, 404);
  if (request.method !== "PUT") return null;
  const incoming: unknown = await request.json();
  try {
    if (!plainObject(incoming) || typeof incoming.syncKey !== "string" || !/^[a-f0-9]{64}$/.test(incoming.syncKey)) {
      throw new Error("invalid_download_proxy_sync");
    }
    const settings = normalizeCdnProxySyncSettings(incoming);
    if (settings.downloadMode === "cdn_proxy_url" &&
        !normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "")) {
      throw new Error("download_proxy_worker_public_url_not_configured");
    }
    await writeAppSettings(env, settings);
    return json({ ok: true, syncKey: incoming.syncKey });
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    return json({ ok: false, error: message }, 400);
  }
}
