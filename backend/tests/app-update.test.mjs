import assert from "node:assert/strict";
import test from "node:test";
import { normalizeSettings } from "../server/modules/configuration/settings.domain.ts";
import { handleAppUpdate } from "../server/app/client-configuration.ts";

const downloadUrl = "https://download.example.com/latest/lychee-vpn.apk";

test("serves the configured version and download URL from the update endpoint", async () => {
  const settings = { latestAppVersion: "2.0.0", appDownloadUrl: downloadUrl };
  const env = {
    CONFIG: {
      get: async (key) => key === "state:v1" ? { settings } : null,
    },
  };

  const response = await handleAppUpdate(env);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), settings);
});

test("requires an exact numeric SemVer for new update settings", () => {
  assert.throws(() => normalizeSettings({ latestAppVersion: "1.0", appDownloadUrl: downloadUrl }), /invalid_latest_app_version/);
  assert.throws(() => normalizeSettings({ latestAppVersion: "1.0.0-rc.1", appDownloadUrl: downloadUrl }), /invalid_latest_app_version/);
});
