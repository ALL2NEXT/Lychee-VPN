import assert from "node:assert/strict";
import { readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { initializeWorkerDatabases, workerDatabases, seedLogSettings } from "./support/storage.mjs";
import { USER_SCHEMA_VERSION } from "../server/infrastructure/storage/user-schema.ts";

test("本地 Worker 的账号、订阅和管理接口", async (t) => {
  const buildDir = fileURLToPath(new URL("../.wrangler/build/", import.meta.url));
  const assets = readdirSync(buildDir).filter((name) => /\.(html|css|client\.js)$/.test(name));
  const mf = new Miniflare(convertV4MiniflareOptions({
    cf: false,
    modulesRoot: buildDir,
    modules: [
      { type: "ESModule", path: join(buildDir, "serverless.js") },
      ...assets.map((name) => ({ type: "Text", path: join(buildDir, name) })),
    ],
    compatibilityDate: "2026-08-14",
    compatibilityFlags: ["nodejs_compat"],
    d1Databases: workerDatabases,
    bindings: { ADMIN_PATH: "local-admin", ADMIN_TOKEN: "local-test-token" },
  }));
  t.after(() => mf.dispose());
  const { LOGS_DB: logsDb } = await initializeWorkerDatabases(mf);

  async function call(path, { method = "GET", body, admin = false, accessToken, extraHeaders = {}, status = 200 } = {}) {
    const response = await mf.dispatchFetch("https://worker.test" + path, {
      method,
      headers: {
        "CF-Connecting-IP": "192.0.2.65",
        ...(body === undefined ? {} : { "content-type": "application/json" }),
        ...(admin ? { authorization: "Bearer local-test-token" } : {}),
        ...(accessToken ? { authorization: `Bearer ${accessToken}` } : {}),
        ...extraHeaders,
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    const content = await response.text();
    assert.equal(response.status, status, `${method} ${path}: ${content}`);
    return {
      response,
      data: response.headers.get("content-type")?.includes("application/json") ? JSON.parse(content) : content,
    };
  }

  const deviceId = "a".repeat(64);
  const secondDeviceId = "b".repeat(64);
  const thirdDeviceId = "e".repeat(64);
  const source = "vless://id@example.com:443#test";
  let uid;
  let accessToken;

  await t.test("健康检查读取当前 schema，CORS 和管理资源可用", async () => {
    const { data } = await call("/health");
    assert.equal(data.service, "vpn-backend");
    assert.equal(data.database.initialized, true);
    assert.equal(data.database.schemaVersion, USER_SCHEMA_VERSION);
    const { response } = await call("/api/client", { method: "OPTIONS", status: 204 });
    assert.equal(response.headers.get("access-control-allow-origin"), "*");
    const html = (await call("/local-admin")).data;
    assert.ok(html.includes("/local-admin"));
    assert.equal(html.includes("__ADMIN_BASE_PATH__"), false);
    assert.match(html, /<script type="module">/);
    assert.match(html, /id="vipCodesTable"/);
    assert.match(html, /id="apiStatisticsConfiguredList"/);
    assert.doesNotMatch(html, /\son(?:click|input|change)="/);
    await call("/missing", { status: 404 });
  });

  await t.test("游客注册被拒绝且不会创建账户", async () => {
    await call("/api/account/register", { method: "POST", body: { deviceId: 12 }, status: 400 });
    await call("/api/account/register", { method: "POST", body: null, status: 400 });
    assert.equal((await call("/api/account/register", { method: "POST", body: { deviceId }, status: 400 })).data.error,
      "invalid_registration_credentials");
    await call("/api/account/sync", { method: "POST", body: { deviceId }, status: 401 });
    await call("/api/account/bind", { method: "POST", body: { deviceId }, status: 401 });
    assert.deepEqual((await call("/local-admin/api/users", { admin: true })).data.users, []);
  });

  await t.test("管理鉴权、配置保存和账号访问控制", async () => {
    await call("/local-admin/api/state", { status: 401 });
    await call("/local-admin/api/state", {
      method: "PUT", admin: true,
      body: { subscriptions: [{ content: source, name: "formal", minAccountType: "formal", minAppVersion: "1.2" }], settings: { requireAdminRegistrationCode: true } },
    });
    await call(`/api/subscription/1?deviceId=${deviceId}`, { status: 401 });
    await call(`/api/client?deviceId=${deviceId}`, { status: 401 });
    assert.deepEqual((await call("/api/app/registration")).data, {
      registrationEnabled: true, requireAdminRegistrationCode: true,
    });
  });

  await t.test("GitHub Release 查询接口受管理员鉴权保护", async () => {
    const denied = await call("/local-admin/api/github-release", {
      method: "POST", body: { owner: "ALL2NEXT", repo: "Lychee-VPN" }, status: 401,
    });
    assert.equal(denied.data.error, "unauthorized");
  });

  await t.test("托管 APK 管理接口受管理员鉴权且 R2 缺失不影响远程功能", async () => {
    const denied = await call("/local-admin/api/managed-apks", { status: 401 });
    assert.equal(denied.data.error, "unauthorized");
    const inventory = await call("/local-admin/api/managed-apks?source=r2", { admin: true });
    assert.equal(inventory.data.storage.status, "unconfigured");
    assert.equal(inventory.data.storage.uploadAvailable, false);
    assert.deepEqual(inventory.data.files, []);
  });

  await t.test("注册码直接创建邮箱账户，设备同步及密码登录正常", async () => {
    const credentials = { deviceId, email: "user@example.com", password: "test-password-123", brand: "Test", model: "Phone", androidSdk: 35, appVersion: "1.2.0" };
    await call("/api/account/register", { method: "POST", body: credentials, status: 400 });
    const codes = (await call("/local-admin/api/registration-codes", { method: "POST", admin: true, body: { count: 1 } })).data.codes;
    const bound = await call("/api/account/register", { method: "POST", body: { ...credentials, registrationCode: codes[0] } });
    uid = bound.data.account.uid;
    accessToken = bound.data.session.accessToken;
    assert.equal(bound.data.account.accountType, "formal");
    assert.equal(bound.data.account.androidSdk, 35);
    await call("/api/account/register", { method: "POST", body: { ...credentials, deviceId: secondDeviceId, email: "other@example.com", registrationCode: codes[0] }, status: 409 });
    await call("/api/account/register", { method: "POST", body: { ...credentials, registrationCode: codes[0] }, status: 409 });
    assert.equal((await call("/api/account/sync", { method: "POST", accessToken, body: {} })).data.account.uid, uid);
    assert.equal((await call("/api/account/register", { method: "POST", body: { deviceId }, status: 400 })).data.session, undefined);
    await call("/api/account/bind", { method: "POST", accessToken, body: { deviceId }, status: 404 });
    const usedCodes = (await call("/local-admin/api/registration-codes", { admin: true })).data.codes;
    assert.equal(usedCodes[0].usedByUid, uid);
    await call("/api/account/login", { method: "POST", body: { ...credentials, deviceId: secondDeviceId, password: "wrong-password" }, status: 401 });
    const loggedIn = await call("/api/account/login", { method: "POST", body: { ...credentials, appVersion: "", deviceId: secondDeviceId } });
    assert.equal(loggedIn.data.account.uid, uid);
    const listed = (await call("/api/account/devices", {
      method: "POST", accessToken, body: { deviceId: secondDeviceId, uid: "caller-controlled-uid" },
    })).data;
    assert.equal(listed.ok, true);
    assert.equal(listed.devices.length, 2);
    assert.equal(listed.devices[0].isCurrentDevice, true);
    assert.equal(listed.devices[1].isCurrentDevice, false);
    assert.equal(listed.devices[0].brand, "Test");
    assert.equal(listed.devices[0].model, "Phone");
    assert.equal(typeof listed.devices[0].lastSeenAt, "string");
    assert.equal(typeof listed.devices[0].id, "number");
    assert.equal(Object.hasOwn(listed.devices[0], "deviceId"), false);
    assert.equal(JSON.stringify(listed).includes(deviceId), false);
    assert.equal(JSON.stringify(listed).includes(secondDeviceId), false);
    await call("/api/account/devices", {
      method: "POST", body: { deviceId: "c".repeat(64), uid }, status: 401,
    });
    const client = (await call("/api/client", { accessToken })).data;
    assert.equal(Object.hasOwn(client.subscriptions[0], "encrypted"), false);
    const subscription = await call("/api/subscription/1", { accessToken });
    assert.equal(subscription.data, source);
    await call(`/api/subscription/1?deviceId=${deviceId}`, { accessToken: loggedIn.data.session.accessToken, status: 403 });
  });

  await t.test("用户总表使用分页筛选且详情接口按需读取", async () => {
    const { data } = await call(`/local-admin/api/users?limit=1&q=${encodeURIComponent(uid)}&status=active&identityType=human`, { admin: true });
    assert.equal(data.limit, 1);
    assert.equal(data.totalCount, 1);
    assert.equal(data.users.length, 1);
    assert.equal(data.users[0].uid, uid);
    assert.equal(Object.hasOwn(data.users[0], "ipRelations"), false);
    assert.equal(Object.hasOwn(data.users[0], "ips"), false);
    assert.equal((await call("/local-admin/api/users?limit=0", { admin: true, status: 400 })).data.error, "invalid_user_list_query");
    assert.equal((await call("/local-admin/api/users?cursor=not-a-cursor", { admin: true, status: 400 })).data.error, "invalid_cursor");
  });

  await t.test("设备列表排除封禁和转移到账户外的设备", async () => {
    const db = await mf.getD1Database("USERS_DB");
    const secondRow = await db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?")
      .bind(secondDeviceId).first();
    await db.prepare(`INSERT INTO device_bans_mb
      (device_row_id, source_uid, reason, banned_at, lifted_at)
      VALUES (?, 'test', 'test_ban', '2026-01-01', NULL)`).bind(secondRow.id).run();
    let devices = (await call("/api/account/devices", {
      method: "POST", accessToken,
    })).data.devices;
    assert.equal(devices.length, 1);
    assert.equal(devices[0].isCurrentDevice, true);
    await db.prepare("UPDATE device_bans_mb SET lifted_at = '2026-01-02' WHERE source_uid = 'test'").run();

    const codes = (await call("/local-admin/api/registration-codes", {
      method: "POST", admin: true, body: { count: 1 },
    })).data.codes;
    const secondAccount = (await call("/api/account/register", {
      method: "POST",
      body: {
        deviceId: thirdDeviceId,
        email: "second@example.com",
        password: "another-password-123",
        registrationCode: codes[0],
        brand: "Pixel",
        model: "Pixel Test",
        androidVersion: "16",
        androidSdk: 36,
        appVersion: "2.0.2",
      },
    })).data;

    await call("/api/account/login", {
      method: "POST",
      body: {
        deviceId: secondDeviceId,
        email: "second@example.com",
        password: "another-password-123",
        brand: "Samsung",
        model: "Galaxy Test",
        androidVersion: "15",
        androidSdk: 35,
        appVersion: "2.0.2",
      },
    });
    devices = (await call("/api/account/devices", {
      method: "POST", accessToken, body: { deviceId: thirdDeviceId, uid: secondAccount.account.uid },
    })).data.devices;
    assert.equal(devices.length, 1);
    assert.equal(devices[0].isCurrentDevice, true);

    const newOwnerDevices = (await call("/api/account/devices", {
      method: "POST", accessToken: secondAccount.session.accessToken, body: { deviceId, uid },
    })).data.devices;
    assert.equal(newOwnerDevices.length, 2);
    assert.equal(newOwnerDevices[0].isCurrentDevice, true);
    assert.equal(newOwnerDevices[0].brand, "Pixel");
    assert.equal(newOwnerDevices[1].isCurrentDevice, false);
    assert.equal(newOwnerDevices[1].brand, "Samsung");
    assert.equal(JSON.stringify(newOwnerDevices).includes(deviceId), false);
    assert.equal(JSON.stringify(newOwnerDevices).includes(secondDeviceId), false);
    await call("/api/account/delete", {
      method: "POST",
      accessToken: secondAccount.session.accessToken,
      body: { password: "another-password-123" },
    });
  });

  await t.test("单次注册码并发使用时只创建一个账号", async () => {
    const codes = (await call("/local-admin/api/registration-codes", { method: "POST", admin: true, body: { count: 1 } })).data.codes;
    const attempts = ["c", "d"].map((letter) => ({
      deviceId: letter.repeat(64), email: `${letter}@example.com`,
      password: "test-password-123", registrationCode: codes[0],
    }));
    const responses = await Promise.all(attempts.map((body) => mf.dispatchFetch("https://worker.test/api/account/register", {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body),
    })));
    assert.deepEqual(responses.map((response) => response.status).sort(), [200, 409]);
    const winner = responses.findIndex((response) => response.status === 200);
    const account = await responses[winner].json();
    await call("/api/account/delete", { method: "POST", accessToken: account.session.accessToken,
      body: { password: attempts[winner].password } });
  });

  await t.test("开启详细请求日志时原样记录登录、认证和订阅接口内容", async () => {
    const requestDetails = {
      requestUrl: true, requestHeaders: true, requestBody: true,
      responseHeaders: true, responseBody: true,
    };
    await seedLogSettings(logsDb, {
      categories: { request: true, outbound: false },
      details: { request: requestDetails, outbound: Object.fromEntries(Object.keys(requestDetails).map((key) => [key, false])) },
    });
    const password = "fixture-password-not-real";
    await call("/api/account/login?trace=fixture-login-query", { method: "POST", status: 401, body: {
      deviceId, email: "user@example.com", password,
    } });
    const devicesResponse = await call("/api/account/devices?trace=fixture-auth-query", {
      method: "POST", accessToken, extraHeaders: { cookie: "fixture-session=fixture-cookie-value" }, body: { deviceId },
    });
    const subscription = await call("/api/subscription/1?trace=fixture-subscription-query", { accessToken });
    assert.equal(subscription.data, source);

    async function captureForPath(path) {
      let rows = [];
      for (let attempt = 0; attempt < 50 && !rows.length; attempt += 1) {
        rows = (await logsDb.prepare(
          "SELECT l.log_id, p.part_index, p.content FROM system_log_payload_parts_mb p JOIN system_logs_mb l ON l.log_id = p.log_id WHERE l.path = ? ORDER BY l.id DESC, p.part_index ASC",
        ).bind(path).all()).results;
        if (!rows.length) await new Promise((resolve) => setTimeout(resolve, 20));
      }
      assert.ok(rows.length > 0, path);
      const logIds = [...new Set(rows.map((row) => row.log_id))];
      return logIds.map((logId) => JSON.parse(rows.filter((row) => row.log_id === logId).map((row) => row.content).join("")));
    }

    const loginCapture = (await captureForPath("/api/account/login"))[0];
    assert.ok(loginCapture.request.url.includes("trace=fixture-login-query"));
    assert.equal(JSON.parse(loginCapture.request.body.data).password, password);

    const devicesCapture = (await captureForPath("/api/account/devices"))[0];
    const deviceHeaders = Object.fromEntries(devicesCapture.request.headers);
    assert.ok(devicesCapture.request.url.includes("trace=fixture-auth-query"));
    assert.equal(deviceHeaders.authorization, `Bearer ${accessToken}`);
    assert.equal(deviceHeaders.cookie, "fixture-session=fixture-cookie-value");
    assert.deepEqual(JSON.parse(devicesCapture.response.body.data), devicesResponse.data);

    const subscriptionCapture = (await captureForPath("/api/subscription/1"))[0];
    assert.ok(subscriptionCapture.request.url.includes("trace=fixture-subscription-query"));
    assert.equal(subscriptionCapture.response.body.data, source);
    await seedLogSettings(logsDb, {});
  });

  await t.test("重复上报以会话最大值更新，报表 SQL 和账号流量一致", async () => {
    const time = Date.now() - 60000;
    const report = { sessionId: "session-1", startedAt: time - 60000, endedAt: time, uploadBytes: 1048576, downloadBytes: 2097152 };
    await call("/api/account/report", { method: "POST", accessToken, body: report });
    await call("/api/account/report", { method: "POST", accessToken, body: { ...report, uploadBytes: 1 } });
    const profile = (await call("/api/account/profile", { method: "PATCH", accessToken, body: { nickname: "Tester" } })).data.account;
    assert.equal(profile.traffic.total.uploadBytes, 1048576);
    assert.equal(profile.traffic.total.downloadBytes, 2097152);
    for (const suffix of ["users", "users/growth", "users/traffic", "users/activity", "dashboard/devices", "device-relations", "devices", "security/accounts"]) {
      assert.equal((await call("/local-admin/api/" + suffix, { admin: true })).data.ok, true);
    }
    const edited = await call(`/local-admin/api/users/${uid}`, { method: "PATCH", admin: true, body: { model: "Edited", nickname: "Admin edit" } });
    assert.equal(edited.data.user.model, "Edited");
    assert.equal(edited.data.user.nickname, "Admin edit");
    await call("/api/account/report", { method: "POST", accessToken, body: { ...report, endedAt: Date.now() + 600000 }, status: 400 });
  });

  await t.test("封禁关联设备并撤销封禁，批量更新和密码删除可用", async () => {
    const banned = (await call(`/local-admin/api/users/${uid}/ban`, { method: "POST", admin: true })).data;
    assert.equal(banned.status, "banned");
    await call("/api/subscription/1", { accessToken, status: 403 });
    await call("/api/account/login", { method: "POST", body: { deviceId, email: "user@example.com", password: "test-password-123" }, status: 403 });
    await call(`/local-admin/api/users/${uid}/ban`, { method: "DELETE", admin: true });
    const batch = (await call("/local-admin/api/users/batch", { method: "PATCH", admin: true, body: { uids: [uid], accountType: "active" } })).data;
    assert.equal(batch.changed, 1);
    assert.equal((await call("/api/client", { accessToken, status: 401 })).data.error, "session_revoked");
    accessToken = (await call("/api/account/login", { method: "POST", body: {
      deviceId, email: "user@example.com", password: "test-password-123",
    } })).data.session.accessToken;
    assert.equal((await call("/api/account/delete", { method: "POST", accessToken, body: { password: "wrong" }, status: 401 })).data.error,
      "invalid_account_password");
    await call("/api/account/delete", { method: "POST", accessToken, body: { password: "test-password-123" } });
    assert.deepEqual((await call("/local-admin/api/users", { admin: true })).data.users, []);
  });

  await t.test("旧登录记录接口已移除", async () => {
    await call("/local-admin/api/admin-login-records", { admin: true, status: 404 });
  });
});
