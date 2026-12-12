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
import { handlePublicApkDownload } from "../server/app/download-proxy.ts";

const WORKER_ADMIN_URL = "https://worker.example.com/hidden-admin/api/cdn-proxy-sync";
const PUBLIC_BASE_URL = "https://download.example.com";
const source = {
  url: "https://files.example.com/lychee-vpn.apk?token=fixture",
  status: "ready", resourceSource: "remote_url", resourceIdentity: "", resourceSha256: "",
  sourceEtag: "", sourceSize: 0, object: null,
};
const settings = {
  latestAppVersion: "3.4.5", resourceSource: "remote_url", distributionStrategy: "cdn_proxy",
  remoteSourceUrl: source.url, remoteAppVersion: "3.4.5", managedResourceKey: "", managedResourceIdentity: "",
  managedSha256: "", migrationStatus: "", migrationFallbackUrl: "", migrationLegacyJson: "",
};

function syncBody(syncKey, expectedSyncKey = "", overrides = {}) {
  return {
    enabled: true,
    publicBaseUrl: PUBLIC_BASE_URL,
    latestAppVersion: settings.latestAppVersion,
    sourceUrl: source.url,
    resourceSource: "remote_url",
    resourceId: "",
    resourceIdentity: "",
    resourceSha256: "",
    sourceEtag: "",
    sourceLastModified: "",
    sourceSize: 0,
    expectedSyncKey,
    syncKey,
    ...overrides,
  };
}

test("Linux authenticates to the existing Worker route and requires the Worker to confirm its own public base", async (t) => {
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
  const syncKey = await synchronizeDownloadSettingsWithWorker(env, settings, source, "");
  const resourceId = await createDownloadResourceId(settings, source);
  assert.equal(captured.url, WORKER_ADMIN_URL);
  assert.equal(captured.init.method, "PUT");
  assert.equal(captured.init.redirect, "error");
  assert.equal(captured.init.headers.authorization, "Bearer worker-admin-token");
  assert.deepEqual(captured.body, { ...syncBody(syncKey), resourceId });
  assert.equal(syncKey.length, 64);

  globalThis.fetch = async () => { throw new Error("worker_unavailable"); };
  await assert.rejects(synchronizeDownloadSettingsWithWorker(env, settings, source, ""), /download_proxy_worker_sync_failed/);

  globalThis.fetch = async () => Response.json({ ok: true, syncKey, publicBaseUrl: "http://download.example.com" });
  await assert.rejects(synchronizeDownloadSettingsWithWorker(env, settings, source, ""), /download_proxy_public_base_mismatch/);
});

test("Worker sync validates its configured public base before changing authorization and preserves Worker settings", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const env = {
    USERS_DB, ADMIN_PATH: "hidden-admin", ADMIN_TOKEN: "worker-admin-token", runtimePlatform: "worker",
    DOWNLOAD_PROXY_PUBLIC_BASE_URL: PUBLIC_BASE_URL,
  };
  const ownSettings = {
    latestAppVersion: "8.0.0", resourceSource: "remote_url", distributionStrategy: "direct",
    remoteSourceUrl: "https://own.example/app.apk",
  };
  await writeAppSettings(env, ownSettings);
  const ownBefore = await readAppUpdateRecord(env);

  const syncKey = await createDownloadSyncKey(settings, PUBLIC_BASE_URL, WORKER_ADMIN_URL, source);
  const resourceId = await createDownloadResourceId(settings, source);
  const endpoint = "https://worker.example.com/hidden-admin/api/cdn-proxy-sync";
  const body = JSON.stringify(syncBody(syncKey, "", { resourceId }));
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
    enabled: true, latestAppVersion: settings.latestAppVersion, sourceUrl: source.url,
    resourceSource: "remote_url", resourceId, resourceIdentity: "", resourceSha256: "",
    sourceEtag: "", sourceLastModified: "", sourceSize: 0, syncKey,
  });
  assert.deepEqual(await readAppUpdateRecord(env), ownBefore);

  const disabledSettings = { ...settings, distributionStrategy: "direct" };
  const disabledKey = await createDownloadSyncKey(disabledSettings, PUBLIC_BASE_URL, WORKER_ADMIN_URL, {
    ...source, url: "", status: "", resourceSource: "remote_url",
  });
  const disabled = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, new Request(endpoint, {
    method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" },
    body: JSON.stringify({ enabled: false, publicBaseUrl: PUBLIC_BASE_URL, latestAppVersion: "", sourceUrl: "",
      resourceSource: "", resourceId: "", resourceIdentity: "", resourceSha256: "", sourceEtag: "",
      sourceLastModified: "", sourceSize: 0, expectedSyncKey: syncKey, syncKey: disabledKey }),
  }), env);
  assert.equal(disabled.status, 200);
  assert.equal((await disabled.json()).publicBaseUrl, PUBLIC_BASE_URL);
  assert.equal((await readDownloadProxyAuthorization(env)).enabled, false);
  const revokedPath = `${PUBLIC_BASE_URL}/download/v${settings.latestAppVersion}/${resourceId}/lychee-vpn.apk`;
  assert.equal((await handlePublicApkDownload(new Request(revokedPath), env)).status, 404);

  const authorizationBeforeMismatch = await readDownloadProxyAuthorization(env);
  for (const mismatchedBase of ["http://download.example.com", "https://other.example.com", "https://download.example.com:8443"]) {
    const mismatch = await handleAdminCdnProxySync(ADMIN_CDN_PROXY_SYNC_PATH, new Request(endpoint, {
      method: "PUT", headers: { authorization: "Bearer worker-admin-token", "content-type": "application/json" },
      body: JSON.stringify({ enabled: false, publicBaseUrl: mismatchedBase, latestAppVersion: "", sourceUrl: "",
        resourceSource: "", resourceId: "", resourceIdentity: "", resourceSha256: "", sourceEtag: "",
        sourceLastModified: "", sourceSize: 0, expectedSyncKey: disabledKey, syncKey: "f".repeat(64) }),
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
      if (failCommit && sql.includes("SET latest_app_version = ?, resource_source = 'remote_url'")) {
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

  await saveAdminAppSettings(env, { ...settings, latestAppVersion: "4.0.1", distributionStrategy: "direct" });
  assert.equal((await readDownloadProxyAuthorization({ USERS_DB: worker })).enabled, false);
  globalThis.fetch = async () => { throw new Error("Worker should not be called for a direct download"); };
  await saveAdminAppSettings(env, { ...settings, latestAppVersion: "4.0.2", distributionStrategy: "direct" });
  assert.equal((await readAppUpdateRecord(env)).latestAppVersion, "4.0.2");
});
