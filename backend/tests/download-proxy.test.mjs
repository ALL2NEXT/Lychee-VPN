import assert from "node:assert/strict";
import test from "node:test";
import { handlePublicApkDownload } from "../server/app/download-proxy.ts";
import { proxyCdnDownload } from "../server/infrastructure/http/cdn-download-proxy.ts";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import { createDownloadResourceId } from "../server/modules/configuration/download-link.ts";
import { writeAppSettings } from "../server/modules/configuration/index.ts";
import { parsePublicHttpUrl } from "../server/shared/public-http-url.ts";

const SOURCE_URL = "https://files.example.com/releases/lychee-vpn.apk?token=fixture";
const PUBLIC_BASE_URL = "https://cdn.example.com";

async function createCdnEnv(t) {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const env = { USERS_DB, runtimePlatform: "worker", DOWNLOAD_PROXY_PUBLIC_BASE_URL: PUBLIC_BASE_URL };
  await writeAppSettings(env, {
    latestAppVersion: "2.3.4", downloadMode: "cdn_proxy_url", directUrl: "", cdnSourceUrl: SOURCE_URL,
    r2BaseUrl: "", localFileBaseUrl: "",
  });
  const resourceId = await createDownloadResourceId("2.3.4", SOURCE_URL);
  return { env, resourceId };
}

test("CDN sources accept public HTTP URLs and reject IP literals and local hostnames", () => {
  assert.equal(parsePublicHttpUrl(SOURCE_URL).hostname, "files.example.com");
  for (const url of [
    "http://127.0.0.1/private.apk",
    "http://169.254.169.254/latest/meta-data",
    "http://[::1]/private.apk",
    "http://localhost/private.apk",
    "http://printer.local/private.apk",
    "https://files.example/private.apk",
  ]) {
    assert.throws(() => parsePublicHttpUrl(url), /invalid_cdn_source_url/);
  }
});

test("public APK route streams the configured file and forwards Range without client credentials", async (t) => {
  const { env, resourceId } = await createCdnEnv(t);
  const originalFetch = globalThis.fetch;
  const requests = [];
  globalThis.fetch = async (url, init) => {
    requests.push({ url, init });
    return new Response(Uint8Array.of(0x50, 0x4b, 0x03, 0x04), {
      status: 206,
      headers: {
        "content-range": "bytes 0-3/10", "content-length": "4", "content-type": "application/octet-stream",
        etag: '"fixture"', "accept-ranges": "bytes",
      },
    });
  };
  t.after(() => { globalThis.fetch = originalFetch; });

  const request = new Request(`${PUBLIC_BASE_URL}/download/v2.3.4/${resourceId}/lychee-vpn.apk`, {
    headers: { range: "bytes=0-3", "if-range": '"fixture"', authorization: "Bearer private", cookie: "session=private" },
  });
  const response = await handlePublicApkDownload(request, env);
  assert.equal(response.status, 206);
  assert.equal(response.headers.get("content-type"), "application/vnd.android.package-archive");
  assert.equal(response.headers.get("content-range"), "bytes 0-3/10");
  assert.equal(response.headers.get("content-disposition"), 'attachment; filename="lychee-vpn.apk"');
  assert.deepEqual([...new Uint8Array(await response.arrayBuffer())], [0x50, 0x4b, 0x03, 0x04]);
  assert.equal(requests.length, 1);
  assert.equal(requests[0].url, SOURCE_URL);
  assert.equal(requests[0].init.method, "GET");
  assert.equal(requests[0].init.headers.get("range"), "bytes=0-3");
  assert.equal(requests[0].init.headers.get("if-range"), '"fixture"');
  assert.equal(requests[0].init.headers.has("authorization"), false);
  assert.equal(requests[0].init.headers.has("cookie"), false);

  const wrongResource = await handlePublicApkDownload(
    new Request(`${PUBLIC_BASE_URL}/download/v2.3.4/${"0".repeat(64)}/lychee-vpn.apk`), env,
  );
  assert.equal(wrongResource.status, 404);
  assert.equal(requests.length, 1);
});

test("Linux runtime and non-current modes cannot serve the public proxy route", async (t) => {
  const { env, resourceId } = await createCdnEnv(t);
  const url = `${PUBLIC_BASE_URL}/download/v2.3.4/${resourceId}/lychee-vpn.apk`;
  assert.equal((await handlePublicApkDownload(new Request(url), { ...env, runtimePlatform: "linux" })).status, 404);
  await writeAppSettings(env, {
    latestAppVersion: "2.3.4", downloadMode: "direct_url", directUrl: "https://files.example.com/app.apk",
    cdnSourceUrl: SOURCE_URL, r2BaseUrl: "", localFileBaseUrl: "",
  });
  assert.equal((await handlePublicApkDownload(new Request(url), env)).status, 404);
});

test("redirects are revalidated and cannot target local services or loop into the proxy", async () => {
  let calls = 0;
  const request = new Request(`${PUBLIC_BASE_URL}/download/test`);
  const blockedRedirect = await proxyCdnDownload(
    request, SOURCE_URL, `${PUBLIC_BASE_URL}/cache/test`, PUBLIC_BASE_URL,
    { runtimePlatform: "worker" }, undefined,
    { fetch: async () => {
      calls += 1;
      return new Response(null, { status: 302, headers: { location: "http://127.0.0.1/admin" } });
    } },
  );
  assert.equal(blockedRedirect.status, 502);
  assert.deepEqual(await blockedRedirect.json(), { error: "upstream_redirect_rejected" });
  assert.equal(calls, 1);

  const selfLoop = await proxyCdnDownload(
    request, `${PUBLIC_BASE_URL}/download/v1.0.0/hash/lychee-vpn.apk`, `${PUBLIC_BASE_URL}/cache/test`,
    PUBLIC_BASE_URL, { runtimePlatform: "worker" }, undefined,
    { fetch: async () => { calls += 1; throw new Error("unexpected_fetch"); } },
  );
  assert.equal(selfLoop.status, 400);
  assert.equal(calls, 1);
});

test("HEAD requests preserve metadata without forwarding cookies or credentials", async () => {
  let requestOptions;
  const response = await proxyCdnDownload(
    new Request(`${PUBLIC_BASE_URL}/download/test`, { method: "HEAD", headers: { cookie: "private", authorization: "private" } }),
    SOURCE_URL, `${PUBLIC_BASE_URL}/cache/head`, PUBLIC_BASE_URL, { runtimePlatform: "worker" }, undefined,
    { fetch: async (_url, options) => {
      requestOptions = options;
      return new Response(null, { status: 200, headers: { "content-length": "100", "content-type": "application/octet-stream" } });
    } },
  );
  assert.equal(response.status, 200);
  assert.equal(response.headers.get("content-length"), "100");
  assert.equal(response.headers.get("content-type"), "application/vnd.android.package-archive");
  assert.equal(response.body, null);
  assert.equal(requestOptions.method, "HEAD");
  assert.equal(requestOptions.headers.has("cookie"), false);
  assert.equal(requestOptions.headers.has("authorization"), false);
});

test("full APK responses enter the bounded cache and cached byte ranges avoid another origin fetch", async () => {
  let fetchCount = 0;
  let cached = null;
  const cache = {
    async match() {
      return cached ? new Response(cached.body.slice(), { status: 200, headers: cached.headers }) : undefined;
    },
    async put(request, response) {
      cached = { key: request.url, body: new Uint8Array(await response.arrayBuffer()), headers: new Headers(response.headers) };
    },
  };
  const tasks = [];
  const context = { waitUntil(promise) { tasks.push(promise); } };
  const full = await proxyCdnDownload(
    new Request(`${PUBLIC_BASE_URL}/download/test`), "https://files.example.com/releases/lychee-vpn.apk",
    `${PUBLIC_BASE_URL}/cache/test`, PUBLIC_BASE_URL,
    { runtimePlatform: "worker" }, context,
    {
      cache,
      now: () => 1_800_000_000_000,
      fetch: async () => {
        fetchCount += 1;
        return new Response(Uint8Array.of(0x50, 0x4b, 0x03, 0x04), {
          status: 200,
          headers: { "content-length": "4", "content-type": "application/octet-stream", "cache-control": "public, max-age=600" },
        });
      },
    },
  );
  assert.deepEqual([...new Uint8Array(await full.arrayBuffer())], [0x50, 0x4b, 0x03, 0x04]);
  await Promise.all(tasks);
  assert.equal(cached.key, `${PUBLIC_BASE_URL}/cache/test`);
  assert.equal(cached.headers.get("cache-control"), "public, max-age=600");

  const range = await proxyCdnDownload(
    new Request(`${PUBLIC_BASE_URL}/download/test`, { headers: { range: "bytes=1-2" } }),
    "https://files.example.com/releases/lychee-vpn.apk", `${PUBLIC_BASE_URL}/cache/test`, PUBLIC_BASE_URL,
    { runtimePlatform: "worker" }, undefined,
    { cache, now: () => 1_800_000_000_000, fetch: async () => { fetchCount += 1; throw new Error("cache_miss"); } },
  );
  assert.equal(range.status, 206);
  assert.equal(range.headers.get("content-range"), "bytes 1-2/4");
  assert.deepEqual([...new Uint8Array(await range.arrayBuffer())], [0x4b, 0x03]);
  assert.equal(fetchCount, 1);
});
