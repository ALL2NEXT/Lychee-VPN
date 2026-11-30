import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observedFetch } from "../../../infrastructure/runtime/observability.ts";

const PROXY_APP_LIST_URL =
  "https://raw.githubusercontent.com/2dust/androidpackagenamelist/master/proxy.txt";

const MAX_PROXY_APP_LIST_BYTES = 1024 * 1024;

export async function readProxyAppList(env: Env) {
  let upstream;
  try {
    // 固定上游名单地址，只代理这一份资源，避免端点成为任意 URL 代理。
    upstream = await observedFetch(env, PROXY_APP_LIST_URL, {
      headers: {
        accept: "text/plain",
        "user-agent": "vpn-backend",
      },
      cf: { cacheTtl: 900, cacheEverything: true },
    });
  } catch (error) {
    console.error(JSON.stringify({
      message: "proxy_app_list_upstream_fetch_failed",
      error: error instanceof Error ? error.message : String(error),
    }));
    return { error: "proxy_app_list_unavailable" } as const;
  }

  if (!upstream.ok) {
    return { error: "proxy_app_list_upstream_failed" } as const;
  }

  const contentLength = Number.parseInt(upstream.headers.get("content-length") || "", 10);
  if (Number.isFinite(contentLength) && contentLength > MAX_PROXY_APP_LIST_BYTES) {
    return { error: "proxy_app_list_too_large" } as const;
  }

  let content;
  try {
    content = await upstream.text();
  } catch (error) {
    console.error(JSON.stringify({
      message: "proxy_app_list_upstream_read_failed",
      error: error instanceof Error ? error.message : String(error),
    }));
    return { error: "proxy_app_list_unavailable" } as const;
  }

  const byteLength = new TextEncoder().encode(content).byteLength;
  const hasPackageName = content.split(/\r?\n/).some((line) =>
    /^[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)*$/.test(line.trim()));
  if (byteLength > MAX_PROXY_APP_LIST_BYTES || !content.trim() || !hasPackageName) {
    return { error: "proxy_app_list_invalid" } as const;
  }

  return { content };
}
