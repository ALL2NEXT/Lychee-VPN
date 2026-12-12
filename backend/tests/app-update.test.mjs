import { readFile } from "node:fs/promises";
import assert from "node:assert/strict";
import test from "node:test";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase, readUserSchemaVersion } from "../server/infrastructure/storage/user-schema.ts";
import { readAppUpdateRecord, writeAppSettings } from "../server/modules/configuration/index.ts";
import { normalizeAppUpdateSettings, normalizeSettings, normalizeSettingsPatch } from "../server/modules/configuration/settings.domain.ts";
import { handleAppUpdate } from "../server/app/client-configuration.ts";
import { createDownloadResourceId, resolveFinalDownloadUrl } from "../server/modules/configuration/download-link.ts";

const downloadUrl = "https://download.example.com/releases/lychee-vpn.apk";
const remoteSettings = {
  latestAppVersion: "2.0.0", resourceMode: "remote", remoteSourceUrl: downloadUrl, cdnEnabled: false,
};

test("serves only the configured version and final URL from the stable client update endpoint", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  const env = { USERS_DB };
  await initializeUserSchemaDatabase(USERS_DB);
  await writeAppSettings(env, remoteSettings);

  const response = await handleAppUpdate(env);
  assert.equal(response.status, 200);
  const result = await response.json();
  assert.deepEqual(result, { latestAppVersion: "2.0.0", appDownloadUrl: downloadUrl });
  assert.deepEqual(Object.keys(result).sort(), ["appDownloadUrl", "latestAppVersion"]);
});

test("requires numeric SemVer and a complete remote source while ignoring client-supplied distribution URLs", () => {
  for (const version of ["1.0", "1.0.0-rc.1", "v1.0.0", "01.0.0"]) {
    assert.throws(() => normalizeSettings({ ...remoteSettings, latestAppVersion: version }), /invalid_latest_app_version/);
  }
  assert.throws(() => normalizeSettings({ ...remoteSettings, remoteSourceUrl: "javascript:alert(1)" }), /invalid_remote_source_url/);
  assert.throws(() => normalizeSettingsPatch({ ...remoteSettings, remoteSourceUrl: "" }), /incomplete_app_update_config/);
  const patch = normalizeSettingsPatch({
    ...remoteSettings, appDownloadUrl: "https://untrusted.example/ignored.apk",
  });
  assert.equal(Object.hasOwn(patch, "appDownloadUrl"), false);
  assert.equal(patch.resourceMode, "remote");
  assert.equal(patch.remoteSourceUrl, downloadUrl);
});

test("CDN strategy is a boolean over the retained remote URL and keeps the client response contract", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  const env = { USERS_DB, runtimePlatform: "worker", DOWNLOAD_PROXY_PUBLIC_BASE_URL: "https://cdn.example.com" };
  await initializeUserSchemaDatabase(USERS_DB);
  const sourceUrl = "https://files.example.com/releases/lychee-vpn.apk?token=fixture";
  const resourceId = await createDownloadResourceId("2.0.0", sourceUrl);

  await writeAppSettings(env, { ...remoteSettings, remoteSourceUrl: sourceUrl, cdnEnabled: true });
  let result = await (await handleAppUpdate(env)).json();
  assert.deepEqual(result, {
    latestAppVersion: "2.0.0",
    appDownloadUrl: `https://cdn.example.com/download/v2.0.0/${resourceId}/lychee-vpn.apk`,
  });

  await writeAppSettings(env, { ...remoteSettings, remoteSourceUrl: sourceUrl, cdnEnabled: false });
  result = await (await handleAppUpdate(env)).json();
  assert.deepEqual(result, { latestAppVersion: "2.0.0", appDownloadUrl: sourceUrl });
});

test("managed distribution requires the current object to match trusted validation and publication evidence", async () => {
  const certificate = "a".repeat(64);
  const settings = normalizeAppUpdateSettings({
    latestAppVersion: "2.0.0", resourceMode: "managed", remoteSourceUrl: "", cdnEnabled: false,
    managedResourceKey: "v2.0.0/lychee-vpn.apk", managedSha256: "b".repeat(64),
  });
  const object = { key: settings.managedResourceKey, size: 100, uploadedAt: "2026-12-01T00:00:00.000Z", etag: "etag-1", identity: "r2-version-1" };
  const objectBinding = JSON.stringify([object.key, object.identity, object.etag, object.size]);
  object.validation = {
    policy: "apk-v2-v3-2:" + certificate, identity: objectBinding,
    result: { versionName: "2.0.0", versionCode: 20, packageName: "io.github.all2next.vpn", size: 100,
      sha256: settings.managedSha256, signatureSha256: certificate },
  };
  const env = {
    runtimePlatform: "linux", APK_PUBLIC_BASE_URL: "https://download.example.com",
    APK_SIGNING_CERT_SHA256: certificate,
    APK_STORAGE: { backend: "filesystem", async statObject(key) { return key === settings.managedResourceKey ? object : null; } },
  };
  assert.deepEqual(await resolveFinalDownloadUrl(settings, env), {
    url: "https://download.example.com/v2.0.0/lychee-vpn.apk", status: "ready",
  });
  object.identity = "r2-version-2";
  object.etag = "etag-2";
  assert.deepEqual(await resolveFinalDownloadUrl(settings, env), { url: "", status: "managed_publication_integrity_failed" });
  object.validation = {
    ...object.validation,
    identity: JSON.stringify([object.key, object.identity, object.etag, object.size]),
    publication: { identity: objectBinding, sha256: settings.managedSha256 },
  };
  assert.deepEqual(await resolveFinalDownloadUrl(settings, env), { url: "", status: "managed_publication_integrity_failed" });
  object.validation.publication = { identity: object.validation.identity, sha256: settings.managedSha256 };
  assert.deepEqual(await resolveFinalDownloadUrl(settings, env), {
    url: "https://download.example.com/v2.0.0/lychee-vpn.apk", status: "ready",
  });
  env.APK_STORAGE.statObject = async () => null;
  assert.deepEqual(await resolveFinalDownloadUrl(settings, env), { url: "", status: "managed_resource_unavailable" });
});

test("schema v43 migrates each v42 source mode and preserves conflicting or pending legacy data", async (t) => {
  const cases = [
    { mode: "direct_url", direct: "https://direct.example/app.apk", cdn: "https://cdn.example/app.apk", expectedMode: "remote", expectedSource: "https://direct.example/app.apk", expectedStatus: "remote_source_conflict" },
    { mode: "cdn_proxy_url", direct: "", cdn: "https://cdn.example/app.apk?sig=x", expectedMode: "remote", expectedSource: "https://cdn.example/app.apk?sig=x", expectedStatus: "" },
    { mode: "r2", direct: "", cdn: "", r2: "https://bucket.example/releases", expectedMode: "managed", expectedSource: "", expectedStatus: "managed_migration_pending" },
    { mode: "local_file", direct: "", cdn: "", local: "https://download.example.com", expectedMode: "managed", expectedSource: "", expectedStatus: "managed_migration_pending" },
  ];

  for (const entry of cases) {
    const USERS_DB = openSqliteDatabase(":memory:");
    t.after(() => USERS_DB.close());
    USERS_DB.database.exec(`CREATE TABLE app_schema_mb (component TEXT PRIMARY KEY, version INTEGER NOT NULL, applied_at TEXT NOT NULL);
      INSERT INTO app_schema_mb VALUES ('users', 42, '2026-12-01T00:00:00Z');
      CREATE TABLE app_update_settings (
        id INTEGER PRIMARY KEY, latest_app_version TEXT NOT NULL, download_mode TEXT NOT NULL,
        direct_url TEXT NOT NULL, cdn_source_url TEXT NOT NULL, r2_base_url TEXT NOT NULL,
        local_file_base_url TEXT NOT NULL, cdn_proxy_sync_key TEXT NOT NULL, updated_at TEXT NOT NULL
      );`);
    USERS_DB.database.prepare(`INSERT INTO app_update_settings VALUES (1, ?, ?, ?, ?, ?, ?, 'old-sync-key', '2026-12-01T00:00:00Z')`)
      .run("4.3.1", entry.mode, entry.direct || "", entry.cdn || "", entry.r2 || "", entry.local || "");
    await initializeUserSchemaDatabase(USERS_DB);
    const row = await USERS_DB.prepare(`SELECT latest_app_version AS version, resource_mode AS mode,
      remote_source_url AS source, cdn_enabled AS cdn, managed_resource_key AS managedKey,
      migration_status AS migrationStatus, migration_fallback_url AS fallback,
      migration_legacy_json AS legacy, cdn_proxy_sync_key AS syncKey FROM app_update_settings WHERE id = 1`).first();
    assert.equal(row.version, "4.3.1");
    assert.equal(row.mode, entry.expectedMode);
    assert.equal(row.source, entry.expectedSource);
    assert.equal(row.migrationStatus, entry.expectedStatus);
    assert.equal(row.syncKey, "");
    if (entry.expectedMode === "managed") {
      assert.equal(row.managedKey, "v4.3.1");
      assert.equal(row.fallback, entry.r2 || entry.local);
      assert.ok(row.legacy.includes(entry.mode));
    } else if (entry.expectedStatus) {
      assert.equal(row.legacy.includes(entry.cdn), true);
    }
  }
});

test("v44 SQL and the Linux migration preserve existing releases, active configuration and expired leases", async (t) => {
  const sql = await readFile(new URL("../migrations/users/0034_app_update_release_state.sql", import.meta.url), "utf8");
  for (const [platform, mode] of [["worker SQL", "remote"], ["linux migration", "managed"]]) {
    const USERS_DB = openSqliteDatabase(":memory:");
    t.after(() => USERS_DB.close());
    await initializeUserSchemaDatabase(USERS_DB);
    USERS_DB.database.exec(`
      ALTER TABLE app_update_settings DROP COLUMN remote_app_version;
      ALTER TABLE app_update_settings DROP COLUMN cdn_proxy_pending_sync_key;
      UPDATE app_schema_mb SET version = 43 WHERE component = 'users';
    `);
    await USERS_DB.prepare(`UPDATE app_update_settings SET latest_app_version = '4.3.1', resource_mode = ?,
      remote_source_url = ?, cdn_enabled = ?, managed_resource_key = ?, managed_operation_lock = 'old-lease',
      managed_operation_expires_at = 1, cdn_proxy_sync_key = 'previous-sync' WHERE id = 1`)
      .bind(mode, mode === "remote" ? downloadUrl : "", Number(mode === "remote"), mode === "managed" ? "v4.3.1/lychee-vpn.apk" : "").run();
    if (platform === "worker SQL") USERS_DB.database.exec(sql);
    else await initializeUserSchemaDatabase(USERS_DB);
    const row = await readAppUpdateRecord({ USERS_DB });
    assert.equal(await readUserSchemaVersion(USERS_DB), 44);
    assert.equal(row.latestAppVersion, "4.3.1");
    assert.equal(row.resourceMode, mode);
    assert.equal(row.remoteAppVersion, mode === "remote" ? "4.3.1" : "");
    assert.equal(row.remoteSourceUrl, mode === "remote" ? downloadUrl : "");
    assert.equal(row.cdnEnabled, mode === "remote");
    assert.equal(row.managedResourceKey, mode === "managed" ? "v4.3.1/lychee-vpn.apk" : "");
    assert.equal(row.cdnProxySyncKey, "previous-sync");
    assert.equal(row.pendingSyncKey, "");
  }
});
