import { ADMIN_CDN_PROXY_SYNC_PATH } from "../../../contracts/admin-api.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { probeDownloadSource } from "../../infrastructure/http/cdn-download-proxy.ts";
import { plainObject } from "../../shared/values.ts";
import { createDownloadResourceId, normalizePublicBaseUrl } from "./download-link.ts";
import { readDownloadProxyAuthorization, writeDownloadProxyAuthorization } from "./index.ts";
import { normalizeCdnProxySyncSettings } from "./settings.domain.ts";
import type { DownloadProxyAuthorization } from "./settings.types.ts";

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

    let authorization: DownloadProxyAuthorization;
    if (incoming.enabled) {
      const settings = normalizeCdnProxySyncSettings(incoming);
      const source = {
        url: settings.sourceUrl,
        status: "ready",
        resourceSource: settings.resourceSource,
        resourceIdentity: settings.resourceIdentity,
        resourceSha256: typeof incoming.resourceSha256 === "string" ? incoming.resourceSha256 : "",
        sourceEtag: "",
        sourceSize: Number(incoming.sourceSize),
        object: null,
      } as const;
      const managed = settings.resourceSource !== "remote_url";
      if (managed && (!/^[a-f0-9]{64}$/.test(source.resourceSha256) ||
          !Number.isSafeInteger(source.sourceSize) || source.sourceSize < 1 || !source.resourceIdentity)) {
        throw new Error("invalid_download_proxy_sync");
      }
      if (!managed && (source.resourceIdentity || source.resourceSha256 || source.sourceSize !== 0)) {
        throw new Error("invalid_download_proxy_sync");
      }
      const resourceId = await createDownloadResourceId({
        resourceSource: settings.resourceSource,
        distributionStrategy: "cdn_proxy",
        latestAppVersion: settings.latestAppVersion,
        remoteSourceUrl: settings.resourceSource === "remote_url" ? settings.sourceUrl : "",
        remoteAppVersion: settings.latestAppVersion,
        managedResourceKey: settings.resourceSource === "remote_url" ? "" : `v${settings.latestAppVersion}/lychee-vpn.apk`,
        managedResourceIdentity: settings.resourceIdentity,
        managedSha256: source.resourceSha256,
        migrationStatus: "",
        migrationFallbackUrl: "",
        migrationLegacyJson: "",
      }, source);
      if (incoming.resourceId !== resourceId) throw new Error("invalid_download_proxy_sync");

      let sourceEtag = "";
      let sourceLastModified = "";
      if (managed) {
        const validator = await probeDownloadSource(settings.sourceUrl, publicBaseUrl);
        if (!validator || validator.size !== source.sourceSize) throw new Error("download_proxy_source_validator_unavailable");
        sourceEtag = validator.etag;
        sourceLastModified = validator.lastModified;
      }
      authorization = {
        enabled: true,
        latestAppVersion: settings.latestAppVersion,
        sourceUrl: settings.sourceUrl,
        resourceSource: settings.resourceSource,
        resourceId,
        resourceIdentity: settings.resourceIdentity,
        resourceSha256: source.resourceSha256,
        sourceEtag,
        sourceLastModified,
        sourceSize: managed ? source.sourceSize : 0,
        syncKey: incoming.syncKey,
      };
    } else {
      const disabledValues = ["latestAppVersion", "sourceUrl", "resourceSource", "resourceId", "resourceIdentity",
        "resourceSha256", "sourceEtag", "sourceLastModified"];
      if (disabledValues.some((field) => incoming[field] !== "") || incoming.sourceSize !== 0) {
        throw new Error("invalid_download_proxy_sync");
      }
      authorization = {
        enabled: false,
        latestAppVersion: "",
        sourceUrl: "",
        resourceSource: "",
        resourceId: "",
        resourceIdentity: "",
        resourceSha256: "",
        sourceEtag: "",
        sourceLastModified: "",
        sourceSize: 0,
        syncKey: incoming.syncKey,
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
