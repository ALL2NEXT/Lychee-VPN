import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import assert from "node:assert/strict";
import { readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { setTimeout } from "node:timers/promises";
import test from "node:test";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { initializeWorkerDatabases, workerDatabases } from "./support/storage.mjs";
import { normalizeClientIp } from "../server/infrastructure/http/client-ip.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import { recordUserIpRelation, pruneUserIpRelations } from "../server/modules/device/user-ip.repository.ts";
import { USER_SCHEMA_VERSION } from "../server/infrastructure/storage/user-schema.ts";

test("IP 规范化合并 IPv6 别名，并拒绝无效地址和转发链", () => {
  assert.equal(normalizeClientIp(" 192.0.2.65 "), "192.0.2.65");
  assert.equal(normalizeClientIp("2001:0DB8:0000:0000:0000:0000:0000:0001"), "2001:db8::1");
  assert.equal(normalizeClientIp("::ffff:192.0.2.65"), "192.0.2.65");
  assert.equal(normalizeClientIp("::ffff:c000:241"), "192.0.2.65");
  for (const value of ["", null, {}, "256.1.1.1", "192.0.2.65, 198.51.100.1", "host.test", "::1%eth0", "[::1]", ":::", "1.2.3"]) {
    assert.equal(normalizeClientIp(value), "", String(value));
  }
});

test("IP 与用户关联按成功请求采集，可双向查询并保留历史", async (t) => {
  const buildDir = fileURLToPath(new URL("../.wrangler/build/", import.meta.url));
  const assets = readdirSync(buildDir).filter(name => /\.(html|css|client\.js)$/.test(name));
  const mf = new Miniflare(convertV4MiniflareOptions({
    cf: false,
    modulesRoot: buildDir,
    modules: [
      { type: "ESModule", path: join(buildDir, "serverless.js") },
      ...assets.map(name => ({ type: "Text", path: join(buildDir, name) })),
    ],
    compatibilityDate: "2026-08-14",
    compatibilityFlags: ["nodejs_compat"],
    d1Databases: [...workerDatabases, "LEGACY_DB"],
    bindings: { ADMIN_PATH: "local-admin", ADMIN_TOKEN: "local-test-token" },
  }));
  t.after(() => mf.dispose());
  await initializeWorkerDatabases(mf);
  const db = await mf.getD1Database("USERS_DB");
  const ip1 = "192.0.2.65";
  const ip2 = "198.51.100.2";
  const ip3 = "203.0.113.3";
  const deviceA = "a".repeat(64);
  const deviceB = "b".repeat(64);
  let uidA;
  let uidB;
  let tokenA;
  let transferredToken;

  async function call(path, { method = "GET", body, admin = false, accessToken, status = 200, ip = ip1, extraHeaders = {} } = {}) {
    const response = await mf.dispatchFetch("https://worker.test" + path, {
      method,
      headers: {
        "CF-Connecting-IP": ip,
        ...extraHeaders,
        ...(body === undefined ? {} : { "content-type": "application/json" }),
        ...(admin ? { authorization: "Bearer local-test-token" } : {}),
        ...(accessToken ? { authorization: "Bearer " + accessToken } : {}),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    const text = await response.text();
    assert.equal(response.status, status, method + " " + path + ": " + text);
    return response.headers.get("content-type")?.includes("application/json") ? JSON.parse(text) : text;
  }
  async function eventually(check) {
    for (let attempt = 0; attempt < 100; attempt += 1) {
      if (await check()) return;
      await setTimeout(20);
    }
    assert.fail("后台关联写入未在预期时间内完成");
  }
  const links = (query = "") => call("/local-admin/api/ip-relations" + query, { admin: true });
  const row = (uid, deviceId, ip) => db.prepare(
    "SELECT * FROM relation_details WHERE user_uid = ? AND device_id = ? AND ip = ?",
  ).bind(uid, deviceId, ip).first();

  await t.test("USERS_DB v37 migration resets ambiguous IP totals atomically and preserves valid usage", async () => {
    const legacy = await mf.getD1Database("LEGACY_DB");
    const fixture = new DatabaseSync(":memory:");
    fixture.exec(readFileSync(new URL("./support/users-v45.sql",import.meta.url),"utf8"));
    await legacy.batch(fixture.prepare("SELECT sql FROM sqlite_schema WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' ORDER BY rowid").all().map(r=>legacy.prepare(r.sql)));
    for (const table of ["app_schema_mb","app_display_settings","app_update_settings","registration_settings","download_proxy_authorizations","device_login_policy_mb","security_policy_settings_mb"]) {
      const row=fixture.prepare("SELECT * FROM "+table).get();
      await legacy.prepare("INSERT INTO "+table+" VALUES ("+Object.keys(row).map(()=>"?").join(",")+")").bind(...Object.values(row)).run();
    }
    fixture.close();
    await legacy.batch([
      legacy.prepare("DROP INDEX IF EXISTS idx_client_security_reports_device_status_mb"),
      legacy.prepare("DROP INDEX IF EXISTS idx_client_security_reports_finding_device_mb"),
      legacy.prepare("ALTER TABLE client_security_reports_mb DROP COLUMN user_uid"),
      legacy.prepare("DROP TABLE user_session_refresh_history_mb"),
      legacy.prepare("DROP TABLE user_sessions_mb"),
      legacy.prepare("DROP TABLE account_device_ip_stats_mb"),
      legacy.prepare("DROP TABLE device_account_links_mb"),
      legacy.prepare("DROP TABLE device_bans_mb"),
      legacy.prepare("DROP TABLE user_devices_mb"),
      legacy.prepare(`CREATE TABLE user_devices_mb (
        id INTEGER PRIMARY KEY, user_id INTEGER, device_id TEXT NOT NULL UNIQUE,
        brand TEXT NOT NULL DEFAULT '', model TEXT NOT NULL DEFAULT '', android_version TEXT NOT NULL DEFAULT '',
        android_sdk INTEGER NOT NULL DEFAULT 0, app_version TEXT NOT NULL DEFAULT '',
        created_at TEXT NOT NULL, last_seen_at TEXT NOT NULL,
        FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
      )`),
      legacy.prepare(`CREATE TABLE device_account_links_mb (
        id INTEGER PRIMARY KEY, device_row_id INTEGER NOT NULL, user_id INTEGER, user_uid TEXT NOT NULL,
        first_bound_at TEXT NOT NULL, last_bound_at TEXT NOT NULL, UNIQUE (device_row_id, user_uid),
        FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE,
        FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
      )`),
      legacy.prepare("CREATE INDEX idx_device_account_links_mb_user ON device_account_links_mb(user_id, device_row_id) WHERE user_id IS NOT NULL"),
      legacy.prepare(`CREATE TABLE device_bans_mb (
        device_row_id INTEGER NOT NULL, source_uid TEXT NOT NULL, reason TEXT NOT NULL, banned_at TEXT NOT NULL,
        lifted_at TEXT, PRIMARY KEY (device_row_id, source_uid, reason),
        FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE
      )`),
      legacy.prepare(`CREATE TABLE user_sessions_mb (
        id TEXT PRIMARY KEY, user_id INTEGER NOT NULL, device_row_id INTEGER NOT NULL,
        access_token_hash TEXT NOT NULL UNIQUE, refresh_token_hash TEXT NOT NULL UNIQUE,
        created_at TEXT NOT NULL, access_expires_at TEXT NOT NULL, refresh_expires_at TEXT NOT NULL,
        absolute_expires_at TEXT NOT NULL, last_used_at TEXT NOT NULL, revoked_at TEXT,
        revoke_reason TEXT NOT NULL DEFAULT '',
        FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE,
        FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE
      )`),
      legacy.prepare(`CREATE TABLE user_session_refresh_history_mb (
        session_id TEXT NOT NULL, token_hash TEXT NOT NULL UNIQUE, used_at TEXT NOT NULL,
        PRIMARY KEY (session_id, token_hash),
        FOREIGN KEY (session_id) REFERENCES user_sessions_mb(id) ON DELETE CASCADE
      )`),
      legacy.prepare("INSERT INTO users_mb (id, uid, nickname, email, password_hash, created_at) VALUES (1, 'legacy-uid', 'Legacy', 'legacy@example.com', '', '2026-10-01T00:00:00+08:00')"),
      legacy.prepare("INSERT INTO user_devices_mb (id, user_id, device_id, created_at, last_seen_at) VALUES (1, 1, ?, '2026-10-01T00:00:00+08:00', '2026-10-01T00:00:00+08:00')").bind("a".repeat(64)),
      legacy.prepare("INSERT INTO device_account_links_mb VALUES (1, 1, 1, 'legacy-uid', '2026-10-01T00:00:00+08:00', '2026-10-02T00:00:00+08:00')"),
      legacy.prepare("INSERT INTO user_sessions_mb VALUES ('legacy-session', 1, 1, 'access-hash', 'refresh-hash', '2026-10-01T00:00:00+08:00', '2026-10-02T00:00:00+08:00', '2026-11-01T00:00:00+08:00', '2026-11-01T00:00:00+08:00', '2026-10-01T00:00:00+08:00', NULL, '')"),
      legacy.prepare("INSERT INTO user_session_refresh_history_mb VALUES ('legacy-session', 'old-refresh-hash', '2026-10-01T01:00:00+08:00')"),
      legacy.prepare("DROP INDEX idx_user_usage_mb_user_ended"),
      legacy.prepare("DROP INDEX idx_user_usage_mb_day_user"),
      legacy.prepare("ALTER TABLE user_usage_mb RENAME TO user_usage_mb_v38_fixture"),
      legacy.prepare(`CREATE TABLE user_usage_mb (
        user_id INTEGER,
        session_id TEXT NOT NULL,
        subscription_group_name TEXT NOT NULL DEFAULT '',
        started_at TEXT NOT NULL,
        ended_at TEXT NOT NULL,
        reported_at TEXT NOT NULL,
        usage_day TEXT GENERATED ALWAYS AS (substr(started_at, 1, 10)) VIRTUAL,
        upload_bytes INTEGER NOT NULL DEFAULT 0,
        download_bytes INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (user_id, session_id),
        FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
      )`),
      legacy.prepare("INSERT INTO user_usage_mb (user_id, session_id, started_at, ended_at, reported_at) VALUES (1, 'valid-session', '2026-10-01T00:00:00+08:00', '2026-10-01T00:01:00+08:00', '2026-10-01T00:01:00+08:00'), (NULL, 'orphan-session', '2026-10-01T00:00:00+08:00', '2026-10-01T00:01:00+08:00', '2026-10-01T00:01:00+08:00')"),
      legacy.prepare("DROP TABLE user_usage_mb_v38_fixture"),
      legacy.prepare("CREATE INDEX idx_user_usage_mb_user_ended ON user_usage_mb(user_id, ended_at DESC)"),
      legacy.prepare("CREATE INDEX idx_user_usage_mb_day_user ON user_usage_mb(usage_day, user_id)"),
      legacy.prepare(`CREATE TABLE user_ip_links_mb (
        user_uid TEXT NOT NULL, ip TEXT NOT NULL, user_id INTEGER,
        first_seen_at TEXT NOT NULL, last_seen_at TEXT NOT NULL, last_device_id TEXT NOT NULL,
        request_count INTEGER NOT NULL, subscription_count INTEGER NOT NULL, login_count INTEGER NOT NULL,
        PRIMARY KEY (user_uid, ip), FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
      )`),
      legacy.prepare("INSERT INTO user_ip_links_mb VALUES ('legacy-uid', '192.0.2.1', 1, '2026-10-01T00:00:00+08:00', '2026-10-01T00:01:00+08:00', ?, 9, 2, 1)").bind("a".repeat(64)),
      legacy.prepare("UPDATE app_schema_mb SET version = 37 WHERE component = 'users'"),
      legacy.prepare("CREATE TABLE user_usage_mb_v37 (value TEXT)"),
    ]);

    await assert.rejects(initializeUserSchemaDatabase(legacy));
    assert.equal((await legacy.prepare("SELECT version FROM app_schema_mb WHERE component = 'users'").first()).version, 37);
    assert.equal((await legacy.prepare("SELECT COUNT(*) AS count FROM sqlite_schema WHERE type = 'table' AND name = 'user_ip_links_mb'").first()).count, 1);
    assert.equal((await legacy.prepare("SELECT COUNT(*) AS count FROM sqlite_schema WHERE type = 'table' AND name = 'account_device_ip_stats_mb'").first()).count, 0);
    assert.equal((await legacy.prepare("SELECT COUNT(*) AS count FROM user_usage_mb").first()).count, 2);

    await legacy.prepare("DROP TABLE user_usage_mb_v37").run();
    assert.equal(await initializeUserSchemaDatabase(legacy), USER_SCHEMA_VERSION);
    assert.equal((await legacy.prepare("SELECT COUNT(*) AS count FROM sqlite_schema WHERE type = 'table' AND name = 'user_ip_links_mb'").first()).count, 0);
    assert.equal((await legacy.prepare("SELECT COUNT(*) AS count FROM relation_details").first()).count, 0);
    assert.deepEqual((await legacy.prepare("SELECT session_id FROM user_usage_mb").all()).results.map(result => result.session_id), ["valid-session"]);
    assert.equal((await legacy.prepare("SELECT COUNT(*) AS count FROM user_sessions_mb WHERE id = 'legacy-session'").first()).count, 1);
    assert.equal((await legacy.prepare("SELECT COUNT(*) AS count FROM user_session_refresh_history_mb WHERE token_hash = 'old-refresh-hash'").first()).count, 1);
    assert.equal((await legacy.prepare("SELECT COUNT(*) AS count FROM migration_unlocated_v45 WHERE user_uid = 'legacy-uid'").first()).count, 1);
    const deviceColumns = (await legacy.prepare("PRAGMA table_info(user_devices_mb)").all()).results;
    assert.equal(deviceColumns.some(column => column.name === "user_id" || column.name === "created_at"), false);
    assert.equal(deviceColumns.some(column => column.name === "first_seen_at"), true);
    assert.equal((await legacy.prepare("SELECT first_seen_at FROM user_devices_mb WHERE id = 1").first()).first_seen_at, Date.parse("2026-10-01T00:00:00+08:00"));
    const usageUserColumn = (await legacy.prepare("PRAGMA table_info(user_usage_mb)").all()).results.find(column => column.name === "user_id");
    assert.equal(Number(usageUserColumn.notnull), 1);
    assert.equal((await legacy.prepare("PRAGMA foreign_key_list(user_usage_mb)").all()).results[0].on_delete, "CASCADE");
    assert.equal((await legacy.prepare("PRAGMA foreign_key_list(account_device_ip_relations_mb)").all()).results.length,3);
  });

  await t.test("注册、配置和订阅请求建立多对多关系，管理接口鉴权且统计随查询变化", async () => {
    assert.equal((await call("/health")).database.schemaVersion, USER_SCHEMA_VERSION);
    await call("/local-admin/api/state", {
      method: "PUT", admin: true,
      body: { subscriptionGroups: [{ id: "public", subscriptions: [{ id: "11", content: "vless://id@example.com:443#test" }] }] },
    });
    const registered = await call("/api/account/register", { method: "POST", body: { deviceId: deviceA, email: "ip-user@example.com", password: "ip-test-password-123" } });
    uidA = registered.account.uid;
    tokenA = registered.session.accessToken;
    uidB = (await call("/api/account/register", { method: "POST", body: { deviceId: deviceB, email: "ip-user-b@example.com", password: "ip-test-password-123" } })).account.uid;
    await call("/api/client", { accessToken: tokenA });
    await call("/api/subscription/11", { accessToken: tokenA });
    await call("/api/client", { ip: ip2, accessToken: tokenA });
    await eventually(async () => Number((await row(uidA, deviceA, ip1))?.request_count) === 3 && Boolean(await row(uidA, deviceA, ip2)) && Boolean(await row(uidB, deviceB, ip1)));
    await call("/local-admin/api/ip-relations", { status: 401 });
    const byIp = await links("?ip=" + ip1);
    assert.equal(byIp.total, 1);
    assert.deepEqual(new Set(byIp.relations.map(link => link.userUid)), new Set([uidA, uidB]));
    assert.deepEqual(byIp.stats, {
      relationCount: 2, userCount: 2, deviceCount: 2, ipCount: 1,
      requestCount: 4, subscriptionCount: 1, loginCount: 0,
    });
    const byUser = await links("?uid=" + uidA + "&direction=user");
    assert.equal(byUser.total, 1);
    assert.deepEqual(new Set(byUser.relations.map(link => link.ip)), new Set([ip1, ip2]));
    assert.deepEqual(byUser.stats, {
      relationCount: 2, userCount: 1, deviceCount: 1, ipCount: 2,
      requestCount: 4, subscriptionCount: 1, loginCount: 0,
    });
    for (const [column,index] of [["user_id","PRIMARY KEY"],["device_id","relations_device_ip"],["ip_id","relations_ip_user"]]) {
      const plan = await db.prepare("EXPLAIN QUERY PLAN SELECT * FROM account_device_ip_relations_mb WHERE "+column+"=1").all();
      assert.ok(plan.results.some(r => r.detail.includes(index)),JSON.stringify(plan.results));
    }

    assert.equal(byIp.relations.find(link => link.userUid === uidA).subscriptionCount, 1);
    const paged = await links("?ip=" + ip1 + "&direction=user&limit=1&offset=1");
    assert.equal(paged.total, 2);
    assert.equal(paged.groups.length, 1);
    assert.equal(paged.relations.length, 1);
    assert.deepEqual(paged.stats, byIp.stats);
    await call("/local-admin/api/ip-relations?ip=invalid", { admin: true, status: 400 });
    await call("/local-admin/api/ip-relations?uid=invalid", { admin: true, status: 400 });
    await call("/local-admin/api/ip-relations?deviceId=invalid", { admin: true, status: 400 });

    const userPage = await call(`/local-admin/api/users?limit=1&q=${encodeURIComponent(uidA)}&status=active&identityType=human`, { admin: true });
    assert.equal(userPage.totalCount, 1);
    assert.equal(userPage.users[0].uid, uidA);
    assert.equal(Object.hasOwn(userPage.users[0], "ipRelations"), false);
    const userIpRelations = await call(`/local-admin/api/users/${encodeURIComponent(uidA)}/ip-relations`, { admin: true });
    assert.equal(userIpRelations.relations.length, 2);
    assert.deepEqual(new Set(userIpRelations.relations.map(relation => relation.ip)), new Set([ip1, ip2]));
  });

  await t.test("失败登录不关联目标账户，成功切换账户保留当次身份与旧关系", async () => {
    const credentials = { deviceId: deviceA, email: "ip-user@example.com", password: "ip-test-password-123" };
    await call("/api/account/login", { method: "POST", ip: ip3, body: { ...credentials, deviceId: deviceB, password: "wrong-password" }, status: 401 });
    assert.equal((await links("?ip=" + ip3)).total, 0);
    transferredToken = (await call("/api/account/login", { method: "POST", ip: ip3, body: { ...credentials, deviceId: deviceB } })).session.accessToken;
    await eventually(async () => Number((await row(uidA, deviceB, ip3))?.login_count) === 1);
    assert.equal(await row(uidB, deviceB, ip3), null);
    assert.ok(await row(uidB, deviceB, ip1));
    await call("/api/client", { ip: ip3, accessToken: transferredToken });
    await eventually(async () => Number((await row(uidA, deviceB, ip3))?.request_count) === 2);
    await call("/api/client", { ip: ip1, accessToken: transferredToken });
    await eventually(async () => Boolean(await row(uidA, deviceB, ip1)));
    const sharedIp = await links("?ip=" + ip1);
    assert.deepEqual(sharedIp.stats, {
      relationCount: 3, userCount: 2, deviceCount: 2, ipCount: 1,
      requestCount: 5, subscriptionCount: 1, loginCount: 0,
    });
    assert.equal(sharedIp.total, 1);
    const byDevice = await links("?deviceId=" + deviceB + "&direction=device");
    assert.equal(byDevice.total, 1);
    assert.deepEqual(byDevice.stats, {
      relationCount: 3, userCount: 2, deviceCount: 1, ipCount: 2,
      requestCount: 4, subscriptionCount: 0, loginCount: 1,
    });
    assert.deepEqual(new Set(byDevice.relations.map(link => link.userUid)), new Set([uidA, uidB]));
    const spoofIp = "203.0.113.4";
    await call("/api/client?deviceId=" + deviceB + "&uid=" + uidB, { ip: spoofIp, accessToken: tokenA });
    await eventually(async () => Boolean(await row(uidA, deviceA, spoofIp)));
    assert.equal(await row(uidB, deviceB, spoofIp), null);

  });

  await t.test("失败请求和无效 IP 不影响三元关系", async () => {

    const independentIp = "203.0.113.5";
    await call("/api/client", { ip: independentIp, accessToken: tokenA });
    await eventually(async () => Boolean(await row(uidA, deviceA, independentIp)));

    await call("/api/client", { ip: independentIp, accessToken: tokenA });
    await eventually(async () => Number((await row(uidA, deviceA, independentIp))?.request_count) === 2);
    assert.equal((await links("?ip=" + independentIp)).relations[0].requestCount, 2);
    const user = await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(uidA).first();
    const noLogsIp = "203.0.113.8";
    await recordUserIpRelation(
      { USERS_DB: db },
      { userId: user.id, uid: uidA, deviceId: deviceA, source: "session" },
      { ip: noLogsIp, isSubscription: false, status: 200, occurredAt: "2026-10-11T12:00:00+08:00" },
    );
    assert.equal((await row(uidA, deviceA, noLogsIp)).request_count, 1);
    assert.equal(Number((await row(uidA, deviceA, independentIp)).request_count), 2);
    const before = (await links()).total;
    for (const ip of ["invalid", ""]) {
      await call("/api/client", { ip, accessToken: tokenA, extraHeaders: { "X-Forwarded-For": "203.0.113.99" } });
    }
    assert.equal((await links()).total, before);
    assert.equal((await links("?ip=203.0.113.99")).total, 0);
    await recordUserIpRelation({ USERS_DB: db }, { userId: user.id, uid: uidA, deviceId: "c".repeat(64), source: "session" }, {
      ip: "203.0.113.98", isSubscription: false, status: 200, occurredAt: "2026-10-01T12:00:00+08:00",
    });
    await recordUserIpRelation({ USERS_DB: db }, { userId: user.id, uid: uidB, deviceId: deviceA, source: "session" }, {
      ip: "203.0.113.97", isSubscription: false, status: 200, occurredAt: "2026-10-01T12:00:00+08:00",
    });
    assert.equal((await links("?ip=203.0.113.98")).total, 0);
    assert.equal((await links("?ip=203.0.113.97")).total, 0);
  });

  await t.test("等价 IPv6 地址合并，并发请求不会覆盖累计次数", async () => {
    const ip = "2001:db8::1";
    await call("/api/client", { ip: "2001:0DB8:0000:0000:0000:0000:0000:0001", accessToken: tokenA });
    await call("/api/client", { ip, accessToken: tokenA });
    await eventually(async () => Number((await row(uidA, deviceA, ip))?.request_count) === 2);
    await Promise.all(Array.from({ length: 12 }, () => call("/api/client", { ip, accessToken: tokenA })));
    await eventually(async () => Number((await row(uidA, deviceA, ip))?.request_count) === 14);
    const data = await links("?ip=2001:0DB8:0:0:0:0:0:1");
    assert.equal(data.total, 1);
    assert.equal(data.relations[0].ip, ip);
    assert.equal(data.relations[0].requestCount, 14);
  });

  await t.test("异步写入乱序仍保留正确首末时间及最后设备", async () => {
    const user = await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(uidA).first();
    const identity = { userId: user.id, uid: uidA, deviceId: deviceA, source: "session" };
    const ip = "203.0.113.6";
    await recordUserIpRelation({ USERS_DB: db }, identity, { ip, isSubscription: false, status: 200, occurredAt: "2026-10-01T12:00:00+08:00" });
    await recordUserIpRelation({ USERS_DB: db }, identity, { ip, isSubscription: true, status: 200, occurredAt: "2026-10-01T11:00:00+08:00" });
    const relation = await row(uidA, deviceA, ip);
    assert.equal(relation.first_seen_at, "2026-10-01T03:00:00.000Z");
    assert.equal(relation.last_seen_at, "2026-10-01T04:00:00.000Z");
    assert.equal(relation.request_count, 2);
    assert.equal(relation.subscription_count, 1);
  });

  await t.test("定时清理过期三元关系及无引用 IP", async () => {
    const user = await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(uidA).first();
    const identity = { userId: user.id, uid: uidA, deviceId: deviceA, source: "session" };
    await recordUserIpRelation({ USERS_DB: db }, identity, {
      ip: "203.0.113.200", isSubscription: false, status: 200, occurredAt: "2025-01-01T00:00:00Z",
    });
    await recordUserIpRelation({ USERS_DB: db }, identity, {
      ip: "203.0.113.201", isSubscription: false, status: 200, occurredAt: "2026-11-01T00:00:00Z",
    });
    await db.prepare(`INSERT INTO ip_addresses_mb(ip, ip_type, first_seen_at, last_seen_at)
      VALUES ('203.0.113.202', 4, 1, 1)`).run();
    await pruneUserIpRelations({ USERS_DB: db }, Date.parse("2026-12-01T00:00:00Z"));
    assert.equal(await row(uidA, deviceA, "203.0.113.200"), null);
    assert.ok(await row(uidA, deviceA, "203.0.113.201"));
    assert.equal(await db.prepare("SELECT id FROM ip_addresses_mb WHERE ip = '203.0.113.200'").first(), null);
    assert.equal(await db.prepare("SELECT id FROM ip_addresses_mb WHERE ip = '203.0.113.202'").first(), null);
  });
  await t.test("单删和批量删除用户时级联清理账号 IP 统计与绑定", async () => {
    const device = await db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?").bind(deviceB).first();
    const user = await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(uidA).first();
    await db.batch([
      db.prepare("INSERT INTO user_usage_mb (user_id, session_id, started_at, ended_at, reported_at) VALUES (?, 'cascade-session', 1, 2, 2)").bind(user.id),
      db.prepare("INSERT INTO user_device_login_limits_mb (user_id, max_devices, updated_at) VALUES (?, 3, '2026-10-01T00:00:00+08:00')").bind(user.id),
      db.prepare("INSERT INTO notifications_mb (title, body, status, created_at, updated_at) VALUES ('Test', 'Test', 'published', '2026-10-01T00:00:00+08:00', '2026-10-01T00:00:00+08:00')"),
      db.prepare("INSERT INTO device_bans_mb (device_row_id, source_uid, reason, banned_at) VALUES (?, ?, 'manual', '2026-10-01T00:00:00+08:00')").bind(device.id, uidA),
    ]);
    const notification = await db.prepare("SELECT id FROM notifications_mb WHERE title = 'Test'").first();
    await db.prepare("INSERT INTO notification_reads_mb (notification_id, user_id, read_at) VALUES (?, ?, '2026-10-01T00:00:00+08:00')")
      .bind(notification.id, user.id).run();
    await call("/api/account/delete", {
      method: "POST", accessToken: tokenA, body: { password: "ip-test-password-123" },
    });
    const history = await links("?uid=" + uidA);
    assert.equal(history.total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM relation_details WHERE user_uid = ?").bind(uidA).first()).total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM user_usage_mb WHERE session_id = 'cascade-session'").first()).total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM user_sessions_mb WHERE user_id = ?").bind(user.id).first()).total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM user_device_login_limits_mb WHERE user_id = ?").bind(user.id).first()).total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM notification_reads_mb WHERE notification_id = ?").bind(notification.id).first()).total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM user_devices_mb WHERE id = ?").bind(device.id).first()).total, 1);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM device_history WHERE device_row_id = ? AND user_uid = ?").bind(device.id, uidA).first()).total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM device_bans_mb WHERE device_row_id = ? AND source_uid = ? AND lifted_at IS NULL").bind(device.id, uidA).first()).total, 1);

    await call(`/local-admin/api/users/${uidB}`, { method: "DELETE", admin: true });
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM relation_details WHERE user_uid = ?").bind(uidB).first()).total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM device_history WHERE user_uid = ?").bind(uidB).first()).total, 0);

    const batchDevice = "c".repeat(64);
    const batchUser = await call("/api/account/register", { method: "POST", body: {
      deviceId: batchDevice, email: "cascade-batch@example.com", password: "ip-test-password-123",
    } });
    const batchUid = batchUser.account.uid;
    await eventually(async () => (await links("?uid="+batchUid)).total > 0);


    await call("/local-admin/api/users/batch", { method: "DELETE", admin: true, body: { uids: [batchUid] } });
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM relation_details WHERE user_uid = ?").bind(batchUid).first()).total, 0);
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM device_history WHERE user_uid = ?").bind(batchUid).first()).total, 0);
  });

  await t.test("关联存储异常不会传播到业务请求", async (t) => {
    const errors = [];
    t.mock.method(console, "error", message => errors.push(JSON.parse(message)));
    await assert.doesNotReject(recordUserIpRelation(
      { USERS_DB: { prepare() { throw new Error("database unavailable"); } } },
      { userId: 1, uid: uidA, deviceId: deviceA, source: "session" },
      { ip: ip1, isSubscription: false, status: 200, occurredAt: "2026-10-11T12:00:00+08:00" },
    ));
    assert.deepEqual(errors, [{ message: "user_ip_link_write_failed" }]);
  });

});
