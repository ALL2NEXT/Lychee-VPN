import assert from "node:assert/strict";
import test from "node:test";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import { isAdmin } from "../server/infrastructure/http/admin-access.ts";
import { createDownloadResourceId, createDownloadSyncKey } from "../server/modules/configuration/download-link.ts";
import { readAppUpdateRecord, readDownloadProxyAuthorization, saveAdminAppSettings, writeAppSettings } from "../server/modules/configuration/index.ts";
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
    return Response.json({ ok: true, syncKey: captured.body.syncKey, publicBaseUrl: PUBLIC_BASE_URL });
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
    publicBaseUrl: PUBLIC_BASE_URL,
    enabled: true, latestAppVersion: settings.latestAppVersion, remoteSourceUrl: settings.remoteSourceUrl,
    resourceId, expectedSyncKey: "", syncKey,
  });
  assert.equal(syncKey.length, 64);

  globalThis.fetch = async () => { throw new Error("worker_unavailable"); };
  await assert.rejects(synchronizeDownloadSettingsWithWorker(env, settings, ""), /download_proxy_worker_sync_failed/);

  globalThis.fetch = async () => Response.json({ ok: true, syncKey, publicBaseUrl: "http://download.example.com" });
  await assert.rejects(synchronizeDownloadSettingsWithWorker(env, settings, ""), /download_proxy_public_base_mismatch/);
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
    enabled: true, ...settings, publicBaseUrl: PUBLIC_BASE_URL, resourceId, expectedSyncKey: "", syncKey,
  });
  const unauthorized = new Request(endpoint, { method: "PUT", headers: { "content-type": "application/json" }, body });
  assert.equal(await isAdmin(unauthorized, env), false);

  const authorized = new Request(endpoint, {
    method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" }, body,
  });
  assert.equal(await isAdmin(authorized, env), true);
  const response = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, authorized, env);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { ok: true, syncKey, publicBaseUrl: PUBLIC_BASE_URL });
  assert.deepEqual(await readDownloadProxyAuthorization(env), {
    enabled: true, latestAppVersion: settings.latestAppVersion, remoteSourceUrl: settings.remoteSourceUrl, resourceId, syncKey,
  });
  assert.deepEqual(await readAppUpdateRecord(env), ownBefore);

  const disabledKey = await createDownloadSyncKey({ ...settings, resourceMode: "managed", cdnEnabled: false, remoteSourceUrl: "" }, PUBLIC_BASE_URL, WORKER_ADMIN_URL);
  const disabled = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, new Request(endpoint, {
    method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" },
    body: JSON.stringify({ enabled: false, publicBaseUrl: PUBLIC_BASE_URL, latestAppVersion: "", remoteSourceUrl: "", resourceId: "", expectedSyncKey: syncKey, syncKey: disabledKey }),
  }), env);
  assert.equal(disabled.status, 200);
  assert.equal((await disabled.json()).publicBaseUrl, PUBLIC_BASE_URL);
  assert.equal((await readDownloadProxyAuthorization(env)).enabled, false);

  const conflict = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, new Request(endpoint, {
    method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" },
    body: JSON.stringify({ enabled: false, publicBaseUrl: PUBLIC_BASE_URL, latestAppVersion: "", remoteSourceUrl: "", resourceId: "", expectedSyncKey: syncKey, syncKey: "f".repeat(64) }),
  }), env);
  assert.equal(conflict.status, 409);

  const authorizationBeforeMismatch = await readDownloadProxyAuthorization(env);
  for (const mismatchedBase of ["http://download.example.com", "https://other.example.com", "https://download.example.com:8443"]) {
    const mismatch = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, new Request(endpoint, {
      method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" },
      body: JSON.stringify({ enabled: false, publicBaseUrl: mismatchedBase, latestAppVersion: "", remoteSourceUrl: "", resourceId: "",
        expectedSyncKey: syncKey, syncKey: disabledKey }),
    }), env);
    assert.equal(mismatch.status, 400);
    assert.deepEqual(await mismatch.json(), {
      ok: false, error: "download_proxy_public_base_mismatch", publicBaseUrl: PUBLIC_BASE_URL,
    });
    assert.deepEqual(await readDownloadProxyAuthorization(env), authorizationBeforeMismatch);
  }
});

test("an interrupted Linux save journals the Worker authorization and the next save reconciles it", async (t) => {
  const linux = openSqliteDatabase(":memory:");
  const worker = openSqliteDatabase(":memory:");
  t.after(() => { linux.close(); worker.close(); });
  await Promise.all([initializeUserSchemaDatabase(linux), initializeUserSchemaDatabase(worker)]);

  let failCommit = false;
  let failCompensation = false;
  const USERS_DB = {
    prepare(sql) {
      if (failCommit && sql.includes("SET latest_app_version = ?, resource_mode = 'remote'")) {
        return { bind: () => ({ run() { throw new Error("simulated_linux_write_failure"); } }) };
      }
      return linux.prepare(sql);
    },
    batch: linux.batch.bind(linux),
  };
  const env = {
    USERS_DB, runtimePlatform: "linux", DOWNLOAD_PROXY_PUBLIC_BASE_URL: PUBLIC_BASE_URL,
    DOWNLOAD_PROXY_WORKER_ADMIN_URL: WORKER_ADMIN_URL, DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN: "worker-admin-token",
  };
  const authorizations = [];
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url, init) => {
    const data = JSON.parse(init.body);
    authorizations.push(data.latestAppVersion);
    assert.equal(init.headers.authorization, "Bearer worker-admin-token");
    if (failCompensation && data.latestAppVersion === settings.latestAppVersion) throw new Error("simulated_connection_loss");
    return handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, new Request(url, init), {
      USERS_DB: worker, runtimePlatform: "worker", DOWNLOAD_PROXY_PUBLIC_BASE_URL: PUBLIC_BASE_URL,
    });
  };
  t.after(() => { globalThis.fetch = originalFetch; });

  await saveAdminAppSettings(env, settings);
  failCommit = true;
  failCompensation = true;
  await assert.rejects(saveAdminAppSettings(env, { ...settings, latestAppVersion: "4.0.0" }), /simulated_linux_write_failure/);
  const interrupted = await readAppUpdateRecord(env);
  const workerAfterFailure = await readDownloadProxyAuthorization({ USERS_DB: worker });
  assert.equal(interrupted.latestAppVersion, settings.latestAppVersion);
  assert.equal(workerAfterFailure.latestAppVersion, "4.0.0");
  assert.equal(interrupted.pendingSyncKey, workerAfterFailure.syncKey);

  failCommit = false;
  failCompensation = false;
  await saveAdminAppSettings(env, { ...settings, latestAppVersion: "4.0.1" });
  const saved = await readAppUpdateRecord(env);
  const synchronized = await readDownloadProxyAuthorization({ USERS_DB: worker });
  assert.deepEqual(authorizations, ["3.4.5", "4.0.0", "3.4.5", "3.4.5", "4.0.1"]);
  assert.equal(saved.pendingSyncKey, "");
  assert.equal(saved.latestAppVersion, "4.0.1");
  assert.equal(saved.cdnProxySyncKey, synchronized.syncKey);

  await saveAdminAppSettings(env, { ...settings, latestAppVersion: "4.0.1", cdnEnabled: false });
  assert.equal((await readDownloadProxyAuthorization({ USERS_DB: worker })).enabled, false);
  globalThis.fetch = async () => { throw new Error("Worker should not be called for a direct download"); };
  await saveAdminAppSettings(env, { ...settings, latestAppVersion: "4.0.2", cdnEnabled: false });
  assert.equal((await readAppUpdateRecord(env)).latestAppVersion, "4.0.2");
});
