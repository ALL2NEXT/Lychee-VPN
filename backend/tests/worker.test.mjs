import assert from "node:assert/strict";
import test from "node:test";
import { client, emailCode, enroll, setupWorker, testKey, testPassword } from "./helpers/auth.mjs";
import { SYSTEM_LOG_SETTINGS_KEY } from "../server/modules/system-log/system-log-settings.repository.ts";
import { USER_SCHEMA_VERSION } from "../server/infrastructure/storage/user-schema.ts";

test("本地 Worker 的账号、订阅和管理接口", async (t) => {
  const { mf, fetcher, delivered, adminToken } = setupWorker(t);
  const request = client(fetcher, { adminToken });
  const sessions = new Map();
  async function call(path, options = {}) {
    const id = options.body?.deviceId || new URL(path, "https://worker.test").searchParams.get("deviceId");
    return request(path, { ...options, session: sessions.get(id), status: options.status ?? 200 });
  }

  const deviceId = "a".repeat(64);
  const secondDeviceId = "b".repeat(64);
  const source = "vless://id@example.com:443#test";
  let uid;
  const firstKey = await testKey();
  const secondKey = await testKey();
  const credentials = { deviceId, email: "user@example.com", password: testPassword, brand: "Test", model: "Phone",
    androidSdk: 35, appVersion: "1.2.0" };

  await t.test("健康检查初始化当前 schema，CORS 和管理资源可用", async () => {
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
    await call("/api/account/register", { method: "POST", body: { deviceId }, status: 400 });
    await call("/api/account/sync", { method: "POST", body: { deviceId }, status: 401 });
    await call("/api/account/bind", { method: "POST", body: { deviceId }, status: 401 });
    assert.deepEqual((await call("/local-admin/api/users", { admin: true })).data.users, []);
  });

  await t.test("管理鉴权、KV 保存和账号访问控制", async () => {
    await call("/local-admin/api/state", { status: 401 });
    await call("/local-admin/api/state", {
      method: "PUT", admin: true,
      body: { subscriptions: [{ content: source, name: "formal", minAccountType: "formal", minAppVersion: "1.2" }], settings: { requireAdminRegistrationCode: true } },
    });
    await call(`/api/subscription/1?deviceId=${deviceId}`, { status: 401 });
    await call(`/api/client?deviceId=${deviceId}`, { status: 401 });
  });

  await t.test("注册码直接创建邮箱账户，设备同步及密码登录正常", async () => {
    const codes = (await call("/local-admin/api/registration-codes", { method: "POST", admin: true, body: { count: 1 } })).data.codes;
    const verified = await emailCode(request, delivered, credentials.email);
    await enroll(request, "register", { ...credentials, emailCode: verified }, firstKey, 400);
    const bound = await enroll(request, "register", { ...credentials, emailCode: verified, registrationCode: codes[0] }, firstKey);
    sessions.set(deviceId, bound.session);
    uid = bound.data.account.uid;
    assert.equal(bound.data.account.accountType, "formal");
    assert.equal(bound.data.account.androidSdk, 35);
    assert.equal((await call("/api/account/sync", { method: "POST", body: { deviceId } })).data.account.uid, uid);
    await call("/api/account/register", { method: "POST", body: { deviceId }, status: 400 });
    const usedCodes = (await call("/local-admin/api/registration-codes", { admin: true })).data.codes;
    assert.equal(usedCodes[0].usedByUid, uid);
    await enroll(request, "login", { ...credentials, deviceId: secondDeviceId, password: "wrong-password" }, secondKey, 401);
    const loggedIn = await enroll(request, "login", { ...credentials, appVersion: "", deviceId: secondDeviceId }, secondKey);
    sessions.set(secondDeviceId, loggedIn.session);
    assert.equal(loggedIn.data.account.uid, uid);
    const client = (await call(`/api/client?deviceId=${deviceId}`)).data;
    assert.equal(Object.hasOwn(client.subscriptions[0], "encrypted"), false);
    const subscription = await call(`/api/subscription/1?deviceId=${deviceId}`);
    assert.equal(subscription.data, source);
    await call(`/api/subscription/1?deviceId=${secondDeviceId}`, { status: 403 });
  });

  await t.test("单次注册码并发使用时只创建一个账号", async () => {
    const codes = (await call("/local-admin/api/registration-codes", { method: "POST", admin: true, body: { count: 1 } })).data.codes;
    const attempts = await Promise.all(["c", "d"].map(async (letter) => {
      const deviceId = letter.repeat(64);
      const email = letter + "@example.com";
      const verified = await emailCode(request, delivered, email);
      const key = await testKey();
      const { data } = await request("/api/auth/challenge", { method: "POST", body: { deviceId, email, purpose: "register" }, status: 200 });
      return { deviceId, key, body: { deviceId, email, password: testPassword, registrationCode: codes[0], emailCode: verified, challenge: data.challenge } };
    }));
    const responses = await Promise.all(attempts.map(({ key, body }) => request("/api/account/register", {
      method: "POST", key, body, nonce: body.challenge,
    })));
    assert.deepEqual(responses.map(({ response }) => response.status).sort(), [200, 409]);
    const winner = responses.findIndex(({ response }) => response.status === 200);
    const session = { ...responses[winner].data, key: attempts[winner].key };
    await request("/api/account/delete", { method: "POST", body: { password: testPassword }, session, status: 200 });
  });

  await t.test("开启详细请求日志时不会保存账户密码", async () => {
    const kv = await mf.getKVNamespace("CONFIG");
    const db = await mf.getD1Database("USERS_DB");
    await kv.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify({
      categories: { request: true, outbound: false }, details: { requestHeaders: true, requestBody: true, responseHeaders: true, responseBody: true },
    }));
    const password = "secret-not-for-logs";
    await enroll(request, "login", { ...credentials, password }, firstKey, 401);
    let captures = [];
    for (let attempt = 0; attempt < 50 && !captures.length; attempt += 1) {
      captures = (await db.prepare(
        "SELECT p.content FROM system_log_payload_parts_mb p JOIN system_logs_mb l ON l.request_id = p.request_id WHERE l.path = '/api/account/login' ORDER BY l.id DESC",
      ).all()).results;
      if (!captures.length) await new Promise((resolve) => setTimeout(resolve, 20));
    }
    assert.ok(captures.length > 0);
    assert.equal(captures.some((row) => row.content.includes(password)), false);
    await kv.delete(SYSTEM_LOG_SETTINGS_KEY);
  });

  await t.test("重复上报以会话最大值更新，报表 SQL 和账号流量一致", async () => {
    const time = Date.now() - 60000;
    const report = { deviceId, sessionId: "session-1", startedAt: time - 60000, endedAt: time, uploadBytes: 1048576, downloadBytes: 2097152 };
    await call("/api/account/report", { method: "POST", body: report });
    await call("/api/account/report", { method: "POST", body: { ...report, uploadBytes: 1 } });
    const profile = (await call("/api/account/profile", { method: "PATCH", body: { deviceId, nickname: "Tester" } })).data.account;
    assert.equal(profile.traffic.total.uploadBytes, 1048576);
    assert.equal(profile.traffic.total.downloadBytes, 2097152);
    for (const suffix of ["users", "users/growth", "users/traffic", "users/activity", "dashboard/devices", "device-relations", "devices", "security/accounts"]) {
      assert.equal((await call("/local-admin/api/" + suffix, { admin: true })).data.ok, true);
    }
    const edited = await call(`/local-admin/api/users/${uid}`, { method: "PATCH", admin: true, body: { model: "Edited", nickname: "Admin edit" } });
    assert.equal(edited.data.user.model, "Edited");
    assert.equal(edited.data.user.nickname, "Admin edit");
    await call("/api/account/report", { method: "POST", body: { ...report, endedAt: Date.now() + 600000 }, status: 400 });
  });

  await t.test("账号封禁和解封、批量更新及重新登录后密码删除可用", async () => {
    const banned = (await call(`/local-admin/api/users/${uid}/ban`, { method: "POST", admin: true })).data;
    assert.equal(banned.status, "banned");
    await call(`/api/subscription/1?deviceId=${deviceId}`, { status: 401 });
    await enroll(request, "login", credentials, firstKey, 403);
    await call(`/local-admin/api/users/${uid}/ban`, { method: "DELETE", admin: true });
    const batch = (await call("/local-admin/api/users/batch", { method: "PATCH", admin: true, body: { uids: [uid], accountType: "active" } })).data;
    assert.equal(batch.changed, 1);
    sessions.set(deviceId, (await enroll(request, "login", credentials, firstKey)).session);
    await call("/api/account/delete", { method: "POST", body: { deviceId, uid, password: "wrong" }, status: 401 });
    await call("/api/account/delete", { method: "POST", body: { deviceId, uid, password: testPassword } });
    assert.deepEqual((await call("/local-admin/api/users", { admin: true })).data.users, []);
  });

  await t.test("旧登录记录接口已移除", async () => {
    await call("/local-admin/api/admin-login-records", { admin: true, status: 404 });
  });
});
