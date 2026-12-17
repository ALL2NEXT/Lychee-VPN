import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase, USER_SCHEMA_MIGRATIONS } from "../server/infrastructure/storage/user-schema.ts";
import { applyD1Migration, initializeWorkerDatabases, workerDatabases } from "./support/storage.mjs";

const password = "sample-password-123";
const device = (value) => createHash("sha256").update(value).digest("hex");

function dispatcher(fetch, base = "https://test.invalid") {
  let ipNumber = 1;
  return async (path, options = {}) => {
    const { method = "GET", body, access, admin } = options;
    const headers = { "cf-connecting-ip": `203.0.113.${ipNumber++}` };
    if (access) headers.authorization = `Bearer ${access}`;
    if (admin) headers.authorization = "Bearer sample-admin-key";
    if (body) headers["content-type"] = "application/json";
    const response = await fetch(base + path, { method, headers, body: body && JSON.stringify(body) });
    const value = await response.json();
    return { ...value, status: response.status, headers: response.headers };
  };
}

function accountApi(call) {
  const post = (name, body, access) => call(`/api/account/${name}`, { method: "POST", body, access });
  return {
    register: (email, deviceId) => post("register", { email, password, deviceId }),
    login: (email, deviceId) => post("login", { email, password, deviceId }),
    devices: (session) => post("devices", undefined, session.accessToken),
    refresh: (session) => post("refresh", { refreshToken: session.refreshToken }),
    sync: (session) => post("sync", {}, session.accessToken),
  };
}

test("single session survives stale requests, failed issuance and concurrent logins", async (t) => {
  const root = fileURLToPath(new URL("../.wrangler/build/", import.meta.url));
  const worker = new Miniflare(convertV4MiniflareOptions({
    cf: false,
    modulesRoot: root,
    modules: [
      { type: "ESModule", path: join(root, "serverless.js") },
      ...readdirSync(root).filter((name) => /\.(html|css|client\.js)$/.test(name))
        .map((name) => ({ type: "Text", path: join(root, name) })),
    ],
    compatibilityDate: "2026-08-14",
    compatibilityFlags: ["nodejs_compat"],
    d1Databases: [...workerDatabases, "UPGRADE_DB"],
    bindings: { ADMIN_PATH: "local-admin", ADMIN_TOKEN: "sample-admin-key" },
  }));
  t.after(() => worker.dispose());
  await initializeWorkerDatabases(worker);
  const db = await worker.getD1Database("USERS_DB");
  const call = dispatcher((...args) => worker.dispatchFetch(...args));
  const api = accountApi(call);
  const admin = (path, options = {}) => call("/local-admin/api" + path, { ...options, admin: true });

  for (const role of ["standard", "vip"]) {
    const email = role + "@example.test";
    const a = device(role + "-a");
    const b = device(role + "-b");
    const {account, session: first} = await api.register(email, a);
    const uid = account.uid;
    assert.equal((await api.sync(first)).status, 200);
    assert.equal((await admin("/device-login-policy")).status, 404);
    assert.equal((await admin("/users/" + uid + "/device-limit", {method:"PATCH", body:{}})).status, 404);
    for (const path of ["device-quota", "login/complete", "devices/revoke", "devices/revoke-others"]) {
      assert.equal((await call("/api/account/" + path, {method:"POST", access:first.accessToken, body:{}})).status, 404);
    }
    if (role === "vip") {
      await db.prepare("UPDATE users_mb SET vip_expires_at = ? WHERE uid = ?").bind(Date.now()+86400000, uid).run();
    }
    const count = () => db.prepare("SELECT count(*) n FROM user_sessions_mb s JOIN users_mb u ON u.id=s.user_id WHERE u.uid=? AND revoked_at IS NULL").bind(uid).first("n");
    const login = await api.login(email, b);
    assert.equal(login.status, 200);
    assert.equal(login.account.vipActive, role === "vip");
    assert.equal((await api.sync(first)).error, "session_revoked");
    assert.equal((await api.refresh(first)).error, "session_revoked");
    assert.equal((await call("/api/account/logout", {method:"POST", access:first.accessToken})).status, 401);
    assert.equal((await api.sync(login.session)).status, 200);
    const again = await api.login(email, b);
    assert.equal((await api.sync(login.session)).error, "session_revoked");
    assert.equal((await call("/api/account/login", {method:"POST", body:{email, password:"bad-password", deviceId:a}})).status, 401);
    assert.equal((await api.sync(again.session)).status, 200);
    assert.equal((await api.devices(again.session)).devices.length, 1);
    assert.equal(await count(), 1);

    // A late constraint error must undo the BEFORE INSERT revocation too.
    await assert.rejects(db.prepare("INSERT INTO user_sessions_mb SELECT * FROM user_sessions_mb WHERE access_token_hash=?")
      .bind(device(again.session.accessToken)).run(), /UNIQUE/);
    assert.equal((await api.sync(again.session)).status, 200);
    const [rotated, ...logins] = await Promise.all([api.refresh(again.session),
      ...[1,2,3,4].map(i => api.login(email, device(role + i)))]);
    assert.ok(logins.every(r => r.status === 200));
    assert.equal(await count(), 1);
    if (rotated.status === 200) assert.equal((await api.sync(rotated.session)).error, "session_revoked");
    else assert.equal(rotated.error, "session_revoked");
    assert.equal((await api.refresh(again.session)).error, "session_revoked");
    const results = await Promise.all(logins.map(r => api.sync(r.session)));
    assert.equal(results.filter(r => r.status === 200).length, 1);
    assert.equal(results.filter(r => r.error === "session_revoked").length, 3);
    const route = "/users/" + uid + "/device-sessions";
    const list = await admin(route);
    assert.equal(list.devices.length, 1);
    assert.equal(Object.hasOwn(list, "quota"), false);
    const status = async () => (await admin("/users?q=" + uid)).users[0].hasActiveSession;
    assert.equal(await status(), true);
    assert.equal((await admin(route + "/" + list.devices[0].id, {method:"DELETE"})).status, 200);
    assert.equal(await count(), 0);
    assert.equal(await status(), false);
    assert.equal((await admin(route)).devices.length, 0);
  }

  await t.test("D1 applies the published SQL and SQLite runs the startup migration", async () => {
    const sqlite = openSqliteDatabase(":memory:");
    t.after(() => sqlite.close());
    const d1 = await worker.getD1Database("UPGRADE_DB");
    const old = readFileSync(new URL("./support/users-v45.sql", import.meta.url), "utf8");
    sqlite.database.exec(old);
    await d1.batch(old.trim().split(/;\r?\n\r?\n/).map(sql => d1.prepare(sql)));
    for (const db of [sqlite, d1]) {
      const upgrade = [...USER_SCHEMA_MIGRATIONS[46], ...USER_SCHEMA_MIGRATIONS[47],
        "UPDATE app_schema_mb SET version=47 WHERE component='users'",
        "INSERT INTO users_mb(uid,nickname,email) VALUES ('legacy','Legacy','legacy@example.test')"];
      await db.batch(upgrade.map(sql => db.prepare(sql)));
      const future = Date.now() + 86400000;
      for (const [id, created, refresh, absolute] of [
        ["old", 1, future, future], ["keep", 2, future, future],
        ["expired", 3, 1, future], ["absolute", 4, future, 1]
      ]) {
        await db.prepare("INSERT INTO user_devices_mb(device_id,first_seen_at,last_seen_at) VALUES (?,1,2)").bind(id).run();
        await db.prepare("INSERT INTO user_sessions_mb (id,user_id,device_row_id,access_token_hash,refresh_token_hash,created_at,access_expires_at,refresh_expires_at,absolute_expires_at,last_used_at) VALUES (?,1,?,?,?,?,1,?,?,1)")
          .bind(id, created, id+"-a", id+"-r", created, refresh, absolute).run();
      }
      if (db === sqlite) await initializeUserSchemaDatabase(db);
      else await applyD1Migration(db, new URL("../migrations/users/0038_single_session.sql", import.meta.url));
      assert.equal(await db.prepare("SELECT version FROM app_schema_mb WHERE component='users'").first("version"), 48);
      const results = await db.prepare("SELECT id FROM user_sessions_mb WHERE revoked_at IS NULL").all();
      assert.deepEqual(results.results.map(row => row.id), ["keep"]);
      assert.equal(await db.prepare("SELECT count(*) n FROM user_devices_mb").first("n"), 4);
      assert.equal(await db.prepare("SELECT count(*) n FROM user_sessions_mb WHERE revoked_at IS NOT NULL").first("n"), 3);
      assert.equal(await db.prepare("SELECT count(*) n FROM sqlite_schema WHERE name IN ('login_device_challenges_mb','user_device_login_limits_mb')").first("n"), 0);
      await assert.rejects(async () => db.prepare("UPDATE user_sessions_mb SET revoked_at=NULL WHERE id='old'").run(), /UNIQUE/);
      assert.equal((await db.prepare("PRAGMA foreign_key_check").all()).results.length, 0);
    }
  });
});
