import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { USER_SCHEMA_MIGRATIONS, USER_SCHEMA_VERSION } from "../server/infrastructure/storage/user-schema.ts";
import { pruneAuthData } from "../server/modules/auth/index.ts";
import { businessData, seedVersion31 } from "./helpers/auth-migration.mjs";
import { client, enroll, refresh, setupWorker, testKey, testPassword } from "./helpers/auth.mjs";

test("D1 从会话表预建版本无损升级并清理认证历史", async (t) => {
  const { mf, fetcher } = setupWorker(t, { mail: false });
  const call = client(fetcher);
  const db = await mf.getD1Database("USERS_DB");
  const identity = await seedVersion31(db);
  const snapshot = await businessData(db);
  const { data } = await call("/health", { status: 200 });
  assert.equal(data.database.schemaVersion, USER_SCHEMA_VERSION);
  assert.deepEqual(await businessData(db), snapshot);
  assert.equal((await db.prepare("SELECT revoke_reason FROM user_sessions_mb WHERE id = 'session-before-proof'").first()).revoke_reason, "unbound_session");
  const enrolled = await enroll(call, "login", { ...identity, password: testPassword }, await testKey());
  assert.equal(enrolled.data.account.uid, identity.uid);
  assert.equal(enrolled.data.account.vipActive, true);
  assert.equal(enrolled.data.account.traffic.total.totalBytes, 1040);
  await call("/api/client", { session: enrolled.session, status: 200 });
  await enroll(call, "login", { ...identity, deviceId: identity.bannedDeviceId, password: testPassword }, await testKey(), 403);
  await db.batch([
    db.prepare("UPDATE auth_challenges_mb SET expires_at = 1"),
    db.prepare("UPDATE auth_request_proofs_mb SET expires_at = 1"),
    db.prepare("UPDATE api_rate_limits_mb SET expires_at = 1"),
    db.prepare("UPDATE auth_events_mb SET occurred_at = '2000-01-01T00:00:00.000Z'"),
    db.prepare("UPDATE user_sessions_mb SET revoked_at = '2000-01-01T00:00:00.000Z' WHERE id = 'session-before-proof'"),
  ]);
  await pruneAuthData({ USERS_DB: db });
  for (const table of ["auth_challenges_mb", "auth_request_proofs_mb", "api_rate_limits_mb", "auth_events_mb"]) {
    assert.equal(await db.prepare(`SELECT count(*) AS n FROM ${table}`).first("n"), 0);
  }
  assert.equal(await db.prepare("SELECT count(*) AS n FROM user_sessions_mb").first("n"), 1);
  await call("/api/client", { session: enrolled.session, status: 200 });
  await db.prepare("UPDATE user_sessions_mb SET absolute_expires_at = '2000-01-01T00:00:00.000Z' WHERE id = ?")
    .bind(enrolled.session.sessionId).run();
  await call("/api/client", { session: enrolled.session, status: 401 });
  await refresh(call, enrolled.session, 401);
});

test("SQL 迁移与运行时语句一致且可在 SQLite 执行", () => {
  const sql = readFileSync(new URL("../migrations/users/0032_account_authentication.sql", import.meta.url), "utf8");
  for (const statement of USER_SCHEMA_MIGRATIONS[32]) assert.ok(sql.includes(statement.trim() + ";"));
  const db = new DatabaseSync(":memory:");
  try {
    db.exec("CREATE TABLE app_schema_mb (component TEXT PRIMARY KEY, version INTEGER, applied_at TEXT)");
    db.exec("INSERT INTO app_schema_mb VALUES ('users', 31, '')");
    db.exec("CREATE TABLE users_mb (id INTEGER PRIMARY KEY, email TEXT, password_hash TEXT)");
    db.exec("CREATE TABLE user_devices_mb (id INTEGER PRIMARY KEY, device_id TEXT, user_id INTEGER)");
    db.exec("CREATE TABLE user_sessions_mb (id TEXT PRIMARY KEY, user_id INTEGER, device_row_id INTEGER, revoked_at TEXT, revoke_reason TEXT)");
    db.exec(sql);
    assert.equal(db.prepare("SELECT version FROM app_schema_mb WHERE component = 'users'").get().version, USER_SCHEMA_VERSION);
  } finally {
    db.close();
  }
});
