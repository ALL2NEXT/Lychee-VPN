import { fileURLToPath } from "node:url";
import { build } from "esbuild";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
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
    latestAppVersion: "2.3.4", resourceSource: "remote_url", distributionStrategy: "cdn_proxy", remoteSourceUrl: SOURCE_URL,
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
    latestAppVersion: "2.3.4", resourceSource: "remote_url", distributionStrategy: "direct",
    remoteSourceUrl: "https://files.example.com/app.apk",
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

  const githubCalls = [];
  const githubDownload = await proxyCdnDownload(
    request, "https://github.com/ALL2NEXT/Lychee-VPN/releases/download/v4.4.3/lychee-vpn.apk",
    `${PUBLIC_BASE_URL}/cache/github-release`, PUBLIC_BASE_URL, { runtimePlatform: "worker" }, undefined,
    { fetch: async (address) => {
      githubCalls.push(address);
      if (address.startsWith("https://github.com/")) return new Response(null, {
        status: 302, headers: { location: "https://release-assets.githubusercontent.com/github-production-release-asset/fixture.apk?token=fixture" },
      });
      return new Response(Uint8Array.of(0x50, 0x4b, 0x03, 0x04), {
        headers: { "content-length": "4", "cache-control": "no-store" },
      });
    } },
  );
  assert.equal(githubDownload.status, 200);
  assert.equal(githubDownload.headers.get("content-length"), "4");
  assert.deepEqual([...new Uint8Array(await githubDownload.arrayBuffer())], [0x50, 0x4b, 0x03, 0x04]);
  assert.equal(githubCalls.length, 2);
  assert.ok(githubCalls[1].startsWith("https://release-assets.githubusercontent.com/"));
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
    async match(request) {
      if (!cached) return;
      if (!request.headers.has("range")) return new Response(cached.body.slice(), { headers: cached.headers });
      assert.equal(request.headers.get("range"), "bytes=1-2");
      const headers = new Headers(cached.headers);
      headers.set("content-range", "bytes 1-2/4");
      headers.set("content-length", "2");
      return new Response(cached.body.slice(1, 3), { status: 206, headers });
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
  assert.equal(full.headers.get("x-lychee-cache"), "MISS");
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
  assert.equal(range.headers.get("x-lychee-cache"), "HIT");
  assert.equal(range.headers.get("content-range"), "bytes 1-2/4");
  assert.deepEqual([...new Uint8Array(await range.arrayBuffer())], [0x4b, 0x03]);
  assert.equal(fetchCount, 1);
  const differentValidator = await proxyCdnDownload(
    new Request(PUBLIC_BASE_URL + "/download/test", { headers: { range: "bytes=1-2", "if-range": '"different"' } }),
    "https://files.example.com/releases/lychee-vpn.apk", PUBLIC_BASE_URL + "/cache/test", PUBLIC_BASE_URL,
    { runtimePlatform: "worker" }, undefined, { cache, now: () => 1_800_000_000_000 },
  );
  assert.equal(differentValidator.status, 200);
  assert.equal(differentValidator.headers.get("x-lychee-cache"), "HIT");
  assert.equal((await differentValidator.arrayBuffer()).byteLength, 4);
});

const url = PUBLIC_BASE_URL + "/download/test";
const unsignedSource = "https://files.example.com/releases/lychee-vpn.apk";
const proxy = (options, request = new Request(url), source = unsignedSource, context) =>
  proxyCdnDownload(request, source, PUBLIC_BASE_URL + "/cache/test", PUBLIC_BASE_URL,
    { runtimePlatform: "worker" }, context, options);

test("a slow or failing cache never accumulates the APK ahead of the download", async () => {
  const byteSize = 40 * 1024 * 1024;
  const chunkSize = 128 * 1024;
  const chunk = new Uint8Array(chunkSize);
  chunk.set([0x50, 0x4b]);
  let pulls = 0;
  let releaseCache;
  let cacheResponse;
  const gate = new Promise((resolve) => { releaseCache = resolve; });
  const tasks = [];
  const response = await proxy({
    cache: { async match() {}, async put(_key, candidate) {
      cacheResponse = candidate;
      await gate;
      await candidate.body.getReader().read();
    } },
    cacheWriteTimeoutMs: 10,
    fetch: async () => new Response(new ReadableStream({
      pull(controller) {
        if (pulls++ === byteSize / chunkSize) controller.close();
        else controller.enqueue(chunk);
      },
    }), { headers: { "content-type": "application/octet-stream", "content-length": String(byteSize) } }),
  }, new Request(url), unsignedSource, { waitUntil: (task) => tasks.push(task) });
  assert.equal(response.headers.get("x-lychee-cache"), "MISS");
  assert.ok(pulls <= 2);
  const reader = response.body.getReader();
  const first = await reader.read();
  assert.equal(first.value.byteLength, chunkSize);
  assert.ok(pulls <= 2, "a paused client must pace the upstream even if cache.put is blocked");
  await new Promise((resolve) => setTimeout(resolve, 30));
  releaseCache();
  let received = first.value.length;
  while (true) {
    const next = await reader.read();
    if (next.done) break;
    received += next.value.length;
  }
  await Promise.all(tasks);
  assert.equal(received, byteSize);
  assert.equal(cacheResponse.headers.get("content-length"), String(byteSize));

  const failed = await proxy({
    cache: { async match() { throw new Error("cache unavailable"); }, async put() { throw new Error("cache unavailable"); } },
    fetch: async () => new Response(Uint8Array.of(0x50, 0x4b), { headers: { "content-length": "2" } }),
  });
  assert.equal((await failed.arrayBuffer()).byteLength, 2);
});

test("Range preserves real origin status, retries a mismatched If-Range, and handles byte zero", async () => {
  const part = new Request(url, { headers: { range: "bytes=0-0", "if-range": '"live"' } });
  const initial = await proxy({
    fetch: async () => new Response(Uint8Array.of(0x50), {
      status: 206, headers: { "content-range": "bytes 0-0/4", "content-length": "1", etag: '"live"' },
    }),
  }, part);
  assert.equal(initial.status, 206);
  assert.equal((await initial.arrayBuffer()).byteLength, 1);

  let fetched = 0;
  const body = Uint8Array.of(0x50, 0x4b, 0x03, 0x04);
  const mismatch = await proxy({
    fetch: async (_url, init) => {
      fetched += 1;
      if (fetched === 1) return new Response(Uint8Array.of(0x50), {
        status: 206, headers: { "content-range": "bytes 0-0/4", "content-length": "1", etag: '"new"' },
      });
      assert.equal(init.headers.has("range"), false);
      assert.equal(init.headers.has("if-range"), false);
      return new Response(body, { headers: { "content-length": "4" } });
    },
  }, part);
  assert.equal(fetched, 2);
  assert.equal(mismatch.status, 200);
  assert.equal(mismatch.headers.has("accept-ranges"), false);
  assert.equal(mismatch.headers.get("x-lychee-cache"), "BYPASS");
  assert.equal((await mismatch.arrayBuffer()).byteLength, 4);

  const ignoringRange = await proxy({ fetch: async () => new Response(body) }, new Request(url, { headers: { range: "bytes=1-2" } }));
  assert.equal(ignoringRange.status, 200);
  assert.equal(ignoringRange.headers.has("content-range"), false);
  assert.equal((await ignoringRange.arrayBuffer()).byteLength, 4);
});

test("client cancellation and idle timeout cancel the upstream reader", async () => {
  let upstreamSignal;
  let cancellations = 0;
  const response = await proxy({
    fetch: async (_url, init) => {
      upstreamSignal = init.signal;
      return new Response(new ReadableStream({
        start(controller) { controller.enqueue(Uint8Array.of(0x50, 0x4b)); },
        cancel() { cancellations += 1; },
      }));
    },
  });
  await response.body.cancel("client closed");
  assert.equal(upstreamSignal.aborted, true);
  assert.equal(cancellations, 1);

  const stalled = await proxy({
    idleTimeoutMs: 12,
    fetch: async () => new Response(new ReadableStream({ cancel() { cancellations += 1; } })),
  });
  assert.equal(stalled.status, 504);
  assert.deepEqual(await stalled.json(), { error: "upstream_idle_timeout" });
  assert.equal(cancellations, 2);

  const beginning = await proxy({
    idleTimeoutMs: 12,
    fetch: async () => new Response(new ReadableStream({
      start(controller) { controller.enqueue(Uint8Array.of(0x50, 0x4b)); },
      cancel() { cancellations += 1; },
    })),
  });
  await assert.rejects(beginning.arrayBuffer(), /upstream_idle_timeout/);
  assert.equal(cancellations, 3);
});

test("cache eligibility respects size, upstream controls and the shortest signed lifetime", async () => {
  let writes = [];
  const time = 1_800_000_000_000;
  const cache = { async match() {}, async put(_request, response) {
    writes.push(response.headers.get("cache-control"));
    await response.arrayBuffer();
  } };
  for (const [source, headers] of [
    [unsignedSource + "?signature=private", { "content-length": "4" }],
    [unsignedSource, { "content-length": "4", "cache-control": "no-cache" }],
    [unsignedSource, { "content-length": "4", "set-cookie": "fixture" }],
    [unsignedSource, { "content-length": "4", vary: "Cookie" }],
    [unsignedSource, {}],
  ]) {
    const response = await proxy({ cache, now: () => time,
      fetch: async () => new Response(Uint8Array.of(0x50, 0x4b, 0x03, 0x04), { headers }),
    }, new Request(url), source);
    await response.arrayBuffer();
    assert.equal(response.headers.get("x-lychee-cache"), "BYPASS");
  }
  const oversized = await proxy({ cache,
    fetch: async () => new Response(Uint8Array.of(0x50, 0x4b), { headers: { "content-length": String(513 * 1024 * 1024) } }),
  });
  assert.equal(oversized.headers.get("x-lychee-cache"), "BYPASS");
  await oversized.body.cancel();
  assert.deepEqual(writes, []);

  const tasks = [];
  const redirect = await proxy({
    cache, now: () => time,
    fetch: async (address) => address.startsWith(unsignedSource)
      ? new Response(null, { status: 302, headers: { location: "https://assets.example.com/signed.apk?Sig=s&Expires=1800000030" } })
      : new Response(Uint8Array.of(0x50, 0x4b, 0x03, 0x04), {
        headers: { "content-length": "4", "cache-control": "max-age=600, s-maxage=40", age: "5" },
      }),
  }, new Request(url), unsignedSource, { waitUntil: (task) => tasks.push(task) });
  await redirect.arrayBuffer();
  await Promise.all(tasks);
  assert.equal(redirect.headers.get("x-lychee-cache"), "MISS");
  assert.deepEqual(writes, ["public, max-age=30"]);
});

test("workerd serves a fixed-length download and lets Cache API produce the 206", async (t) => {
  const { outputFiles: [module] } = await build({
    stdin: { resolveDir: fileURLToPath(new URL("../", import.meta.url)), contents: `
      import { proxyCdnDownload } from "./server/infrastructure/http/cdn-download-proxy.ts";
      export default { fetch(request, _, ctx) {
        const origin = new URL(request.url).origin;
        return proxyCdnDownload(request, "https://files.example.com/app.apk", origin + "/cached/app.apk", origin,
          { DOWNLOAD_PROXY_CACHE: caches.default }, ctx, {
            fetch: async () => new Response(Uint8Array.of(0x50, 0x4b, 0x03, 0x04), {
              headers: { "content-length": "4", "cache-control": "max-age=360", etag: '"native"' },
            }),
          });
      } };
    ` },
    bundle: true, platform: "browser", format: "esm", write: false,
  });
  const mf = new Miniflare(convertV4MiniflareOptions({
    cf: false, modules: true, script: module.text, compatibilityDate: "2026-08-14",
  }));
  t.after(() => mf.dispose());
  const request = "https://local-worker.test/download/app.apk";
  const full = await mf.dispatchFetch(request);
  assert.equal(full.headers.get("x-lychee-cache"), "MISS");
  assert.equal(full.headers.get("content-length"), "4");
  assert.deepEqual([...new Uint8Array(await full.arrayBuffer())], [0x50, 0x4b, 0x03, 0x04]);

  let nativeRange;
  for (let attempt = 0; attempt < 5; attempt += 1) {
    const response = await mf.dispatchFetch(request, { headers: { range: "bytes=1-2", "if-range": '"native"' } });
    if (response.headers.get("x-lychee-cache") === "HIT") {
      nativeRange = response;
      break;
    }
    await response.arrayBuffer();
    await new Promise((resolve) => setTimeout(resolve, 40));
  }
  assert.ok(nativeRange, "the runtime cache should serve the stored response slice");
  assert.equal(nativeRange.status, 206);
  assert.equal(nativeRange.headers.get("content-length"), "2");
  assert.equal(nativeRange.headers.get("content-range"), "bytes 1-2/4");
  assert.deepEqual([...new Uint8Array(await nativeRange.arrayBuffer())], [0x4b, 0x03]);
});
