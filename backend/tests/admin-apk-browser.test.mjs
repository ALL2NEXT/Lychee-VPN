import { build } from "esbuild";
import { chromium } from "playwright-core";
import { mkdir } from "node:fs/promises";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { adminUiBundleText, buildAdminUi } from "../scripts/build-admin-ui.mjs";

async function renderAdmin() {
  await buildAdminUi();
  const { outputFiles: [bundle] } = await build({
    absWorkingDir: fileURLToPath(new URL("../", import.meta.url)),
    entryPoints: ["admin-ui/app/render.ts"], bundle: true, write: false, format: "esm",
    loader: { ".html": "text", ".css": "text" },
    plugins: [adminUiBundleText],
  });
  const { adminHtml } = await import("data:text/javascript;base64," + Buffer.from(bundle.text).toString("base64"));
  return adminHtml("/local-admin");
}

import assert from "node:assert/strict";
import { after, before, test } from "node:test";

const origin = "http://127.0.0.1:8765";
const admin = "/local-admin";
const endpoint = admin + "/api";
const managed = endpoint + "/managed-apks";
const oldSource = "https://github.com/ALL2NEXT/Lychee-VPN/releases/download/v4.4.3/lychee-vpn.apk";
const sampleUrl = "https://worker.example.com/download/v4.4.4/" + "6f".repeat(32) + "/lychee-vpn.apk";
const publication = { latestAppVersion: "4.4.4", resourceSource: "remote_url", distributionStrategy: "cdn_proxy",
  cdnProxyStatus: "ready", appDownloadUrl: sampleUrl };
const savedSettings = { ...publication, remoteAppVersion: "4.4.4", remoteSourceUrl: oldSource };
const verified = { versionName: "4.4.4", size: 130023424, uploadedAt: "2026-12-11T09:25:00+08:00",
  validationStatus: "verified", versionCode: 444, packageName: "io.github.all2next.vpn",
  sha256: "a9".repeat(32), signatureSha256: "60".repeat(32), downloadUrl: "https://downloads.example/v4.4.4/lychee-vpn.apk" };
const pending = { versionName: "4.4.3", size: 127926272, uploadedAt: "2026-12-10T16:09:00+08:00",
  validationStatus: "unverified", validationMessage: "apk_validation_required", downloadUrl: "https://downloads.example/v4.4.3/lychee-vpn.apk" };
const releasePublication = { ...publication, resourceSource: "r2", appDownloadUrl: verified.downloadUrl };
const inventory = {
  storage: { backend: "r2", status: "connected", uploadAvailable: true, validationAvailable: true, publishAvailable: true,
    fileCount: 2, usedBytes: 257949696, availableBytes: null, message: "" },
  publication, files: [verified, pending],
};
const fixtureFile = { name: "fixture.apk", mimeType: "application/vnd.android.package-archive", buffer: Buffer.alloc(128 * 1024) };
let html;
let browser;

before(async () => {
  html = await renderAdmin();
  const channels = process.env.APK_UI_BROWSER ? [process.env.APK_UI_BROWSER] : ["chrome", "msedge", undefined];
  for (const channel of channels) {
    try {
      browser = await chromium.launch({ channel, headless: true });
      return;
    } catch (error) {
      if (channel === channels.at(-1)) throw new Error("Install Chrome, Edge or run npx playwright-core install chromium.", { cause: error });
    }
  }
});
after(async () => { await browser?.close(); });

async function openPage(t, handler = async () => undefined) {
  const page = await browser.newPage({ viewport: { width: 1440, height: 1000 }, timezoneId: "Asia/Shanghai" });
  t.after(() => page.close());
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  t.after(() => assert.deepEqual(errors, []));
  const calls = [];
  await page.route(origin + "/**", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.pathname === admin + "/") return route.fulfill({ contentType: "text/html; charset=utf-8", body: html });
    const info = { method: request.method(), path: url.pathname, query: url.search, headers: await request.allHeaders() };
    if (info.headers["content-type"]?.startsWith("application/json")) info.body = request.postDataJSON();
    calls.push(info);
    const response = await handler(info);
    const defaultResponse = url.pathname === managed ? inventory
      : url.pathname === endpoint + "/state" ? { settings: savedSettings, subscriptionGroups: [] } : {};
    await route.fulfill(response ?? { json: defaultResponse }).catch((error) => {
      if (!/aborted|invalid interception|closed/i.test(error.message)) throw error;
    });
  });
  await page.goto(origin + admin + "/");
  return { page, calls };
}

async function login(page, password = "fixture-admin") {
  await page.locator("#adminPassword").fill(password);
  await page.locator("#loginForm button[type=submit]").click();
  await page.locator("#dashboard").waitFor();
}
async function openUpdate(page) {
  const tab = page.locator('[data-tab="update-management"]');
  if (!await tab.isVisible()) await page.locator('[data-nav-group="client-management"] > button').click();
  await tab.click();
  await page.locator(".app-update-page").waitFor();
}
async function openManaged(page) { await page.locator("#r2ResourceTab").click(); }
const row = (page, version) => page.locator("#managedApkRows tr").filter({ hasText: version });
const shown = (page, selector, visible = true) => page.locator(selector).waitFor({ state: visible ? "visible" : "hidden" });
const textIs = (page, selector, value) => page.waitForFunction(([selector, value]) =>
  document.querySelector(selector)?.textContent.includes(value), [selector, value]);
const requestCount = (calls, method, path) => calls.filter((call) => call.method === method && call.path === path).length;
const deferred = () => {
  let resolve;
  const promise = new Promise((done) => { resolve = done; });
  return { promise, resolve };
};

test("托管列表仅在已认证并进入面板后读取，401 清除读取状态并要求重新登录", async (t) => {
  let unauthorized = false;
  const { page, calls } = await openPage(t, ({ path }) => {
    if (path === managed && unauthorized) return { status: 401, json: { error: "unauthorized" } };
  });
  await shown(page, "#loginGate");
  await page.locator("#adminPassword").fill("fixture-admin");
  assert.equal(requestCount(calls, "GET", managed), 0);
  await login(page);
  await openUpdate(page);
  await shown(page, "#githubReleaseAssetPicker", false);
  await shown(page, "#managedMigrationNotice", false);
  await shown(page, "#githubReleaseStatus", false);
  assert.equal(requestCount(calls, "GET", managed), 0);

  await page.locator("#remoteUrlResourceTab").focus();
  await page.keyboard.press("ArrowRight");
  await row(page, "4.4.4").waitFor();
  assert.equal(await page.locator("#r2ResourceTab").getAttribute("aria-selected"), "true");
  assert.equal(await page.locator("#remoteUrlResourceTab").getAttribute("aria-selected"), "false");
  assert.equal(await page.evaluate(() => getComputedStyle(document.querySelector("#remoteUrlResourceTab")).backgroundColor)
    === await page.evaluate(() => getComputedStyle(document.querySelector("#r2ResourceTab")).backgroundColor), false);
  assert.equal(await page.evaluate(() => document.activeElement.id), "r2ResourceTab");
  await shown(page, "#remoteUrlResourcePanel", false);
  await shown(page, "[data-managed-apk-progress]", false);
  assert.equal(calls.find((call) => call.path === managed).headers.authorization, "Bearer fixture-admin");
  unauthorized = true;
  await page.locator("#refreshManagedApks").click();
  await shown(page, "#loginGate");
  await textIs(page, "#loginStatus", "管理员会话已失效，请重新登录");
  assert.equal(await page.locator("#managedStorageStatus").textContent(), "尚未读取");
});

test("退出取消请求，旧会话响应无法污染重新登录后的托管列表", async (t) => {
  const oldList = deferred();
  const oldStarted = deferred();
  const { page } = await openPage(t, ({ path, headers }) => {
    if (path === managed && headers.authorization === "Bearer old-token") {
      oldStarted.resolve();
      return oldList.promise;
    }
  });
  await login(page, "old-token");
  await openUpdate(page);
  await openManaged(page);
  await oldStarted.promise;
  await page.locator("[data-session-action=logout]").click();
  await shown(page, "#loginGate");
  assert.equal(await page.locator("#managedStorageStatus").textContent(), "尚未读取");
  await login(page, "new-token");
  await openUpdate(page);
  await openManaged(page);
  await row(page, "4.4.4").waitFor();
  oldList.resolve({ json: { ...inventory, files: [{ ...verified, versionName: "9.9.9" }] } });
  await textIs(page, "#managedStorageStatus", "已连接");
  assert.equal(await row(page, "9.9.9").count(), 0);
});

test("存储不可用时禁止点击、键盘和拖放上传，失败保留最近列表且标记过期", async (t) => {
  let mode = "unavailable";
  const { page, calls } = await openPage(t, ({ path }) => {
    if (path !== managed) return;
    if (mode === "unavailable") return { json: { ...inventory, files: [],
      storage: { ...inventory.storage, status: "unavailable", uploadAvailable: false, fileCount: null, usedBytes: null, message: "apk_storage_unavailable" } } };
    if (mode === "failed") return { status: 503, json: { error: "apk_storage_unavailable" } };
  });
  await login(page);
  await openUpdate(page);
  await openManaged(page);
  await textIs(page, "#managedStorageStatus", "读取失败");
  assert.equal(await page.locator("#managedStorageCount").textContent(), "—");
  assert.equal(await page.locator("#chooseManagedApk").isDisabled(), true);
  assert.equal(await page.locator("#managedApkFileInput").isDisabled(), true);
  const transfer = await page.evaluateHandle(() => {
    const transfer = new DataTransfer();
    transfer.items.add(new File(["test"], "fixture.apk"));
    return transfer;
  });
  await page.locator("#managedApkDropZone").dispatchEvent("drop", { dataTransfer: transfer });
  await page.locator("#managedApkDropZone").dispatchEvent("keydown", { key: "Enter" });
  assert.equal(requestCount(calls, "POST", managed + "/uploads"), 0);
  mode = "connected";
  await page.locator("#refreshManagedApks").click();
  await row(page, "4.4.4").waitFor();
  mode = "failed";
  await page.locator("#refreshManagedApks").click();
  await textIs(page, "#managedStorageMessage", "可能已过期");
  assert.equal(await row(page, "4.4.4").count(), 1);
  assert.equal(await row(page, "4.4.4").getByRole("button", { name: "发布", exact: true }).isDisabled(), true);
});

test("自动刷新只加载活动资源并保留远程草稿，GitHub 查询中也保留原表单", async (t) => {
  const releaseRequest = deferred();
  const queryStarted = deferred();
  const { page, calls } = await openPage(t, (info) => {
    if (info.path === endpoint + "/state" && info.query) return { json: { settings: { ...savedSettings, remoteAppVersion: "4.5.0" } } };
    if (info.path === endpoint + "/github-release") {
      queryStarted.resolve();
      return releaseRequest.promise;
    }
  });
  await page.clock.install();
  await login(page);
  await openUpdate(page);
  await page.locator("#settingsAutoSaveToggle").uncheck();
  await page.locator("#latestAppVersion").fill("9.0.0");
  await page.locator("#fetchGithubRelease").click();
  await queryStarted.promise;
  assert.equal(await page.locator("#fetchGithubRelease").isDisabled(), true);
  await page.locator("#dashboardRefreshButton").click();
  await page.locator("#dashboardRefreshButton:not([disabled])").waitFor();
  assert.equal(await page.locator("#latestAppVersion").inputValue(), "9.0.0");
  assert.equal(await page.locator("#fetchGithubRelease").isDisabled(), true);
  releaseRequest.resolve({ status: 502, json: { error: "github_api_unreachable" } });
  await textIs(page, "#githubReleaseStatus", "无法连接 GitHub");
  await openManaged(page);
  await row(page, "4.4.4").waitFor();
  await page.locator("#dashboardAutoRefreshToggle").check();
  const beforeRefresh = requestCount(calls, "GET", managed);
  const loaded = page.waitForResponse((response) => new URL(response.url()).pathname === managed);
  await page.clock.fastForward(30_000);
  await loaded;
  assert.equal(requestCount(calls, "GET", managed), beforeRefresh + 1);
  assert.equal(await page.locator("#r2ResourceTab").getAttribute("aria-selected"), "true");
  assert.equal(await page.locator("#currentAppSource").textContent(), "远程链接");
  assert.equal(await page.locator("#latestAppVersion").inputValue(), "9.0.0");
  assert.equal(requestCount(calls, "PUT", endpoint + "/state"), 0);
});

test("GitHub 版本与 APK URL 原子进入草稿保存，且仅在多个候选时显示选择器", async (t) => {
  const asset = (version, name = "lychee-vpn.apk") => ({
    name, browserDownloadUrl: "https://github.com/ALL2NEXT/Lychee-VPN/releases/download/v" + version + "/" + name,
  });
  const first = asset("4.4.5");
  let release = { version: "4.4.5", assets: [first], selectedAsset: first };
  const { page, calls } = await openPage(t, (info) => {
    if (info.path.endsWith("/github-release")) return { json: release };
    if (info.path.endsWith("/state") && info.method === "PUT") {
      return { json: { state: { settings: { ...publication, ...info.body.settings,
        remoteAppVersion: info.body.settings.latestAppVersion }, subscriptionGroups: [] } } };
    }
  });
  await login(page);
  await openUpdate(page);
  await textIs(page, "#githubVersionNotice", "与应用版本 4.4.4 不一致");
  await page.locator("#fetchGithubRelease").click();
  await textIs(page, "#settingsSaveStatus", "所有修改已保存");
  await page.waitForFunction(() => document.getElementById("currentAppVersion").textContent === "4.4.5");
  const writes = () => calls.filter((call) => call.path === endpoint + "/state" && call.method === "PUT");
  assert.equal(writes().length, 1);
  assert.equal(writes()[0].body.settings.latestAppVersion, "4.4.5");
  assert.equal(writes()[0].body.settings.remoteSourceUrl, first.browserDownloadUrl);
  await shown(page, "#githubReleaseAssetPicker", false);
  await page.locator("#fetchGithubRelease").click();
  await textIs(page, "#githubReleaseStatus", "已使用最新版本");
  assert.equal(writes().length, 1);

  release = { version: "4.4.6", selectedAsset: null, assets: [asset("4.4.6", "arm64.apk"), asset("4.4.6", "universal.apk")] };
  await page.locator("#fetchGithubRelease").click();
  await shown(page, "#githubReleaseAssetPicker");
  assert.equal(writes().length, 1);
  assert.equal(await page.locator("#latestAppVersion").inputValue(), "4.4.5");
  await page.locator("#githubReleaseAssetSelect").selectOption("1");
  await page.locator("#applyGithubReleaseAsset").click();
  await page.waitForFunction(() => document.getElementById("currentAppVersion").textContent === "4.4.6");
  assert.equal(writes().at(-1).body.settings.remoteSourceUrl, release.assets[1].browserDownloadUrl);
  await shown(page, "#githubReleaseAssetPicker", false);
  await page.locator("#settingsAutoSaveToggle").uncheck();
  await page.locator("#remoteSourceUrl").fill("https://files.example.com/v4.3.0/app.apk");
  await shown(page, "#githubVersionNotice", false);
  assert.equal(await page.locator("#fetchGithubRelease").isDisabled(), true);
  assert.equal(calls.find((call) => call.path.endsWith("/github-release")).headers.authorization, "Bearer fixture-admin");
});

test("上传进度与后端实测校验进度分开显示，失败、取消与完成独立反馈", async (t) => {
  let validation = deferred();
  let started = deferred();
  let index = 0;
  const { page, calls } = await openPage(t, (info) => {
    if (info.path === managed + "/uploads" && info.method === "POST") {
      index = 0;
      return { json: { uploadSession: "session-fixture", partSize: 64 * 1024 } };
    }
    if (info.path.startsWith(managed + "/uploads/parts/")) {
      assert.equal(info.headers.authorization, "Bearer fixture-admin");
      assert.equal(info.headers["content-type"], "application/octet-stream");
      assert.equal(info.headers["x-apk-upload-session"], "session-fixture");
      return { json: { partNumber: Number(info.path.split("/").at(-1)), etag: "fixture" } };
    }
    if (info.path === managed + "/uploads/validate") {
      if (++index === 1) return { json: { pending: true,
        progress: { checkedBytes: 64 * 1024, totalBytes: 128 * 1024, stage: "hashing" } } };
      started.resolve();
      return validation.promise;
    }
    if (info.path === managed + "/uploads" && info.method === "DELETE") {
      assert.equal(info.headers.authorization, "Bearer fixture-admin");
      return { json: { ok: true } };
    }
  });
  await login(page);
  await openUpdate(page);
  await openManaged(page);
  await row(page, "4.4.4").waitFor();
  for (const stage of ["fail", "cancel", "complete"]) {
    validation = deferred();
    started = deferred();
    await page.locator("#managedApkFileInput").setInputFiles(fixtureFile);
    await started.promise;
    await textIs(page, "#managedApkUploadBytes", "64.0 KiB / 128 KiB · 50%");
    await textIs(page, "#managedApkUploadStage", "正在校验签名与 SHA-256");
    assert.equal(await page.locator("#managedApkUploadProgress").evaluate((progress) => progress.value), 50);
    assert.equal(await page.locator("#managedApkUploadProgress").getAttribute("aria-label"), "APK 校验进度");
    assert.equal(await page.locator("#refreshManagedApks").isDisabled(), true);
    if (stage === "cancel") {
      await page.locator("#cancelManagedApkUpload").click();
      await textIs(page, "#managedApkOperationStatus", "上传已取消");
      validation.resolve({ json: { ok: true } });
    } else if (stage === "fail") {
      validation.resolve({ status: 400, json: { error: "apk_signature_invalid" } });
      await textIs(page, "#managedApkOperationStatus", "APK 签名验证失败");
      await page.locator("#refreshManagedApks").click();
      await page.locator("#refreshManagedApks:not([disabled])").waitFor();
      await textIs(page, "#managedApkOperationStatus", "APK 签名验证失败");
    } else {
      validation.resolve({ json: { ok: true,
        progress: { checkedBytes: 128 * 1024, totalBytes: 128 * 1024, stage: "complete" } } });
      await textIs(page, "#managedApkOperationStatus", "APK 已通过校验");
    }
    await shown(page, "[data-managed-apk-progress]", false);
  }
  assert.equal(requestCount(calls, "DELETE", managed + "/uploads"), 2);
});

test("校验暂时失败时按退避重试，达到上限后保留会话并允许续算", async (t) => {
  let validationCalls = 0;
  const { page, calls } = await openPage(t, (info) => {
    if (info.path === managed + "/uploads" && info.method === "POST")
      return { json: { uploadSession: "session-resume", partSize: 128 * 1024 } };
    if (info.path.startsWith(managed + "/uploads/parts/"))
      return { json: { partNumber: 1, etag: "fixture" } };
    if (info.path === managed + "/uploads/complete") return { json: { ok: true } };
    if (info.path === managed + "/uploads/validate") {
      assert.equal(info.body.uploadSession, "session-resume");
      validationCalls += 1;
      if (validationCalls <= 5) return { status: 503, json: { error: "apk_validation_temporary_failure" } };
      return { json: { ok: true, progress: { checkedBytes: 128 * 1024, totalBytes: 128 * 1024, stage: "complete" } } };
    }
    if (info.path === managed + "/uploads" && info.method === "DELETE") return { json: { ok: true } };
  });
  await page.clock.install();
  await login(page);
  await openUpdate(page);
  await openManaged(page);
  await row(page, "4.4.4").waitFor();
  await page.locator("#managedApkFileInput").setInputFiles(fixtureFile);
  await textIs(page, "#managedApkUploadStage", "请求暂时失败，退避重试 1/4…");
  assert.equal(validationCalls, 1);
  for (const [delay, retry] of [[250, 2], [500, 3], [1000, 4]]) {
    await page.clock.fastForward(delay);
    await textIs(page, "#managedApkUploadStage", "请求暂时失败，退避重试 " + retry + "/4…");
    assert.equal(validationCalls, retry);
  }
  await page.clock.fastForward(2000);
  await textIs(page, "#managedApkOperationStatus", "校验请求暂时中断");
  assert.equal(validationCalls, 5);
  assert.equal(requestCount(calls, "DELETE", managed + "/uploads"), 0);
  await page.locator("#managedApkOperationStatus").getByRole("button", { name: "继续校验" }).click();
  await textIs(page, "#managedApkOperationStatus", "上传完成，APK 已通过校验");
  assert.equal(validationCalls, 6);
  assert.equal(requestCount(calls, "DELETE", managed + "/uploads"), 0);
});

test("后端校验进度连续不变时停止轮询并保留可继续的上传会话", async (t) => {
  let validationCalls = 0;
  const { page, calls } = await openPage(t, (info) => {
    if (info.path === managed + "/uploads" && info.method === "POST")
      return { json: { uploadSession: "session-no-progress", partSize: 128 * 1024 } };
    if (info.path.startsWith(managed + "/uploads/parts/")) return { json: { partNumber: 1, etag: "fixture" } };
    if (info.path === managed + "/uploads/complete") return { json: { ok: true } };
    if (info.path === managed + "/uploads/validate") {
      validationCalls += 1;
      if (validationCalls <= 4) return { json: { pending: true,
        progress: { checkedBytes: 0, totalBytes: 128 * 1024, stage: "preparing" } } };
      return { json: { ok: true, progress: { checkedBytes: 128 * 1024, totalBytes: 128 * 1024, stage: "complete" } } };
    }
    if (info.path === managed + "/uploads" && info.method === "DELETE") return { json: { ok: true } };
  });
  await login(page);
  await openUpdate(page);
  await openManaged(page);
  await row(page, "4.4.4").waitFor();
  await page.locator("#managedApkFileInput").setInputFiles(fixtureFile);
  await textIs(page, "#managedApkOperationStatus", "校验进度连续多次没有推进");
  assert.equal(validationCalls, 4);
  assert.equal(requestCount(calls, "DELETE", managed + "/uploads"), 0);
  await page.locator("#managedApkOperationStatus").getByRole("button", { name: "继续校验" }).click();
  await textIs(page, "#managedApkOperationStatus", "上传完成，APK 已通过校验");
  assert.equal(validationCalls, 5);
  assert.equal(requestCount(calls, "DELETE", managed + "/uploads"), 0);
});

test("异常当前发布明确阻断分发，并要求重新校验后显式重新发布", async (t) => {
  let verifiedAgain = false;
  let repaired = false;
  const invalidPublication = { ...publication, resourceSource: "r2", cdnProxyStatus: "managed_publication_integrity_failed",
    appDownloadUrl: "" };
  const { page, calls } = await openPage(t, (info) => {
    if (info.path === managed) return { json: {
      ...inventory,
      publication: repaired ? releasePublication : invalidPublication,
      files: [{ ...verified, isCurrent: true, downloadUrl: repaired ? verified.downloadUrl : "",
        validationStatus: verifiedAgain ? "verified" : "unverified",
        publicationIssue: repaired ? "" : "managed_publication_integrity_failed" }],
    } };
    if (info.path === managed + "/versions/4.4.4/validate") {
      verifiedAgain = true;
      return { json: { ok: true, progress: { checkedBytes: verified.size, totalBytes: verified.size, stage: "complete" } } };
    }
    if (info.path === managed + "/versions/4.4.4/publish") {
      repaired = true;
      return { json: { publication: releasePublication } };
    }
  });
  await login(page);
  await openUpdate(page);
  await openManaged(page);
  const current = row(page, "4.4.4");
  await current.getByText("发布异常").waitFor();
  await current.getByText("当前发布对象与可信校验记录或已发布摘要不匹配").waitFor();
  assert.equal(await current.locator("a").count(), 0);
  assert.equal(await current.getByRole("button", { name: "重新发布", exact: true }).isDisabled(), true);
  await current.getByRole("button", { name: "校验", exact: true }).click();
  await current.getByText("已校验").waitFor();
  await current.getByRole("button", { name: "重新发布", exact: true }).waitFor();
  page.once("dialog", (dialog) => dialog.accept());
  await current.getByRole("button", { name: "重新发布", exact: true }).click();
  await current.getByText("当前发布").waitFor();
  assert.equal(requestCount(calls, "POST", managed + "/versions/4.4.4/validate"), 1);
  assert.equal(requestCount(calls, "POST", managed + "/versions/4.4.4/publish"), 1);
});

test("托管发布、校验及删除独立于远程草稿，确认期间防止重复操作并刷新列表", async (t) => {
  let published = false;
  let oldVerified = false;
  let deleted = false;
  const pendingPublish = deferred();
  const beganPublish = deferred();
  const { page, calls } = await openPage(t, async ({ path, method, headers }) => {
    if (path.startsWith(managed)) assert.equal(headers.authorization, "Bearer fixture-admin");
    if (path === managed) return { json: {
      ...inventory, publication: published ? releasePublication : publication,
      files: [{ ...verified, isCurrent: published }, ...(!deleted ? [{ ...pending, validationStatus: oldVerified ? "verified" : "unverified" }] : [])],
    } };
    if (path.endsWith("/publish")) {
      beganPublish.resolve();
      await pendingPublish.promise;
      published = true;
      return { json: { publication: releasePublication } };
    }
    if (path.endsWith("/4.4.3/validate")) {
      oldVerified = true;
      return { json: { ok: true } };
    }
    if (path.endsWith("/4.4.3") && method === "DELETE") {
      deleted = true;
      return { json: { ok: true } };
    }
  });
  await login(page);
  await openUpdate(page);
  await page.locator("#settingsAutoSaveToggle").uncheck();
  await page.locator("#latestAppVersion").fill("8.0.0");
  await openManaged(page);
  const old = row(page, "4.4.3");
  const current = row(page, "4.4.4");
  await current.waitFor();
  assert.equal(await old.getByRole("button", { name: "发布", exact: true }).isDisabled(), true);
  await old.getByRole("button", { name: "校验", exact: true }).click();
  await old.getByText("已校验").waitFor();
  await current.getByRole("button", { name: "详情" }).click();
  await shown(page, "#managedApkDetails");
  assert.ok((await page.locator("#managedApkDetailsFields").textContent()).includes(verified.sha256));
  await page.getByRole("button", { name: "关闭", exact: true }).click();
  page.once("dialog", (dialog) => dialog.dismiss());
  await current.getByRole("button", { name: "发布", exact: true }).click();
  assert.equal(requestCount(calls, "POST", managed + "/versions/4.4.4/publish"), 0);
  page.on("dialog", (dialog) => dialog.accept());
  await current.getByRole("button", { name: "发布", exact: true }).click();
  await beganPublish.promise;
  assert.equal(await current.getByRole("button", { name: "发布中…" }).isDisabled(), true);
  assert.equal(await page.locator("#refreshManagedApks").isDisabled(), true);
  pendingPublish.resolve();
  await current.getByText("当前发布").waitFor();
  assert.equal(await current.getByRole("button", { name: "删除", exact: true }).isDisabled(), true);
  assert.equal(await page.locator("#currentAppSource").textContent(), "Cloudflare R2");
  await old.getByRole("button", { name: "删除", exact: true }).click();
  await old.waitFor({ state: "detached" });
  assert.equal(await page.locator("#latestAppVersion").inputValue(), "8.0.0");
  assert.equal(requestCount(calls, "PUT", endpoint + "/state"), 0);
  assert.ok(requestCount(calls, "GET", managed) >= 4);
});

test("真实远程和托管面板在六种视口下有界，只有表格内部需要横向滚动", async (t) => {
  const wideUrl = "https://downloads.example/" + "a".repeat(600) + ".apk";
  const { page } = await openPage(t, ({ path }) => {
    if (path === endpoint + "/state") return { json: { settings: { ...savedSettings, appDownloadUrl: wideUrl } } };
    if (path === managed) return { json: { ...inventory, publication: { ...publication, appDownloadUrl: wideUrl } } };
  });
  const folder = process.env.APK_UI_SCREENSHOTS;
  if (folder) await mkdir(folder, { recursive: true });
  await login(page);
  await openUpdate(page);
  for (const width of [1920, 1440, 1280, 1024, 768, 390]) {
    await page.setViewportSize({ width, height: 1000 });
    for (const mode of ["remote_url", "r2", "local_file"]) {
      await page.locator('[data-resource-source-tab="' + mode + '"]').click();
      if (mode !== "remote_url") await row(page, "4.4.4").waitFor();
      const layout = await page.evaluate(({ mode, wideUrl }) => {
        const panel = document.querySelector('[data-resource-panel="' + (mode === "remote_url" ? "remote_url" : "managed") + '"]');
        const address = document.getElementById("currentDistributionUrl");
        const wrap = document.querySelector(".managed-apk-table-wrap");
        const buttons = Array.from(panel.querySelectorAll("button")).filter((button) => button.getClientRects().length);
        return {
          viewport: document.documentElement.clientWidth, pageWidth: document.documentElement.scrollWidth,
          addressFits: address.scrollWidth <= address.clientWidth,
          oneAddress: Array.from(document.querySelectorAll(".app-update-page :is(p, input)"))
            .filter((item) => (item.value || item.textContent) === wideUrl).length === 1,
          tableWide: wrap.scrollWidth > wrap.clientWidth,
          tableOverflow: getComputedStyle(wrap).overflowX,
          buttonTextFits: buttons.every((button) => button.scrollWidth <= button.clientWidth && getComputedStyle(button).whiteSpace === "nowrap"),
        };
      }, { mode, wideUrl });
      assert.equal(layout.pageWidth, layout.viewport, width + " / " + mode);
      assert.equal(layout.addressFits && layout.oneAddress && layout.buttonTextFits, true, width + " / " + mode);
      if (mode !== "remote_url" && width === 390) {
        assert.equal(layout.tableWide, true);
        assert.equal(layout.tableOverflow, "auto");
      }
      if (folder) await page.screenshot({ path: resolve(folder, mode + "-" + width + ".png"), fullPage: true });
    }
  }
});
