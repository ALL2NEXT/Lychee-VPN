import { ADMIN_CDN_PROXY_SYNC_PATH } from "../../../contracts/admin-api.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { plainObject } from "../../shared/values.ts";
import { createDownloadResourceId, normalizePublicBaseUrl } from "./download-link.ts";
import { readDownloadProxyAuthorization, writeDownloadProxyAuthorization } from "./index.ts";
import { normalizeCdnProxySyncSettings } from "./settings.domain.ts";

export async function handleAdminCdnProxySync(path: string, request: Request, env: Env) {
  if (path !== ADMIN_CDN_PROXY_SYNC_PATH) return null;
  if (env.runtimePlatform !== "worker") return json({ error: "admin_route_not_found" }, 404);
  if (request.method !== "PUT") return null;
  const incoming: unknown = await request.json();
  const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
  try {
    if (!plainObject(incoming) || typeof incoming.enabled !== "boolean" ||
        typeof incoming.syncKey !== "string" || !/^[a-f0-9]{64}$/.test(incoming.syncKey) ||
        typeof incoming.expectedSyncKey !== "string" ||
        typeof incoming.publicBaseUrl !== "string" ||
        (incoming.expectedSyncKey !== "" && !/^[a-f0-9]{64}$/.test(incoming.expectedSyncKey))) {
      throw new Error("invalid_download_proxy_sync");
    }
    if (!publicBaseUrl) throw new Error("download_proxy_worker_public_url_not_configured");
    if (normalizePublicBaseUrl(incoming.publicBaseUrl) !== publicBaseUrl) {
      throw new Error("download_proxy_public_base_mismatch");
    }
    const current = await readDownloadProxyAuthorization(env);
    if (incoming.syncKey === current.syncKey) return json({ ok: true, syncKey: incoming.syncKey, publicBaseUrl });
    let authorization;
    if (incoming.enabled) {
      const settings = normalizeCdnProxySyncSettings({
        latestAppVersion: incoming.latestAppVersion,
        resourceMode: "remote",
        remoteSourceUrl: incoming.remoteSourceUrl,
        cdnEnabled: true,
      });
      const resourceId = await createDownloadResourceId(settings.latestAppVersion, settings.remoteSourceUrl);
      if (incoming.resourceId !== resourceId) throw new Error("invalid_download_proxy_sync");
      authorization = {
        enabled: true,
        latestAppVersion: settings.latestAppVersion,
        remoteSourceUrl: settings.remoteSourceUrl,
        resourceId,
        syncKey: incoming.syncKey,
      };
    } else {
      if (incoming.latestAppVersion !== "" || incoming.remoteSourceUrl !== "" || incoming.resourceId !== "") {
        throw new Error("invalid_download_proxy_sync");
      }
      authorization = {
        enabled: false, latestAppVersion: "", remoteSourceUrl: "", resourceId: "", syncKey: incoming.syncKey,
      };
    }
    if (incoming.expectedSyncKey !== current.syncKey) throw new Error("download_proxy_sync_conflict");
    await writeDownloadProxyAuthorization(env, authorization, current.syncKey);
    return json({ ok: true, syncKey: incoming.syncKey, publicBaseUrl });
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    return json({ ok: false, error: message, publicBaseUrl }, message === "download_proxy_sync_conflict" ? 409 : 400);
  }
}
