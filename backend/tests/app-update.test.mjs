import assert from "node:assert/strict";
import test from "node:test";
import { normalizeSettings, publicAppUpdate } from "../server/modules/configuration/settings.domain.ts";
import { handleAppUpdate } from "../server/app/client-configuration.ts";

const downloadUrl = "https://download.example.com/latest/lychee-vpn.apk";

test("serves a numeric compatibility alias to legacy update checkers", () => {
  const settings = normalizeSettings({ latestAppVersion: "1.0.0", appDownloadUrl: downloadUrl });
  assert.deepEqual(publicAppUpdate(settings), {
    latestAppVersion: "27.0.0",
    appDownloadUrl: downloadUrl,
  });
  assert.deepEqual(publicAppUpdate(settings, true), {
    latestAppVersion: "1.0.0",
    appDownloadUrl: downloadUrl,
  });
});

test("serves the canonical SemVer only when the client identifies the new request format", async () => {
  const stored = {
    updatedAt: "2026-12-05T00:00:00Z",
    settings: { latestAppVersion: "1.0.0", appDownloadUrl: downloadUrl },
  };
  const env = {
    CONFIG: {
      get: async (key) => key === "chimera:state:v1" ? stored : null,
      put: async () => {},
    },
  };

  const legacyResponse = await handleAppUpdate(new Request("https://backend.test/api/app/update"), env);
  const currentResponse = await handleAppUpdate(
    new Request("https://backend.test/api/app/update?clientVersion=1.0.0"),
    env,
  );
  assert.equal((await legacyResponse.json()).latestAppVersion, "27.0.0");
  assert.equal((await currentResponse.json()).latestAppVersion, "1.0.0");
});

test("keeps historical CalVer settings unchanged on the legacy update route", () => {
  const settings = normalizeSettings({ latestAppVersion: "26.12.0", appDownloadUrl: downloadUrl });
  assert.equal(publicAppUpdate(settings).latestAppVersion, "26.12.0");
});

test("requires an exact numeric SemVer for new update settings", () => {
  assert.throws(() => normalizeSettings({ latestAppVersion: "1.0", appDownloadUrl: downloadUrl }), /invalid_latest_app_version/);
  assert.throws(() => normalizeSettings({ latestAppVersion: "1.0.0-rc.1", appDownloadUrl: downloadUrl }), /invalid_latest_app_version/);
});
