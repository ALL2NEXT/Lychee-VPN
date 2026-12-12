import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { proxyCdnDownload } from "../infrastructure/http/cdn-download-proxy.ts";
import type { DownloadSourceValidator } from "../infrastructure/http/cdn-download-proxy.ts";
import {
  createDownloadResourceId, normalizePublicBaseUrl, readAppUpdateRecord, readDownloadProxyAuthorization,
  resolveSourceUrl,
  type AppUpdateSettings, type ResourceSource, type SourceUrlResolution,
} from "../modules/configuration/index.ts";
import { parsePublicHttpUrl } from "../shared/public-http-url.ts";
import { APK_FILENAME } from "../shared/apk-branding.ts";

const VERSION_PATTERN = "(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)";
const DOWNLOAD_PATH_PATTERN = new RegExp(`^/download/v${VERSION_PATTERN}/([a-f0-9]{64})/([^/]+)$`);

export async function handlePublicApkDownload(request: Request, env: Env, context?: BackendExecutionContext) {
  if (request.method !== "GET" && request.method !== "HEAD") {
    return new Response(null, { status: 405, headers: { allow: "GET, HEAD", "cache-control": "no-store" } });
  }
  if (env.runtimePlatform !== "worker") return new Response(null, { status: 404 });

  const url = new URL(request.url);
  const match = DOWNLOAD_PATH_PATTERN.exec(url.pathname);
  if (!match) return new Response(null, { status: 404 });
  let filename = "";
  try { filename = decodeURIComponent(match[5]); } catch { return new Response(null, { status: 404 }); }
  if (filename !== APK_FILENAME || url.search || url.hash) return new Response(null, { status: 404 });

  const version = `${match[1]}.${match[2]}.${match[3]}`;
  const resourceId = match[4];
  const [settings, authorization] = await Promise.all([
    readAppUpdateRecord(env), readDownloadProxyAuthorization(env),
  ]);
  let source: SourceUrlResolution | null = null;
  let sourceUrl = "";
  let expectedValidator: DownloadSourceValidator | undefined;
  const ownPublication = settings.distributionStrategy === "cdn_proxy" &&
    settings.latestAppVersion === version && settings.resourceSource;
  if (ownPublication) {
    source = await resolveSourceUrl(settings, env);
    if (source.url && await createDownloadResourceId(settings, source) === resourceId) sourceUrl = source.url;
  }
  if (!sourceUrl && authorization.enabled && authorization.latestAppVersion === version &&
      authorization.resourceId === resourceId && authorization.sourceUrl) {
    sourceUrl = authorization.sourceUrl;
    source = {
      url: authorization.sourceUrl,
      status: "ready",
      resourceSource: authorization.resourceSource as ResourceSource,
      resourceIdentity: authorization.resourceIdentity,
      resourceSha256: authorization.resourceSha256,
      sourceEtag: authorization.sourceEtag,
      sourceSize: authorization.sourceSize,
      object: null,
    };
    const proxySettings: AppUpdateSettings = {
      resourceSource: authorization.resourceSource as ResourceSource,
      distributionStrategy: "cdn_proxy",
      latestAppVersion: version,
      remoteSourceUrl: authorization.resourceSource === "remote_url" ? authorization.sourceUrl : "",
      remoteAppVersion: version,
      managedResourceKey: authorization.resourceSource === "remote_url" ? "" : `v${version}/${APK_FILENAME}`,
      managedResourceIdentity: authorization.resourceIdentity,
      managedSha256: authorization.resourceSha256,
      migrationStatus: "",
      migrationFallbackUrl: "",
      migrationLegacyJson: "",
    };
    if (await createDownloadResourceId(proxySettings, source) !== resourceId) sourceUrl = "";
    if (authorization.resourceSource !== "remote_url") {
      expectedValidator = {
        etag: authorization.sourceEtag,
        size: authorization.sourceSize,
        lastModified: authorization.sourceLastModified,
      };
      if (!expectedValidator.etag || !expectedValidator.size || !expectedValidator.lastModified) sourceUrl = "";
    }
  }
  if (!sourceUrl) return new Response(null, { status: 404 });
  let parsedSource: URL;
  try { parsedSource = parsePublicHttpUrl(sourceUrl); } catch { return new Response(null, { status: 404 }); }
  if (parsedSource.hash) return new Response(null, { status: 404 });

  const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
  if (!publicBaseUrl) return new Response(JSON.stringify({ error: "download_proxy_unavailable" }), {
    status: 503,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
  const cacheKeyUrl = `${publicBaseUrl}/download/v${version}/${resourceId}/${APK_FILENAME}`;
  return proxyCdnDownload(request, sourceUrl, cacheKeyUrl, publicBaseUrl, env, context, {}, expectedValidator);
}
