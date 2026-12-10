import assert from "node:assert/strict";
import test from "node:test";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import { writeAppSettings } from "../server/modules/configuration/index.ts";
import { normalizeSettings, normalizeSettingsPatch } from "../server/modules/configuration/settings.domain.ts";
import { handleAppUpdate } from "../server/app/client-configuration.ts";
import { createDownloadResourceId } from "../server/modules/configuration/download-link.ts";

const downloadUrl = "https://download.example.com/latest/lychee-vpn.apk";
const updateSettings = {
  latestAppVersion: "2.0.0",
  downloadMode: "direct_url",
  directUrl: downloadUrl,
  cdnSourceUrl: "",
  r2BaseUrl: "",
  localFileBaseUrl: "",
};

test("serves the configured version and download URL from the update endpoint", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  const env = { USERS_DB };
  await initializeUserSchemaDatabase(USERS_DB);
  await writeAppSettings(env, updateSettings);

  const response = await handleAppUpdate(env);
  assert.equal(response.status, 200);
  const result = await response.json();
  assert.deepEqual(result, { latestAppVersion: "2.0.0", appDownloadUrl: downloadUrl });
  assert.deepEqual(Object.keys(result).sort(), ["appDownloadUrl", "latestAppVersion"]);
});

test("requires an exact numeric SemVer for new update settings", () => {
  assert.throws(() => normalizeSettings({ latestAppVersion: "1.0", downloadMode: "direct_url", directUrl: downloadUrl }), /invalid_latest_app_version/);
  assert.throws(() => normalizeSettings({ latestAppVersion: "1.0.0-rc.1", downloadMode: "direct_url", directUrl: downloadUrl }), /invalid_latest_app_version/);
  assert.throws(() => normalizeSettings({ latestAppVersion: "v1.0.0", downloadMode: "direct_url", directUrl: downloadUrl }), /invalid_latest_app_version/);
  assert.throws(() => normalizeSettings({ latestAppVersion: "01.0.0", downloadMode: "direct_url", directUrl: downloadUrl }), /invalid_latest_app_version/);
  const patch = normalizeSettingsPatch({
    latestAppVersion: "1.0.0", downloadMode: "direct_url", directUrl: downloadUrl,
    cdnSourceUrl: "", r2BaseUrl: "", localFileBaseUrl: "", appDownloadUrl: "https://untrusted.example/ignored.apk",
  });
  assert.equal(Object.hasOwn(patch, "appDownloadUrl"), false);
});

test("resolves each download mode while keeping the client update response unchanged", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  const env = { USERS_DB, runtimePlatform: "worker", DOWNLOAD_PROXY_PUBLIC_BASE_URL: "https://cdn.example.com" };
  await initializeUserSchemaDatabase(USERS_DB);

  const cdnSourceUrl = "https://files.example.com/releases/lychee-vpn.apk?token=fixture";
  const cdnResourceId = await createDownloadResourceId("2.0.0", cdnSourceUrl);
  const configurations = [
    {
      downloadMode: "direct_url", directUrl: downloadUrl, cdnSourceUrl: "", r2BaseUrl: "", localFileBaseUrl: "",
      expectedUrl: downloadUrl,
    },
    {
      downloadMode: "cdn_proxy_url", directUrl: "", cdnSourceUrl, r2BaseUrl: "", localFileBaseUrl: "",
      expectedUrl: `https://cdn.example.com/download/v2.0.0/${cdnResourceId}/lychee-vpn.apk`,
    },
    {
      downloadMode: "r2", directUrl: "", cdnSourceUrl: "", r2BaseUrl: "https://r2.example.com/apks", localFileBaseUrl: "",
      expectedUrl: "https://r2.example.com/apks/v2.0.0/lychee-vpn.apk",
    },
    {
      downloadMode: "local_file", directUrl: "", cdnSourceUrl: "", r2BaseUrl: "", localFileBaseUrl: "https://download.example.com",
      expectedUrl: "https://download.example.com/v2.0.0/lychee-vpn.apk",
    },
  ];

  for (const config of configurations) {
    await writeAppSettings(env, {
      latestAppVersion: "2.0.0", downloadMode: config.downloadMode, directUrl: config.directUrl,
      cdnSourceUrl: config.cdnSourceUrl, r2BaseUrl: config.r2BaseUrl, localFileBaseUrl: config.localFileBaseUrl,
    });
    const response = await handleAppUpdate(env);
    assert.equal(response.status, 200);
    const result = await response.json();
    assert.deepEqual(result, { latestAppVersion: "2.0.0", appDownloadUrl: config.expectedUrl });
    assert.deepEqual(Object.keys(result).sort(), ["appDownloadUrl", "latestAppVersion"]);
  }
});
