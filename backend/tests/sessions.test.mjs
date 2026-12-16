import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { once } from "node:events";
import { mkdtempSync, readFileSync, readdirSync, rmSync } from "node:fs";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { DatabaseSync } from "node:sqlite";
import { setTimeout } from "node:timers/promises";
import test from "node:test";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { initializeWorkerDatabases, workerDatabases } from "./support/storage.mjs";
import { buildLinux } from "../scripts/build-linux.mjs";
import { USER_SCHEMA_MIGRATIONS, USER_SCHEMA_STATEMENTS, USER_SCHEMA_VERSION } from "../server/infrastructure/storage/user-schema.ts";
import { pruneSessionData } from "../server/modules/session/index.ts";

const hash = (value) => createHash("sha256").update(value).digest("hex");
const offsetIso = (epoch, offsetHours = 8) =>
  new Date(epoch + offsetHours * 60 * 60 * 1_000).toISOString().replace(/Z$/, `+${String(offsetHours).padStart(2, "0")}:00`);
const deviceA = "a".repeat(64);
const deviceB = "b".repeat(64);
const deviceC = "c".repeat(64);
const deviceD = "d".repeat(64);
const password = "sample-password-123";
const credentials = { email: "alice@example.test", password, deviceId: deviceA };

function dispatcher(fetch, base = "https://test.invalid") {
  return async (path, options = {}) => {
    const { method = "GET", body, access, admin, ip = "203.0.113.35" } = options;
    const headers = { "cf-connecting-ip": ip };
    if (access) headers.authorization = `Bearer ${access}`;
    if (admin) headers.authorization = "Bearer sample-admin-key";
    if (body) headers["content-type"] = "application/json";
    const response = await fetch(base + path, { method, headers, body: body && JSON.stringify(body) });
    const value = await response.json();
    return { ...value, accountStatus: value.status, status: response.status, headers: response.headers };
  };
}

function accountApi(call) {
  const post = (action, body, access, ip) => call(`/api/account/${action}`, { method: "POST", body, access, ip });
  return {
    register: (body = credentials) => post("register", body),
    login: (body = credentials, ip) => post("login", body, undefined, ip),
    refresh: (session) => post("refresh", { refreshToken: session.refreshToken }),
    logout: (session) => post("logout", undefined, session.accessToken),
    sync: (session, profile = {}) => post("sync", profile, session.accessToken),
  };
}

async function expectError(result, status, code) {
  const response = await result;
  assert.equal(response.status, status);
  assert.equal(response.error, code);
  assert.equal(response.session, undefined);
  return response;
}

test("D1 Worker issues, rotates, revokes and scopes user sessions by account and device", async (t) => {
  const root = fileURLToPath(new URL("../.wrangler/build/", import.meta.url));
  const worker = new Miniflare(convertV4MiniflareOptions({
    cf: false, modulesRoot: root,
    modules: [
      { type: "ESModule", path: join(root, "serverless.js") },
      ...readdirSync(root).filter((name) => /\.(html|css|client\.js)$/.test(name))
        .map((name) => ({ type: "Text", path: join(root, name) })),
    ],
    compatibilityDate: "2026-08-14", compatibilityFlags: ["nodejs_compat"],
    d1Databases: workerDatabases,
    bindings: { ADMIN_PATH: "local-admin", ADMIN_TOKEN: "sample-admin-key" },
  }));
  t.after(() => worker.dispose());
  const { ACTIVITY_DB: logsDb } = await initializeWorkerDatabases(worker);
  const db = await worker.getD1Database("USERS_DB");
  const call = dispatcher((...args) => worker.dispatchFetch(...args));
  const api = accountApi(call);
  const find = (session) => db.prepare("SELECT * FROM user_sessions_mb WHERE access_token_hash = ?")
    .bind(hash(session.accessToken)).first();
  const registered = await api.register();
  const alice = registered.account;
  let first = registered.session;
  let other = (await api.login({ ...credentials, deviceId: deviceB })).session;
  const bob = await api.register({ email: "bob@example.test", password, deviceId: deviceC });
  assert.equal(registered.status, 200);
  assert.equal(registered.headers.get("cache-control"), "no-store");
  assert.equal(first.tokenType, "Bearer");
  assert.equal(first.expiresIn, 900);
  for (const token of [first.accessToken, first.refreshToken, other.accessToken]) assert.match(token, /^[A-Za-z0-9_-]{43}$/);
  assert.equal(new Set([first.accessToken, first.refreshToken, other.accessToken]).size, 3);
  const row = await find(first);
  assert.equal(row.access_token_hash, hash(first.accessToken));
  assert.equal(row.refresh_token_hash, hash(first.refreshToken));
  assert.equal(row.refresh_expires_at - row.created_at, 30 * 86_400_000);
  assert.equal(row.absolute_expires_at - row.created_at, 90 * 86_400_000);
  assert.equal((await api.sync(first)).account.uid, alice.uid);
  assert.equal((await find(first)).last_used_at, row.last_used_at);

  const offsetSessionAccount = await api.register({ email: "offset-session@example.test", password, deviceId: deviceD });
  const offsetSessionRow = await find(offsetSessionAccount.session);
  const futureOffsetExpiry = Date.parse(offsetIso(Date.now() + 7 * 60 * 60 * 1_000));
  await db.prepare(`UPDATE user_sessions_mb SET access_expires_at = ?, refresh_expires_at = ?, absolute_expires_at = ?
    WHERE id = ?`).bind(futureOffsetExpiry, futureOffsetExpiry, futureOffsetExpiry, offsetSessionRow.id).run();
  assert.equal((await api.sync(offsetSessionAccount.session)).status, 200);
  const refreshedOffsetSession = await api.refresh(offsetSessionAccount.session);
  assert.equal(refreshedOffsetSession.status, 200);
  const pastOffsetExpiry = Date.parse(offsetIso(Date.now() - 60 * 60 * 1_000));
  await db.prepare("UPDATE user_sessions_mb SET absolute_expires_at = ? WHERE id = ?")
    .bind(pastOffsetExpiry, offsetSessionRow.id).run();
  await expectError(api.sync(refreshedOffsetSession.session), 401, "session_expired");
  await expectError(api.refresh(refreshedOffsetSession.session), 401, "session_expired");
  await db.prepare("DELETE FROM users_mb WHERE uid = ?").bind(offsetSessionAccount.account.uid).run();
  await db.prepare("DELETE FROM user_devices_mb WHERE device_id = ?").bind(deviceD).run();
  assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM user_devices_mb WHERE device_id = ?").bind(deviceD).first()).total, 0);
  assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM relation_details WHERE user_uid = ? AND device_id = ?")
    .bind(offsetSessionAccount.account.uid, deviceD).first()).total, 0);

  await expectError(api.login({ ...credentials, password: "incorrect-password" }), 401, "invalid_login_credentials");
  await expectError(call("/api/client"), 401, "access_token_required");
  await expectError(call("/api/client", { access: "bad-value" }), 401, "invalid_access_token");
  await expectError(call("/api/client", { access: first.refreshToken }), 401, "invalid_access_token");
  await expectError(api.refresh({ refreshToken: first.accessToken }), 401, "invalid_refresh_token");
  await expectError(call("/local-admin/api/users", { access: first.accessToken }), 401, "unauthorized");

  await t.test("expired access refreshes, the current tokens are replaced, and a replay revokes only that session", async () => {
    const past = Date.now() - 1_000;
    await db.prepare("UPDATE user_sessions_mb SET access_expires_at = ? WHERE id = ?").bind(past, row.id).run();
    await expectError(api.sync(first), 401, "access_token_expired");
    const refreshed = await api.refresh(first);
    assert.equal(refreshed.status, 200);
    assert.equal(refreshed.session.absoluteExpiresAt, first.absoluteExpiresAt);
    assert.notEqual(refreshed.session.accessToken, first.accessToken);
    assert.notEqual(refreshed.session.refreshToken, first.refreshToken);
    await expectError(api.sync(first), 401, "invalid_access_token");
    assert.equal((await api.sync(refreshed.session)).account.uid, alice.uid);
    const history = await db.prepare("SELECT * FROM user_session_refresh_history_mb WHERE session_id = ?").bind(row.id).first();
    assert.equal(history.token_hash, hash(first.refreshToken));
    assert.ok(Number.isSafeInteger(history.used_at));
    await expectError(api.refresh(first), 401, "session_revoked");
    await expectError(api.sync(refreshed.session), 401, "session_revoked");
    assert.equal((await find(refreshed.session)).revoke_reason, "refresh_token_replay");
    assert.equal((await api.sync(other)).account.uid, alice.uid);
    first = (await api.login()).session;
  });

  await t.test("concurrent reuse has one winner and replay revokes the winning rotation", async () => {
    const replies = await Promise.all([api.refresh(first), api.refresh(first)]);
    assert.deepEqual(replies.map((reply) => reply.status).sort(), [200, 401]);
    const winner = replies.find((reply) => reply.status === 200).session;
    assert.equal(replies.find((reply) => reply.status === 401).error, "session_revoked");
    await expectError(api.sync(winner), 401, "session_revoked");
    assert.equal((await api.sync(other)).status, 200);
    first = (await api.login()).session;
  });

  await t.test("subscriptions, notifications, security reports and profile changes use the verified owner", async () => {
    const forged = { uid: bob.account.uid, deviceId: deviceC };
    assert.equal((await api.sync(first, forged)).account.uid, alice.uid);
    assert.equal((await call("/api/account/profile", { method: "PATCH", access: first.accessToken,
      body: { ...forged, nickname: "Alice" } })).account.uid, alice.uid);
    assert.notEqual((await api.sync(bob.session)).account.nickname, "Alice");
    const newNotice = await call("/local-admin/api/notifications", { method: "POST", admin: true,
      body: { title: "News", body: "New release", status: "published" } });
    assert.equal(newNotice.status, 201);
    await expectError(call(`/api/client/notifications?deviceId=${deviceC}`), 401, "access_token_required");
    const aliceFeed = await call("/api/client/notifications", { access: first.accessToken });
    assert.equal(aliceFeed.unreadCount, 1);
    const read = await call(`/api/client/notifications/${aliceFeed.items[0].id}/read?uid=${bob.account.uid}`,
      { method: "POST", access: first.accessToken });
    assert.equal(read.ok, true);
    assert.equal((await call("/api/client/notifications", { access: first.accessToken })).unreadCount, 0);
    assert.equal((await call("/api/client/notifications", { access: bob.session.accessToken })).unreadCount, 1);
    assert.equal((await call("/api/client/notifications/read-all", { method: "POST", access: bob.session.accessToken })).ok, true);
    const vip = await call("/local-admin/api/vip-codes", { method: "POST", admin: true, body: { count: 1, durationDays: 7 } });
    const activated = await call("/api/account/activate-vip", { method: "POST", access: first.accessToken,
      body: { ...forged, code: vip.codes[0] } });
    assert.equal(activated.account.uid, alice.uid);
    assert.equal(activated.account.vipActive, true);
    assert.equal((await api.sync(bob.session)).account.vipActive, false);
    const securityQuery = new URLSearchParams({
      securityStatus: "flagged",
      securityCodes: JSON.stringify(["root_uid"]),
    });
    assert.equal((await call(`/api/client?${securityQuery}`, { access: first.accessToken })).status, 200);
    assert.equal(await db.prepare("SELECT device_id FROM client_security_reports_mb").first("device_id"), deviceA);
    assert.ok(!(await db.prepare("PRAGMA table_info(client_security_reports_mb)").all()).results.some(r => r.name === "user_uid"));
    await expectError(call("/api/account/delete", { method: "POST", access: first.accessToken,
      body: { ...forged, password: "wrong" } }), 401, "invalid_account_password");
  });

  await t.test("logout, device transfers, device bans, password changes and user bans revoke existing sessions", async () => {
    const endedAt = Date.now();
    const usage = await call("/api/account/report", { method: "POST", access: first.accessToken,
      body: { sessionId: "vpn-usage", startedAt: endedAt - 60_000, endedAt, uploadBytes: 64, downloadBytes: 128 } });
    assert.equal(usage.stored, true);
    assert.equal((await api.logout(first)).status, 200);
    await expectError(api.sync(first), 401, "session_revoked");
    await expectError(api.refresh(first), 401, "session_revoked");
    assert.equal((await find(first)).revoke_reason, "logout");
    assert.equal(await db.prepare("SELECT COUNT(*) AS n FROM user_devices_mb").first("n"), 3);
    assert.equal((await api.sync(other)).account.traffic.total.totalBytes, 192);

    first = (await api.login()).session;
    const transferred = (await api.login({ email: "bob@example.test", password, deviceId: deviceA })).session;
    await expectError(api.sync(first), 401, "session_revoked");
    assert.equal((await api.sync(transferred)).account.uid, bob.account.uid);
    assert.equal((await api.sync(other)).account.uid, alice.uid);
    first = (await api.login()).session;
    await expectError(api.refresh(transferred), 401, "session_revoked");

    await db.prepare(`INSERT INTO device_bans_mb (device_row_id, source_uid, reason, banned_at)
      VALUES (?, ?, 'test-ban', ?)`).bind(row.device_row_id, alice.uid, new Date().toISOString()).run();
    await expectError(api.sync(first), 403, "device_banned");
    await expectError(api.refresh(first), 403, "device_banned");
    assert.equal((await api.sync(other)).status, 200);
    await db.prepare("UPDATE device_bans_mb SET lifted_at = ? WHERE device_row_id = ?")
      .bind(new Date().toISOString(), row.device_row_id).run();
    await expectError(api.sync(first), 401, "session_revoked");

    const passwordHash = await db.prepare("SELECT password_hash FROM users_mb WHERE uid = ?").bind(alice.uid).first("password_hash");
    await db.prepare("UPDATE users_mb SET password_hash = 'changed' WHERE uid = ?").bind(alice.uid).run();
    await expectError(api.refresh(other), 401, "session_revoked");
    assert.equal((await find(other)).revoke_reason, "password_changed");
    await db.prepare("UPDATE users_mb SET password_hash = ? WHERE uid = ?").bind(passwordHash, alice.uid).run();
    first = (await api.login()).session;
    other = (await api.login({ ...credentials, deviceId: deviceB })).session;
    const ban = `/local-admin/api/users/${alice.uid}/ban`;
    assert.equal((await call(ban, { method: "POST", admin: true })).accountStatus, "banned");
    await expectError(api.sync(first), 403, "account_banned");
    await expectError(api.refresh(other), 403, "account_banned");
    await call(ban, { method: "DELETE", admin: true });
    await expectError(api.sync(first), 401, "session_revoked");
    await expectError(api.refresh(other), 401, "session_revoked");
    assert.equal((await api.sync(bob.session)).status, 200);
  });

  await t.test("absolute and refresh expiration, user and device cascade deletion", async () => {
    first = (await api.login()).session;
    await db.prepare("UPDATE user_sessions_mb SET absolute_expires_at = ? WHERE id = ?")
      .bind(Date.now() + 60_000, (await find(first)).id).run();
    const capped = (await api.refresh(first)).session;
    assert.ok(capped.expiresIn <= 60);
    assert.equal(capped.refreshExpiresAt, capped.absoluteExpiresAt);
    await db.prepare("UPDATE user_sessions_mb SET absolute_expires_at = ? WHERE id = ?")
      .bind(Date.now() - 1_000, (await find(capped)).id).run();
    await expectError(api.refresh(capped), 401, "session_expired");
    await expectError(api.sync(capped), 401, "session_expired");
    other = (await api.login({ ...credentials, deviceId: deviceB })).session;
    const otherRow = await find(other);
    await db.prepare("UPDATE user_sessions_mb SET refresh_expires_at = ? WHERE id = ?")
      .bind(Date.now() - 1_000, otherRow.id).run();
    await expectError(api.refresh(other), 401, "refresh_token_expired");
    await db.prepare("DELETE FROM user_devices_mb WHERE id = ?").bind(otherRow.device_row_id).run();
    assert.equal((await db.prepare("SELECT COUNT(*) AS total FROM user_devices_mb WHERE id = ?")
      .bind(otherRow.device_row_id).first()).total, 0);
    assert.equal(await find(other), null);
    const deleted = await call("/api/account/delete", { method: "POST", access: bob.session.accessToken,
      body: { uid: alice.uid, deviceId: deviceA, password } });
    assert.equal(deleted.status, 200);
    assert.equal(await find(bob.session), null);
    assert.equal(await db.prepare("SELECT uid FROM users_mb WHERE uid = ?").bind(alice.uid).first("uid"), alice.uid);
  });

  await t.test("activity excludes credentials in login, authorization, URL, and refresh data", async () => {
    const signedIn = (await api.login()).session;
    const rotated = (await api.refresh(signedIn)).session;
    await call("/api/account/sync?accessToken=fixture-query-secret", { method: "POST", access: rotated.accessToken,
      body: { appVersion: "4.0.0", extra: { password: "nested-fixture-secret" } } });
    await call("/api/account/sync", { method: "POST", access: rotated.accessToken,
      body: { appVersion: "4.0.0", extra: { password: "nested-fixture-secret" } } });
    let captured = "";
    for (let i = 0; i < 100; i++) {
      const parts = (await logsDb.prepare("SELECT * FROM activity_events_mb").all()).results;
      captured = JSON.stringify(parts);
      if (captured.includes("/api/account/refresh")) break;
      await setTimeout(20);
    }
    assert.ok(!captured.includes(password));
    assert.ok(captured.includes("/api/account/refresh"));
    for (const fixture of [signedIn.accessToken, signedIn.refreshToken, rotated.accessToken, rotated.refreshToken,
      "nested-fixture-secret", "fixture-query-secret"]) assert.ok(!captured.includes(fixture), fixture);
    assert.doesNotMatch(captured, /\["authorization",\s*"Bearer /i);
  });

  await t.test("password change audits only the result and revokes every session", async () => {
    const email = "password-change@example.test";
    const credentials = {email,password,deviceId:hash("password-device")};
    const current = (await api.register(credentials)).session;
    const next = password + "-next";
    const changed = await call("/api/account/password",{method:"POST",access:current.accessToken,
      body:{password,newPassword:next}});
    assert.equal(changed.status,200);
    await expectError(api.sync(current),401,"session_revoked");
    assert.equal((await api.login({...credentials,password:next})).status,200);
    assert.ok(!JSON.stringify((await logsDb.prepare("SELECT * FROM activity_events_mb").all()).results).includes(next));
  });

  await t.test("scheduled cleanup cascades expired sessions and preserves rotated hashes for live sessions", async () => {
    await db.prepare("INSERT INTO api_rate_limits_mb VALUES ('old', 1, 1, 2)").run();
    const live = await db.prepare(`SELECT COUNT(*) AS n FROM user_session_refresh_history_mb h
      JOIN user_sessions_mb s ON s.id = h.session_id WHERE s.revoked_at IS NULL`).first("n");
    assert.equal(live, 1);
    await pruneSessionData({ USERS_DB: db });
    assert.equal(await db.prepare("SELECT COUNT(*) AS n FROM user_sessions_mb WHERE absolute_expires_at <= ?")
      .bind(Date.now()).first("n"), 0);
    assert.equal(await db.prepare("SELECT COUNT(*) AS n FROM api_rate_limits_mb WHERE bucket_key = 'old'").first("n"), 0);
    assert.equal(await db.prepare(`SELECT COUNT(*) AS n FROM user_session_refresh_history_mb h
      JOIN user_sessions_mb s ON s.id = h.session_id WHERE s.revoked_at IS NULL`).first("n"), live);
  });
});

test("Linux entry on SQLite migrates v31, rotates and revokes sessions, and rate limits by ingress IP", async (t) => {
  const manual = new DatabaseSync(":memory:");
  const runtime = new DatabaseSync(":memory:");
  t.after(() => { manual.close(); runtime.close(); });
  manual.exec(readFileSync(new URL("../schema.sql", import.meta.url), "utf8"));
  for (const sql of USER_SCHEMA_STATEMENTS) runtime.exec(sql);
  const schemaObjects = (db) => db.prepare("SELECT name, sql FROM sqlite_schema WHERE sql IS NOT NULL ORDER BY name")
    .all().map(({ name, sql }) => [name, sql.replace(/\s+/g, " ").replace(/\s*([(),;])\s*/g, "$1").trim()]);
  assert.deepEqual(schemaObjects(manual), schemaObjects(runtime));

  const directory = mkdtempSync(join(tmpdir(), "lychee-session-test-"));
  const db = new DatabaseSync(join(directory, "users.sqlite"));
  let child;
  let stopped;
  t.after(async () => {
    if (child) { child.kill(); await stopped; }
    db.close();
    rmSync(directory, { recursive: true, force: true });
  });
  db.exec(readFileSync(new URL("./support/users-v45.sql", import.meta.url), "utf8"));
  for (const version of [14, 16, 20, 21, 22, 24]) {
    for (const sql of USER_SCHEMA_MIGRATIONS[version]) db.exec(sql);
  }
  db.exec(`DROP INDEX idx_client_security_reports_device_status_mb;
    DROP INDEX idx_client_security_reports_finding_device_mb;
    ALTER TABLE client_security_reports_mb DROP COLUMN user_uid;
    DROP TRIGGER trg_user_sessions_record_refresh_mb;
    DROP TRIGGER trg_user_sessions_replace_device_mb;
    DROP INDEX idx_user_sessions_mb_refresh_expiry;
    ALTER TABLE user_devices_mb ADD COLUMN created_at TEXT NOT NULL DEFAULT '';
    UPDATE user_devices_mb SET created_at = first_seen_at;
    ALTER TABLE login_device_challenges_mb DROP COLUMN session_snapshot;
    UPDATE app_schema_mb SET version = 31 WHERE component = 'users';
    INSERT INTO system_log_payload_parts_mb VALUES ('old', '2026-01-01', 0, 1, 'old raw capture');`);
  await buildLinux(directory);
  const socket = createServer().listen(0, "127.0.0.1");
  await once(socket, "listening");
  const { port } = socket.address();
  await new Promise((done) => socket.close(done));

  child = spawn(process.execPath, [join(directory, "server.mjs")], {
    env: { ...process.env, HOST: "127.0.0.1", PORT: String(port), ADMIN_PATH: "local-admin",
      ADMIN_TOKEN: "sample-admin-key", LINUX_DATA_DIR: directory, CLIENT_TRANSPORT_PRIVATE_KEY: "" },
    windowsHide: true, stdio: ["ignore", "pipe", "pipe"],
  });
  stopped = once(child, "exit");
  let diagnostics = "";
  child.stderr.on("data", (data) => { diagnostics += data; });
  const base = `http://127.0.0.1:${port}`;
  const health = () => fetch(`${base}/health`).then((response) => response.json()).catch(() => null);
  let healthy;
  for (let i = 0; i < 100 && child.exitCode == null; i++) {
    healthy = await health();
    if (healthy?.ok) break;
    await setTimeout(30);
  }
  assert.equal(healthy?.database.schemaVersion, USER_SCHEMA_VERSION, diagnostics);
  assert.equal(db.prepare("SELECT COUNT(*) AS n FROM system_log_payload_parts_mb").get().n, 1);
  const call = dispatcher(fetch, base);
  const api = accountApi(call);
  const { account, session } = await api.register();
  assert.equal((await api.sync(session)).account.uid, account.uid);
  const rotated = (await api.refresh(session)).session;
  await expectError(api.sync(session), 401, "invalid_access_token");
  assert.equal((await api.sync(rotated)).status, 200);
  assert.equal(db.prepare("SELECT token_hash FROM user_session_refresh_history_mb").get().token_hash, hash(session.refreshToken));
  await expectError(api.refresh(session), 401, "session_revoked");

  const offsetAccount = await api.register({ ...credentials, email: "offset-sqlite@example.test", deviceId: hash("offset-sqlite-1") });
  await call(`/local-admin/api/users/${offsetAccount.account.uid}/device-limit`, { method: "PATCH", admin: true,
    body: { maxDevices: 2 } });
  await api.login({ email: "offset-sqlite@example.test", password, deviceId: hash("offset-sqlite-2") }, "203.0.113.120");
  const offsetSessionId = db.prepare(`SELECT s.id FROM user_sessions_mb s
    JOIN user_devices_mb d ON d.id = s.device_row_id WHERE d.device_id = ?`).get(hash("offset-sqlite-2")).id;
  const nearExpiry = Date.parse(offsetIso(Date.now() + 7 * 60 * 60 * 1_000));
  db.prepare("UPDATE user_sessions_mb SET refresh_expires_at = ?, absolute_expires_at = ? WHERE id = ?")
    .run(nearExpiry, nearExpiry, offsetSessionId);
  const withinEightHours = await api.login({ email: "offset-sqlite@example.test", password, deviceId: hash("offset-sqlite-3") }, "203.0.113.121");
  assert.equal(withinEightHours.status, 409);
  assert.equal(withinEightHours.quota.currentDevices, 2);
  const alreadyExpired = Date.parse(offsetIso(Date.now() - 60 * 60 * 1_000));
  db.prepare("UPDATE user_sessions_mb SET refresh_expires_at = ?, absolute_expires_at = ? WHERE id = ?")
    .run(alreadyExpired, alreadyExpired, offsetSessionId);
  const afterOffsetExpiry = await api.login({ email: "offset-sqlite@example.test", password, deviceId: hash("offset-sqlite-3") }, "203.0.113.122");
  assert.equal(afterOffsetExpiry.status, 200);

  const untilNextMinute = 60_000 - (Date.now() % 60_000);
  if (untilNextMinute < 5_000) await setTimeout(untilNextMinute + 100);
  const hits = await Promise.all(Array.from({ length: 22 }, (_, i) => call("/api/account/login", { method: "POST",
    body: { ...credentials, email: `unknown-${i}@example.test`, deviceId: hash(String(i)), password: "incorrect-password" },
  }).then((reply) => reply.status)));
  assert.equal(hits.filter((status) => status === 401).length, 20);
  assert.equal(hits.filter((status) => status === 429).length, 2);
  const tooMany = await expectError(api.login(), 429, "rate_limited");
  assert.ok(Number(tooMany.headers.get("retry-after")) > 0);
  assert.equal((await call("/api/account/login", { ip: "203.0.113.50", method: "POST", body: credentials })).status, 200);

  await call("/local-admin/api/device-login-policy", { method: "PATCH", admin: true,
    body: { enabled: true, standardMaxDevices: 1, vipMaxDevices: 5 } });
  const constrainedLogin = await call("/api/account/login", { ip: "203.0.113.70", method: "POST",
    body: { ...credentials, deviceId: deviceB } });
  assert.equal(constrainedLogin.status, 409);
  assert.equal(constrainedLogin.error, "device_limit_reached");
  assert.equal(constrainedLogin.quota.requiredSignOutCount, 1);
  const existingDeviceId = db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?").get(deviceA).id;
  const selectedDevice = constrainedLogin.devices.find((entry) => entry.id === existingDeviceId);
  assert.ok(selectedDevice);
  const reloginDuringChallenge = await api.login(credentials, "203.0.113.88");
  assert.equal(reloginDuringChallenge.status, 200);
  const staleSelection = await call("/api/account/login/complete", { ip: "203.0.113.90", method: "POST",
    body: { challengeToken: constrainedLogin.challengeToken, selectedDeviceRowIds: [existingDeviceId], model: "SQLite" } });
  assert.equal(staleSelection.status, 409);
  assert.equal(staleSelection.error, "device_limit_reached");
  assert.notEqual(staleSelection.challengeToken, constrainedLogin.challengeToken);
  assert.equal((await api.sync(reloginDuringChallenge.session)).status, 200);
  const selectedLogin = await call("/api/account/login/complete", { ip: "203.0.113.71", method: "POST",
    body: { challengeToken: staleSelection.challengeToken, selectedDeviceRowIds: [existingDeviceId], model: "SQLite" } });
  assert.equal(selectedLogin.status, 200);
  await expectError(api.sync(reloginDuringChallenge.session), 401, "session_revoked");
  await expectError(api.sync(rotated), 401, "session_revoked");
  assert.equal((await api.sync(selectedLogin.session)).account.uid, account.uid);
  await call("/local-admin/api/device-login-policy", { method: "PATCH", admin: true,
    body: { enabled: true, standardMaxDevices: 2, vipMaxDevices: 5 } });
  const sqliteConcurrent = await Promise.all([deviceC, hash("sqlite-concurrent-3"), hash("sqlite-concurrent-4"), hash("sqlite-concurrent-5")]
    .map((deviceId, index) => call("/api/account/login", { ip: `203.0.113.${80 + index}`, method: "POST",
      body: { ...credentials, deviceId } })));
  assert.equal(sqliteConcurrent.filter((reply) => reply.status === 200).length, 1);
  assert.equal(sqliteConcurrent.filter((reply) => reply.status === 409).length, 3);
  const sqliteUserId = db.prepare("SELECT id FROM users_mb WHERE uid = ?").get(account.uid).id;
  const sqliteDeviceCount = db.prepare(`SELECT COUNT(DISTINCT s.device_row_id) AS n
    FROM user_sessions_mb s JOIN user_devices_mb d ON d.id = s.device_row_id
    WHERE s.user_id = ? AND s.revoked_at IS NULL
      AND s.refresh_expires_at > ? AND s.absolute_expires_at > ?`).get(
    sqliteUserId, Date.now(), Date.now(),
  ).n;
  assert.equal(sqliteDeviceCount, 2);

  await call(`/local-admin/api/users/${account.uid}/device-limit`, { method: "PATCH", admin: true,
    body: { maxDevices: 1 } });
  const sqliteChallenge = await call("/api/account/login", { ip: "203.0.113.89", method: "POST",
    body: { ...credentials, deviceId: hash("sqlite-challenge-new") } });
  assert.equal(sqliteChallenge.status, 409);
  const selectedIds = sqliteChallenge.devices.slice(0, sqliteChallenge.quota.requiredSignOutCount)
    .map((entry) => entry.id);
  const challengeReplies = await Promise.all([0, 1].map((index) => call("/api/account/login/complete", {
    ip: `203.0.113.${90 + index}`, method: "POST",
    body: { challengeToken: sqliteChallenge.challengeToken, selectedDeviceRowIds: selectedIds },
  })));
  assert.deepEqual(challengeReplies.map((reply) => reply.status).sort(), [200, 410]);
  const finalSqliteDeviceCount = db.prepare(`SELECT COUNT(DISTINCT s.device_row_id) AS n
    FROM user_sessions_mb s JOIN user_devices_mb d ON d.id = s.device_row_id
    WHERE s.user_id = ? AND s.revoked_at IS NULL
      AND s.refresh_expires_at > ? AND s.absolute_expires_at > ?`).get(
    sqliteUserId, Date.now(), Date.now(),
  ).n;
  assert.equal(finalSqliteDeviceCount, 1);
});
