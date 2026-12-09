import assert from "node:assert/strict";
import test from "node:test";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import { writeAppSettings } from "../server/modules/configuration/index.ts";
import { normalizeSettings } from "../server/modules/configuration/settings.domain.ts";
import { handleAppUpdate } from "../server/app/client-configuration.ts";

const downloadUrl = "https://download.example.com/latest/lychee-vpn.apk";

test("serves the configured version and download URL from the update endpoint", async (t) => {
  const settings = { latestAppVersion: "2.0.0", appDownloadUrl: downloadUrl };
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  const env = { USERS_DB };
  await initializeUserSchemaDatabase(USERS_DB);
  await writeAppSettings(env, settings);

  const response = await handleAppUpdate(env);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), settings);
});

test("requires an exact numeric SemVer for new update settings", () => {
  assert.throws(() => normalizeSettings({ latestAppVersion: "1.0", appDownloadUrl: downloadUrl }), /invalid_latest_app_version/);
  assert.throws(() => normalizeSettings({ latestAppVersion: "1.0.0-rc.1", appDownloadUrl: downloadUrl }), /invalid_latest_app_version/);
});
