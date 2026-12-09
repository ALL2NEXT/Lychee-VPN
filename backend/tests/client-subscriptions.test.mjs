import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { initializeWorkerDatabases, workerDatabases } from "./support/storage.mjs";

test("客户端按会话获取可用订阅，下载时再次校验完整权限", async (t) => {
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
  await initializeWorkerDatabases(mf);

  async function call(path, { method = "GET", body, admin = false, accessToken, status = 200 } = {}) {
    const response = await mf.dispatchFetch("https://worker.test" + path, {
      method,
      headers: {
        ...(body === undefined ? {} : { "content-type": "application/json" }),
        ...(admin ? { authorization: "Bearer local-test-token" } : {}),
        ...(accessToken ? { authorization: `Bearer ${accessToken}` } : {}),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    const text = await response.text();
    assert.equal(response.status, status, `${method} ${path}: ${text}`);
    return {
      response,
      data: response.headers.get("content-type")?.includes("application/json") ? JSON.parse(text) : text,
    };
  }

  const humanDevice = "a".repeat(64);
  const robotDevice = "b".repeat(64);
  const unregisteredDevice = "c".repeat(64);
  const content = "vless://id@example.com:443#test";
  const state = {
    settings: { websiteUrl: "https://example.com" },
    subscriptionGroups: [
      { id: "human", allowedIdentityTypes: ["human"], subscriptions: [{ id: "11", name: "真人线路", content }] },
      { id: "robot", allowedIdentityTypes: ["bot"], subscriptions: [{ id: "22", name: "机器人线路", content }] },
      { id: "vip", allowedMembershipTypes: ["member"], subscriptions: [{ id: "33", name: "会员线路", content }] },
      { id: "common", subscriptions: [{ id: "44", name: "公共账号线路", content }] },
      { id: "version", minAppVersion: "1.2", maxAppVersion: "1.2.0", subscriptions: [{ id: "55", name: "版本线路", content }] },
      { id: "disabled", enabled: false, subscriptions: [{ id: "66", content }] },
      { id: "disabled-source", subscriptions: [{ id: "77", enabled: false, content }] },
      { id: "multi", name: "Multi-line", subscriptions: [{ id: "88", content }, { id: "89", content }] },
      { id: "banned", allowedStatuses: ["banned"], subscriptions: [{ id: "99", name: "封禁线路", content }] },
    ],
  };
  const humanCredentials = { deviceId: humanDevice, email: "human@example.com", password: "test-password", appVersion: "1.2.0" };
  const { data: humanRegistration } = await call("/api/account/register", { method: "POST", body: humanCredentials });
  const { data: robotRegistration } = await call("/api/account/register", { method: "POST", body: { deviceId: robotDevice, email: "robot@example.com", password: "test-password", appVersion: "1.0.0" } });
  let humanToken = humanRegistration.session.accessToken;
  const robotToken = robotRegistration.session.accessToken;
  const usersDb = await mf.getD1Database("USERS_DB");
  await usersDb.prepare("UPDATE users_mb SET identity_type = 'bot', email = 'robot@example.com', vip_expires_at = ? WHERE id = (SELECT user_id FROM user_devices_mb WHERE device_id = ?)")
    .bind(new Date(Date.now() + 86_400_000).toISOString(), robotDevice).run();
  await call("/local-admin/api/state", { method: "PUT", admin: true, body: state });
  const list = async (accessToken) => (await call("/api/client", { accessToken })).data;

  await t.test("会话必填，查询参数不能伪造账号、设备或订阅权限", async () => {
    assert.equal((await call("/api/client", { status: 401 })).data.error, "access_token_required");
    await call("/api/client?deviceId=invalid", { status: 401 });
    await call(`/api/client?deviceId=${unregisteredDevice}`, { status: 401 });
    const result = await call(`/api/client?deviceId=${robotDevice}&uid=${robotRegistration.account.uid}&identityType=bot&vipActive=true&accountType=formal`, { accessToken: humanToken });
    assert.deepEqual(result.data.subscriptions.map((source) => source.id), ["11", "44", "55", "88", "89"]);
    assert.equal(result.response.headers.get("cache-control"), "no-store");
  });

  await t.test("按真人、机器人、会员及版本筛选，身份和权限规则不下发", async () => {
    const human = await list(humanToken);
    const robot = await list(robotToken);
    assert.deepEqual(human.subscriptions.map((source) => source.id), ["11", "44", "55", "88", "89"]);
    assert.deepEqual(robot.subscriptions.map((source) => source.id), ["22", "33", "44", "88", "89"]);
    for (const result of [human, robot]) {
      for (const source of result.subscriptions) {
        assert.deepEqual(Object.keys(source).sort(), ["enabled", "id", "name", "url"]);
        const download = await call(new URL(source.url).pathname, { accessToken: result === human ? humanToken : robotToken });
        assert.equal(download.data, content);
      }
      assert.equal(Object.hasOwn(result, "notice"), false);
      assert.equal(Object.hasOwn(result, "appUpdate"), false);
      assert.equal(result.settings.websiteUrl, "https://example.com");
    }
    await call(`/api/subscription/22?deviceId=${robotDevice}`, { accessToken: humanToken, status: 403 });
    await call(`/api/subscription/11?deviceId=${humanDevice}`, { accessToken: robotToken, status: 403 });
  });

  await t.test("设备版本区间包含边界，并排除过低或过高的版本", async () => {
    for (const version of ["1.1.9", "1.2.1"]) {
      await call("/api/account/sync", { method: "POST", accessToken: humanToken, body: { deviceId: robotDevice, appVersion: version } });
      assert.equal((await list(humanToken)).subscriptions.some((source) => source.id === "55"), false);
      await call("/api/subscription/55", { accessToken: humanToken, status: 403 });
    }
    await call("/api/account/sync", { method: "POST", accessToken: humanToken, body: { appVersion: "1.2.0" } });
    assert.equal((await list(humanToken)).subscriptions.some((source) => source.id === "55"), true);
  });

  await t.test("账号或设备封禁后拒绝订阅请求", async () => {
    await usersDb.prepare("INSERT INTO device_bans_mb (device_row_id, source_uid, reason, banned_at) SELECT d.id, u.uid, 'test_device_ban', ? FROM user_devices_mb d JOIN users_mb u ON u.id = d.user_id WHERE d.device_id = ?")
      .bind(new Date().toISOString(), humanDevice).run();
    assert.equal((await call("/api/client", { accessToken: humanToken, status: 403 })).data.error, "device_banned");
    await usersDb.prepare("UPDATE device_bans_mb SET lifted_at = ? WHERE reason = 'test_device_ban'")
      .bind(new Date().toISOString()).run();
    assert.equal((await call("/api/client", { accessToken: humanToken, status: 401 })).data.error, "session_revoked");
    humanToken = (await call("/api/account/login", { method: "POST", body: humanCredentials })).data.session.accessToken;
    await usersDb.prepare("UPDATE users_mb SET status = 'banned' WHERE id = (SELECT user_id FROM user_devices_mb WHERE device_id = ?)").bind(humanDevice).run();
    assert.equal((await call("/api/client", { accessToken: humanToken, status: 403 })).data.error, "account_banned");
    await usersDb.prepare("UPDATE users_mb SET status = 'active' WHERE id = (SELECT user_id FROM user_devices_mb WHERE device_id = ?)").bind(humanDevice).run();
    assert.equal((await call("/api/client", { accessToken: humanToken, status: 401 })).data.error, "session_revoked");
    humanToken = (await call("/api/account/login", { method: "POST", body: humanCredentials })).data.session.accessToken;
  });

  await t.test("获取列表后权限被撤销仍拒绝下载，空列表仍返回客户端设置", async () => {
    assert.ok((await list(humanToken)).subscriptions.length > 0);
    const updated = { ...state, subscriptionGroups: state.subscriptionGroups.map((group) => ({ ...group, allowedIdentityTypes: [] })) };
    await call("/local-admin/api/state", { method: "PUT", admin: true, body: updated });
    await call("/api/subscription/11", { accessToken: humanToken, status: 403 });
    const empty = await list(humanToken);
    assert.deepEqual(empty.subscriptions, []);
    assert.equal(empty.settings.websiteUrl, "https://example.com");
    assert.equal(Object.hasOwn(empty, "notice"), false);
    assert.equal(Object.hasOwn(empty, "appUpdate"), false);
  });

  await t.test("Worker D1 stores a subscription larger than a D1 row and returns intact UTF-8", async () => {
    const uri = "vless://id@example.com:443#";
    const partBytes = 1024 * 1024;
    const large = uri + "a".repeat(partBytes - uri.length - 1) + "🙂" + "b".repeat(partBytes - 3);
    await call("/local-admin/api/state", {
      method: "PUT", admin: true,
      body: { subscriptionGroups: [{ id: "large", subscriptions: [{ id: "101", content: large }] }] },
    });
    const catalog = await list(humanToken);
    assert.equal(catalog.subscriptionVersions["101"], 1);
    const response = await call("/api/subscription/101", { accessToken: humanToken });
    const digest = (value) => createHash("sha256").update(value).digest("hex");
    assert.equal(digest(response.data), digest(large));
    const db = await mf.getD1Database("SUBSCRIPTIONS_DB");
    const chunks = await db.prepare(
      "SELECT length(CAST(content AS BLOB)) AS size FROM subscription_body_parts WHERE source_id = '101' ORDER BY part_index",
    ).all();
    assert.deepEqual(chunks.results.map((chunk) => chunk.size), [partBytes - 1, partBytes, 1]);
  });
});
