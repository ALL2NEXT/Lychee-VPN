import assert from "node:assert/strict";
import test from "node:test";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import { isAdmin } from "../server/infrastructure/http/admin-access.ts";
import { createDownloadSyncKey } from "../server/modules/configuration/download-link.ts";
import { readAppUpdateRecord } from "../server/modules/configuration/index.ts";
import { handleAdminCdnProxySync } from "../server/modules/configuration/cdn-proxy-sync.routes.ts";
import { ADMIN_CDN_PROXY_SYNC_PATH } from "../contracts/admin-api.ts";
import { synchronizeDownloadSettingsWithWorker } from "../server/app/download-proxy-sync.ts";

const WORKER_ADMIN_URL = "https://worker.example.com/hidden-admin/api/cdn-proxy-sync";
const PUBLIC_BASE_URL = "https://download.example.com";
const settings = {
  latestAppVersion: "3.4.5", downloadMode: "cdn_proxy_url", directUrl: "https://direct.example.com/app.apk",
  cdnSourceUrl: "https://files.example.com/lychee-vpn.apk?token=fixture",
  r2BaseUrl: "https://r2.example.com", localFileBaseUrl: "https://local.example.com",
};

test("Linux sync sends the complete settings through the existing authenticated Worker admin route", async (t) => {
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
  const syncKey = await synchronizeDownloadSettingsWithWorker(env, settings);
  assert.equal(captured.url, WORKER_ADMIN_URL);
  assert.equal(captured.init.method, "PUT");
  assert.equal(captured.init.redirect, "error");
  assert.equal(captured.init.headers.authorization, "Bearer worker-admin-token");
  assert.equal(captured.body.syncKey, syncKey);
  assert.equal(syncKey.length, 64);
  for (const field of Object.keys(settings)) assert.equal(captured.body[field], settings[field]);

  globalThis.fetch = async () => { throw new Error("worker_unavailable"); };
  await assert.rejects(synchronizeDownloadSettingsWithWorker(env, settings), /download_proxy_worker_sync_failed/);
});

test("Worker sync route requires the existing admin token and stores the complete configuration", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const env = {
    USERS_DB, ADMIN_PATH: "hidden-admin", ADMIN_TOKEN: "worker-admin-token", runtimePlatform: "worker",
    DOWNLOAD_PROXY_PUBLIC_BASE_URL: PUBLIC_BASE_URL,
  };
  const syncKey = await createDownloadSyncKey(settings, PUBLIC_BASE_URL, WORKER_ADMIN_URL);
  const endpoint = "https://worker.example.com/hidden-admin/api/cdn-proxy-sync";
  const body = JSON.stringify({ ...settings, syncKey });
  const unauthorized = new Request(endpoint, {
    method: "PUT", headers: { "content-type": "application/json" }, body,
  });
  assert.equal(await isAdmin(unauthorized, env), false);

  const authorized = new Request(endpoint, {
    method: "PUT",
    headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" },
    body,
  });
  assert.equal(await isAdmin(authorized, env), true);
  const response = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, authorized, env);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { ok: true, syncKey });
  const stored = await readAppUpdateRecord(env);
  for (const field of Object.keys(settings)) assert.equal(stored[field], settings[field]);
});
