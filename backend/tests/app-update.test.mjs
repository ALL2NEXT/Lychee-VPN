import assert from "node:assert/strict";
import test from "node:test";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase, readUserSchemaVersion } from "../server/infrastructure/storage/user-schema.ts";
import { readAppUpdateRecord, writeAppSettings } from "../server/modules/configuration/index.ts";
import { normalizeAppUpdateSettings, normalizeSettings, normalizeSettingsPatch } from "../server/modules/configuration/settings.domain.ts";
import { handleAppUpdate } from "../server/app/client-configuration.ts";
import { createDownloadResourceId, createDownloadSyncKey, resolveDistributionUrl } from "../server/modules/configuration/download-link.ts";
import { evidenceFor, publicationBindingForObject } from "../server/modules/configuration/apk-storage/apk-verification.ts";
import { APK_FILENAME } from "../server/shared/apk-branding.ts";

const downloadUrl = "https://download.example.com/releases/lychee-vpn.apk";
const remoteSettings = {
  resourceSource: "remote_url", distributionStrategy: "direct", latestAppVersion: "2.0.0",
  remoteSourceUrl: downloadUrl,
};

test("serves only the configured version and resolved URL from the stable client update endpoint", async (t) => {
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
  const patch = normalizeSettingsPatch({ ...remoteSettings, appDownloadUrl: "https://untrusted.example/ignored.apk" });
  assert.equal(Object.hasOwn(patch, "appDownloadUrl"), false);
  assert.equal(patch.resourceSource, "remote_url");
  assert.equal(patch.remoteSourceUrl, downloadUrl);
});

function managedObject(source, version = "2.0.0") {
  const key = `v${version}/${APK_FILENAME}`;
  const scheme = source === "r2" ? "r2-binding-v1" : "linux-file-v1";
  const object = {
    backend: source,
    identityScheme: scheme,
    key,
    size: 100,
    uploadedAt: "2026-12-01T00:00:00.000Z",
    etag: `etag-${source}-1`,
    identity: `${source}-identity-1`,
  };
  const certificate = "a".repeat(64);
  const sha256 = "b".repeat(64);
  const result = { versionName: version, versionCode: 20, packageName: "io.github.all2next.vpn", size: 100,
    sha256, signatureSha256: certificate };
  object.validation = {
    ...evidenceFor(object, certificate, result),
    ...publicationBindingForObject(object, sha256),
  };
  return { object, certificate, sha256 };
}

function managedSettings(source, object, sha256, strategy = "direct") {
  return normalizeAppUpdateSettings({
    resourceSource: source,
    distributionStrategy: strategy,
    latestAppVersion: "2.0.0",
    remoteSourceUrl: "",
    managedResourceKey: object.key,
    managedResourceIdentity: object.identity,
    managedSha256: sha256,
  });
}

function sourceEnv(source, certificate, object) {
  const storage = { backend: source, async statObject(key) { return key === object.key ? object : null; } };
  return {
    runtimePlatform: "linux",
    APK_PUBLIC_BASE_URL: source === "local_file" ? "https://files.example.com" : "",
    R2_PUBLIC_BASE_URL: source === "r2" ? "https://r2.example.com" : "",
    APK_SIGNING_CERT_SHA256: certificate,
    APK_STORAGES: { [source]: storage },
  };
}

test("all three resource sources use either direct delivery or the shared CDN strategy", async () => {
  for (const source of ["remote_url", "r2", "local_file"]) {
    let object = null;
    let certificate = "";
    let sha256 = "";
    const env = { runtimePlatform: "linux" };
    let settings;
    if (source === "remote_url") {
      settings = normalizeAppUpdateSettings({ ...remoteSettings });
    } else {
      ({ object, certificate, sha256 } = managedObject(source));
      Object.assign(env, sourceEnv(source, certificate, object));
      settings = managedSettings(source, object, sha256);
    }

    const direct = await resolveDistributionUrl(settings, env, object);
    const directUrl = source === "remote_url" ? downloadUrl :
      `${source === "r2" ? env.R2_PUBLIC_BASE_URL : env.APK_PUBLIC_BASE_URL}/${object.key}`;
    assert.deepEqual(direct, { url: directUrl, status: "ready", source: direct.source });
    assert.equal(direct.source.resourceSource, source);

    const strategy = { ...settings, distributionStrategy: "cdn_proxy" };
    const publicBaseUrl = "https://cdn.example.com";
    const adminUrl = "https://worker-admin.example.com/";
    Object.assign(env, {
      DOWNLOAD_PROXY_PUBLIC_BASE_URL: publicBaseUrl,
      DOWNLOAD_PROXY_WORKER_ADMIN_URL: adminUrl,
      DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN: "configured",
    });
    const sourceResolution = direct.source;
    strategy.cdnProxySyncKey = await createDownloadSyncKey(strategy, publicBaseUrl, adminUrl, sourceResolution);
    const proxied = await resolveDistributionUrl(strategy, env, object);
    const resourceId = await createDownloadResourceId(strategy, sourceResolution);
    assert.equal(proxied.status, "ready");
    assert.equal(proxied.url, `${publicBaseUrl}/download/v2.0.0/${resourceId}/${APK_FILENAME}`);
    assert.equal(proxied.source.resourceSource, source);
  }
});

test("managed publications require matching object identity, trusted validation and publication bindings", async () => {
  const { object, certificate, sha256 } = managedObject("r2");
  const settings = managedSettings("r2", object, sha256);
  const env = sourceEnv("r2", certificate, object);
  assert.equal((await resolveDistributionUrl(settings, env)).status, "ready");

  object.identity = "r2-identity-2";
  object.etag = "etag-r2-2";
  assert.equal((await resolveDistributionUrl(settings, env)).status, "managed_publication_integrity_failed");
  object.identity = "r2-identity-1";
  object.etag = "etag-r2-1";
  object.validation.publication = { identity: "replaced", sha256 };
  object.validation.publicationBindings = { "r2-binding-v1": { identity: "replaced", sha256 } };
  assert.equal((await resolveDistributionUrl(settings, env)).status, "managed_publication_integrity_failed");

  object.validation = {
    ...evidenceFor(object, certificate, { ...object.validation.result }),
    ...publicationBindingForObject(object, sha256),
  };
  assert.equal((await resolveDistributionUrl(settings, env)).status, "ready");
  env.APK_STORAGES.r2.statObject = async () => null;
  assert.equal((await resolveDistributionUrl(settings, env)).status, "managed_resource_unavailable");
});

test("Worker runtime rejects unsupported local files without changing remote client API behavior", async () => {
  const { object, certificate, sha256 } = managedObject("local_file");
  const settings = managedSettings("local_file", object, sha256);
  const env = { runtimePlatform: "worker", APK_SIGNING_CERT_SHA256: certificate, APK_PUBLIC_BASE_URL: "https://files.example.com" };
  assert.equal((await resolveDistributionUrl(settings, env)).status, "apk_local_file_not_supported");
});

test("schema v45 migrates reliable legacy source markers and leaves unknown managed sources blocked", async (t) => {
  for (const [mode, legacy, expectedSource, expectedStrategy, expectedStatus] of [
    ["remote", "", "remote_url", "cdn_proxy", ""],
    ["managed", '{"downloadMode":"r2"}', "r2", "direct", ""],
    ["managed", '{"downloadMode":"local_file"}', "local_file", "direct", ""],
    ["managed", "", null, "direct", "resource_source_migration_pending"],
  ]) {
    const USERS_DB = openSqliteDatabase(":memory:");
    t.after(() => USERS_DB.close());
    USERS_DB.database.exec((await import("node:fs")).readFileSync(new URL("./support/users-v45.sql",import.meta.url),"utf8"));
    USERS_DB.database.exec(`ALTER TABLE app_update_settings ADD COLUMN resource_mode TEXT NOT NULL DEFAULT 'remote';
      ALTER TABLE app_update_settings ADD COLUMN cdn_enabled INTEGER NOT NULL DEFAULT 0;`);
    await USERS_DB.prepare(`UPDATE app_update_settings SET latest_app_version = '2.0.0', resource_mode = ?,
      remote_source_url = ?, cdn_enabled = 1, managed_resource_key = ?, migration_legacy_json = ?,
      migration_status = '' WHERE id = 1`).bind(
      mode,
      mode === "remote" ? downloadUrl : "",
      mode === "managed" ? "v2.0.0/lychee-vpn.apk" : "",
      legacy,
    ).run();
    await USERS_DB.prepare("UPDATE app_schema_mb SET version = 44 WHERE component = 'users'").run();
    await initializeUserSchemaDatabase(USERS_DB);
    const row = await readAppUpdateRecord({ USERS_DB });
    assert.equal(await readUserSchemaVersion(USERS_DB), 48);
    assert.equal(row.resourceSource, expectedSource);
    assert.equal(row.distributionStrategy, expectedStrategy);
    assert.equal(row.migrationStatus, expectedStatus);
    if (mode === "managed") assert.equal(row.remoteSourceUrl, "");
  }
});

test("remote update settings remain independent from the storage source selector", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  const env = { USERS_DB };
  await initializeUserSchemaDatabase(USERS_DB);
  await writeAppSettings(env, remoteSettings);
  const before = await readAppUpdateRecord(env);
  await assert.rejects(writeAppSettings(env, { ...remoteSettings, resourceSource: "r2" }), /managed_release_required/);
  assert.equal((await readAppUpdateRecord(env)).remoteSourceUrl, before.remoteSourceUrl);
});
