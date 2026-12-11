import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { proxyCdnDownload } from "../infrastructure/http/cdn-download-proxy.ts";
import { createDownloadResourceId, normalizePublicBaseUrl, readAppUpdateRecord, readDownloadProxyAuthorization } from "../modules/configuration/index.ts";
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
  const ownRemote = settings.resourceMode === "remote" && settings.cdnEnabled &&
    settings.latestAppVersion === version && settings.remoteSourceUrl;
  const proxyRemote = authorization.enabled && authorization.latestAppVersion === version &&
    authorization.resourceId === resourceId && authorization.remoteSourceUrl;
  const ownResourceId = ownRemote ? await createDownloadResourceId(version, settings.remoteSourceUrl) : "";
  const sourceUrl = ownResourceId === resourceId ? settings.remoteSourceUrl : proxyRemote ? authorization.remoteSourceUrl : "";
  if (!sourceUrl) return new Response(null, { status: 404 });
  let source: URL;
  try { source = parsePublicHttpUrl(sourceUrl); } catch { return new Response(null, { status: 404 }); }
  if (source.hash) return new Response(null, { status: 404 });
  const expectedResourceId = await createDownloadResourceId(version, sourceUrl);
  if (resourceId !== expectedResourceId) return new Response(null, { status: 404 });

  const publicBaseUrl = normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "");
  if (!publicBaseUrl) return new Response(JSON.stringify({ error: "download_proxy_unavailable" }), {
    status: 503,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
  const cacheKeyUrl = `${publicBaseUrl}/download/v${version}/${resourceId}/${APK_FILENAME}`;
  return proxyCdnDownload(request, source.href, cacheKeyUrl, publicBaseUrl, env, context);
}
