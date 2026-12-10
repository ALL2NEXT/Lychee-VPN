import assert from "node:assert/strict";
import test from "node:test";
import { fetchLatestGithubRelease, GithubReleaseError } from "../server/modules/configuration/github-release.api.ts";
import { handleAdminGithubRelease } from "../server/modules/configuration/github-release.routes.ts";
import { ADMIN_GITHUB_RELEASE_PATH } from "../contracts/admin-api.ts";

const apiResponse = (overrides = {}) => ({
  tag_name: "v4.3.1",
  assets: [{
    name: "lychee-vpn.apk",
    browser_download_url: "https://github.com/ALL2NEXT/Lychee-VPN/releases/download/v4.3.1/lychee-vpn.apk",
  }],
  published_at: "2026-12-01T00:00:00Z",
  html_url: "https://github.com/ALL2NEXT/Lychee-VPN/releases/tag/v4.3.1",
  draft: false,
  prerelease: false,
  body: "ignored response field",
  ...overrides,
});

function mockGithubFetch(t, handler) {
  const originalFetch = globalThis.fetch;
  const calls = [];
  let currentHandler = handler;
  globalThis.fetch = async (url, init) => {
    calls.push({ url: String(url), init });
    return currentHandler(url, init);
  };
  t.after(() => { globalThis.fetch = originalFetch; });
  calls.setHandler = nextHandler => { currentHandler = nextHandler; };
  return calls;
}

const quietEnv = { __systemLogRecordingSettings: null };

test("GitHub API uses a fixed official endpoint, required headers, timeout, and the optional token", async t => {
  const calls = mockGithubFetch(t, async () => Response.json(apiResponse()));
  const result = await fetchLatestGithubRelease({ ...quietEnv, GITHUB_TOKEN: "optional-token" }, "ALL2NEXT", "Lychee-VPN");

  assert.equal(calls[0].url, "https://api.github.com/repos/ALL2NEXT/Lychee-VPN/releases/latest");
  assert.equal(calls[0].init.method, "GET");
  assert.equal(calls[0].init.redirect, "error");
  assert.equal(calls[0].init.headers.get("accept"), "application/vnd.github+json");
  assert.equal(calls[0].init.headers.get("user-agent"), "Lychee-VPN-Admin");
  assert.equal(calls[0].init.headers.get("x-github-api-version"), "2022-11-28");
  assert.equal(calls[0].init.headers.get("authorization"), "Bearer optional-token");
  assert.ok(calls[0].init.signal);
  assert.equal(result.version, "4.3.1");
  assert.equal(result.selectedAsset.name, "lychee-vpn.apk");
  assert.equal(result.assets.length, 1);
});

test("current APK name has priority, official repository uses the branded APK name, and unmatched single APK is selected", async t => {
  const assets = [
    { name: "other.apk", browser_download_url: "https://github.com/o/r/releases/download/v1/other.apk" },
    { name: "lychee-vpn.apk", browser_download_url: "https://github.com/o/r/releases/download/v1/lychee-vpn.apk" },
    { name: "Source code.zip", browser_download_url: "https://github.com/o/r/archive/refs/tags/v1.zip" },
  ];
  const calls = mockGithubFetch(t, async () => Response.json(apiResponse({ tag_name: "1.2.3", assets })));
  const withCurrentName = await fetchLatestGithubRelease(quietEnv, "third-party", "vpn", "other.apk");
  assert.equal(withCurrentName.selectedAsset.name, "other.apk");
  const official = await fetchLatestGithubRelease(quietEnv, "ALL2NEXT", "Lychee-VPN");
  assert.equal(official.selectedAsset.name, "lychee-vpn.apk");

  const oneAsset = await fetchLatestGithubRelease(quietEnv, "third-party", "vpn", "missing.apk");
  assert.equal(oneAsset.selectedAsset, null);
  calls.setHandler(async () => Response.json(apiResponse({ tag_name: "1.2.3", assets: [assets[0]] })));
  const onlyAsset = await fetchLatestGithubRelease(quietEnv, "third-party", "vpn", "missing.apk");
  assert.equal(onlyAsset.selectedAsset.name, "other.apk");
});

test("multiple unmatched APKs require an explicit choice and source archives are never candidates", async t => {
  mockGithubFetch(t, async () => Response.json(apiResponse({ assets: [
    { name: "app-arm64.apk", browser_download_url: "https://github.com/o/r/releases/download/v1/app-arm64.apk" },
    { name: "app-universal.apk", browser_download_url: "https://github.com/o/r/releases/download/v1/app-universal.apk" },
    { name: "Source code.zip", browser_download_url: "https://github.com/o/r/archive/refs/tags/v1.zip" },
    { name: "Source code.tar.gz", browser_download_url: "https://github.com/o/r/archive/refs/tags/v1.tar.gz" },
  ] })));
  const result = await fetchLatestGithubRelease(quietEnv, "third-party", "vpn");
  assert.equal(result.selectedAsset, null);
  assert.deepEqual(result.assets.map(asset => asset.name), ["app-arm64.apk", "app-universal.apk"]);
});

test("drafts, prereleases, and invalid three-part SemVer tags are rejected", async t => {
  const calls = mockGithubFetch(t, async () => Response.json(apiResponse({ prerelease: true })));
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner", "repo"), error =>
    error instanceof GithubReleaseError && error.code === "github_release_not_found");

  calls.setHandler(async () => Response.json(apiResponse({ draft: true, prerelease: false })));
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner", "repo"), /github_release_not_found/);

  calls.setHandler(async () => Response.json(apiResponse({ tag_name: "v4.03.1", draft: false, prerelease: false })));
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner", "repo"), /github_release_invalid_version/);
});

test("missing APK, GitHub failures, and invalid repository inputs fail without building a user URL", async t => {
  const calls = mockGithubFetch(t, async () => Response.json(apiResponse({ assets: [] })));
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner", "repo"), /github_release_apk_not_found/);

  calls.setHandler(async () => new Response("not found", { status: 404 }));
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner", "repo"), /github_release_not_found/);

  calls.setHandler(async () => new Response("limited", { status: 403, headers: { "x-ratelimit-remaining": "0" } }));
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner", "repo"), /github_api_rate_limited/);
  calls.setHandler(async () => new Response("limited", { status: 429 }));
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner", "repo"), /github_api_rate_limited/);
  calls.setHandler(async () => { throw new Error("network_down"); });
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner", "repo"), /github_api_unreachable/);

  calls.setHandler(async () => Response.json(apiResponse()));
  const previousCount = calls.length;
  await assert.rejects(fetchLatestGithubRelease(quietEnv, "owner/path", "repo"), /invalid_github_repository/);
  assert.equal(calls.length, previousCount);
});

test("admin release route returns a compact candidate list from the official API", async t => {
  const calls = mockGithubFetch(t, async () => Response.json(apiResponse({ assets: [
    ...apiResponse().assets,
    { name: "Source code.zip", browser_download_url: "https://github.com/ALL2NEXT/Lychee-VPN/archive/refs/tags/v4.3.1.zip" },
  ] })));
  const response = await handleAdminGithubRelease(ADMIN_GITHUB_RELEASE_PATH, new Request("https://backend.test/api/github-release", {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ owner: "ALL2NEXT", repo: "Lychee-VPN" }),
  }), quietEnv);
  assert.equal(response.status, 200);
  const result = await response.json();
  assert.equal(result.version, "4.3.1");
  assert.equal(result.assets.length, 1);
  assert.equal(Object.hasOwn(result, "body"), false);
  assert.equal(calls[0].url, "https://api.github.com/repos/ALL2NEXT/Lychee-VPN/releases/latest");
});
