import assert from "node:assert/strict";
import test from "node:test";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import { isAdmin } from "../server/infrastructure/http/admin-access.ts";
import { createDownloadResourceId, createDownloadSyncKey } from "../server/modules/configuration/download-link.ts";
import { readAppUpdateRecord, readDownloadProxyAuthorization, writeAppSettings } from "../server/modules/configuration/index.ts";
import { handleAdminCdnProxySync } from "../server/modules/configuration/cdn-proxy-sync.routes.ts";
import { ADMIN_CDN_PROXY_SYNC_PATH } from "../contracts/admin-api.ts";
import { synchronizeDownloadSettingsWithWorker } from "../server/modules/configuration/download-proxy-sync.application.ts";

const WORKER_ADMIN_URL = "https://worker.example.com/hidden-admin/api/cdn-proxy-sync";
const PUBLIC_BASE_URL = "https://download.example.com";
const settings = {
  latestAppVersion: "3.4.5", resourceMode: "remote", remoteSourceUrl: "https://files.example.com/lychee-vpn.apk?token=fixture",
  cdnEnabled: true,
};

test("Linux sends only the remote proxy authorization and authenticates to the existing Worker admin route", async (t) => {
  const originalFetch = globalThis.fetch;
  let captured;
  globalThis.fetch = async (url, init) => {
    captured = { url, init, body: JSON.parse(init.body) };
    return Response.json({ ok: true, syncKey: captured.body.syncKey });
  };
  t.after(() => { globalThis.fetch = originalFetch; });

  const env = {
    runtimePlatform: "linux", DOWNLOAD_PROXY_PUBLIC_BASE_URL: PUBLIC_BASE_URL,
    DOWNLOAD_PROXY_WORKER_ADMIN_URL: WORKER_ADMIN_URL,
    DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN: "worker-admin-token",
  };
  const syncKey = await synchronizeDownloadSettingsWithWorker(env, settings, "");
  const resourceId = await createDownloadResourceId(settings.latestAppVersion, settings.remoteSourceUrl);
  assert.equal(captured.url, WORKER_ADMIN_URL);
  assert.equal(captured.init.method, "PUT");
  assert.equal(captured.init.redirect, "error");
  assert.equal(captured.init.headers.authorization, "Bearer worker-admin-token");
  assert.deepEqual(captured.body, {
    enabled: true, latestAppVersion: settings.latestAppVersion, remoteSourceUrl: settings.remoteSourceUrl,
    resourceId, expectedSyncKey: "", syncKey,
  });
  assert.equal(syncKey.length, 64);

  globalThis.fetch = async () => { throw new Error("worker_unavailable"); };
  await assert.rejects(synchronizeDownloadSettingsWithWorker(env, settings, ""), /download_proxy_worker_sync_failed/);
});

test("Worker sync route authorizes minimal Linux proxy state without overwriting its own update settings", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const env = {
    USERS_DB, ADMIN_PATH: "hidden-admin", ADMIN_TOKEN: "worker-admin-token", runtimePlatform: "worker",
    DOWNLOAD_PROXY_PUBLIC_BASE_URL: PUBLIC_BASE_URL,
  };
  const ownSettings = {
    latestAppVersion: "8.0.0", resourceMode: "remote", remoteSourceUrl: "https://own.example/app.apk", cdnEnabled: false,
  };
  await writeAppSettings(env, ownSettings);
  const ownBefore = await readAppUpdateRecord(env);

  const syncKey = await createDownloadSyncKey(settings, PUBLIC_BASE_URL, WORKER_ADMIN_URL);
  const resourceId = await createDownloadResourceId(settings.latestAppVersion, settings.remoteSourceUrl);
  const endpoint = "https://worker.example.com/hidden-admin/api/cdn-proxy-sync";
  const body = JSON.stringify({
    enabled: true, ...settings, resourceId, expectedSyncKey: "", syncKey,
  });
  const unauthorized = new Request(endpoint, { method: "PUT", headers: { "content-type": "application/json" }, body });
  assert.equal(await isAdmin(unauthorized, env), false);

  const authorized = new Request(endpoint, {
    method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" }, body,
  });
  assert.equal(await isAdmin(authorized, env), true);
  const response = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, authorized, env);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { ok: true, syncKey });
  assert.deepEqual(await readDownloadProxyAuthorization(env), {
    enabled: true, latestAppVersion: settings.latestAppVersion, remoteSourceUrl: settings.remoteSourceUrl, resourceId, syncKey,
  });
  assert.deepEqual(await readAppUpdateRecord(env), ownBefore);

  const disabledKey = await createDownloadSyncKey({ ...settings, resourceMode: "managed", cdnEnabled: false, remoteSourceUrl: "" }, PUBLIC_BASE_URL, WORKER_ADMIN_URL);
  const disabled = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, new Request(endpoint, {
    method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" },
    body: JSON.stringify({ enabled: false, latestAppVersion: "", remoteSourceUrl: "", resourceId: "", expectedSyncKey: syncKey, syncKey: disabledKey }),
  }), env);
  assert.equal(disabled.status, 200);
  assert.equal((await readDownloadProxyAuthorization(env)).enabled, false);

  const conflict = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, new Request(endpoint, {
    method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" },
    body: JSON.stringify({ enabled: false, latestAppVersion: "", remoteSourceUrl: "", resourceId: "", expectedSyncKey: syncKey, syncKey: "f".repeat(64) }),
  }), env);
  assert.equal(conflict.status, 409);
});
