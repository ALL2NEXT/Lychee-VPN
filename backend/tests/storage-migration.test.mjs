import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { readFileSync, copyFileSync, existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { DatabaseSync } from "node:sqlite";
import { applySqliteMigrations, openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { USER_SCHEMA_MIGRATIONS, USER_SCHEMA_STATEMENTS } from "../server/infrastructure/storage/user-schema.ts";
import { readAdminAppSettingsRecord, readAppSettingsRecord } from "../server/modules/configuration/index.ts";
import { buildLegacyPlan } from "../scripts/storage/legacy-data.mjs";
import { readSubscriptionContent } from "../server/modules/subscription/repository/subscription-body.repository.ts";
import { readSubscriptionCatalog } from "../server/modules/subscription/repository/subscription.repository.ts";

const backend = fileURLToPath(new URL("../", import.meta.url));
const migrationDir = join(backend, "migrations");

test("Legacy migration verifies a frozen backup, resumes after failure and preserves source records", async (t) => {
  const root = mkdtempSync(join(tmpdir(), "lychee-migration-test-"));
  const opened = [];
  t.after(() => {
    for (const db of opened.reverse()) db.close();
    rmSync(root, { recursive: true, force: true });
  });
  const data = join(root, "data");
  const backup = join(root, "backup");
  const oldMigrations = join(root, "legacy-migrations");
  mkdirSync(data);
  mkdirSync(oldMigrations);
  for (const file of readdirSync(join(migrationDir, "subscriptions")).filter((name) => name < "0012")) {
    copyFileSync(join(migrationDir, "subscriptions", file), join(oldMigrations, file));
  }

  const time = "2026-10-01T10:00:00+08:00";
  const payload = JSON.stringify({ request: { method: "POST", body: { data: "fixture body \u{1F642}" } } });
  const legacyUsers = openSqliteDatabase(join(data, "users.sqlite"));
  legacyUsers.database.exec(readFileSync(new URL("./support/users-v45.sql", import.meta.url),"utf8"));
  for (const version of [14, 16, 20, 21, 22, 24]) {
    for (const sql of USER_SCHEMA_MIGRATIONS[version]) legacyUsers.database.exec(sql);
  }
  legacyUsers.database.exec(`DROP INDEX idx_client_security_reports_device_status_mb;
    DROP INDEX idx_client_security_reports_finding_device_mb;
    ALTER TABLE client_security_reports_mb DROP COLUMN user_uid`);
  legacyUsers.database.exec("ALTER TABLE user_devices_mb ADD COLUMN created_at TEXT NOT NULL DEFAULT ''; UPDATE user_devices_mb SET created_at = first_seen_at");
  legacyUsers.database.exec(`DROP TABLE app_update_settings;
    CREATE TABLE app_update_settings (
      id INTEGER PRIMARY KEY CHECK (id = 1), latest_app_version TEXT NOT NULL DEFAULT '',
      app_download_url TEXT NOT NULL DEFAULT '', updated_at TEXT NOT NULL DEFAULT '',
      CHECK ((latest_app_version = '') = (app_download_url = ''))
    );
    INSERT INTO app_update_settings VALUES (1, '1.9.0', 'https://old.example/app.apk', '2026-09-01T00:00:00Z');`);
  legacyUsers.database.exec("UPDATE app_schema_mb SET version = 34 WHERE component = 'users'");
  legacyUsers.database.prepare(`INSERT INTO users_mb (uid, nickname, email, created_at)
    VALUES ('historical-user', 'History', 'migration@example.test', ?)`).run(time);
  const insertLog = legacyUsers.database.prepare(`INSERT INTO system_logs_mb
     (id, occurred_at, category, request_id, user_uid, path, message) VALUES (?, ?, ?, 'shared', 'historical-user', '/old', ?)`);
  insertLog.run(281, time, "outbound", "outbound metadata");
  insertLog.run(282, time, "request", "inbound metadata");
  legacyUsers.database.prepare("INSERT INTO system_log_payload_parts_mb VALUES ('shared', ?, 0, 1, ?)").run(time, payload);
  legacyUsers.close();

  const localText = "vless://fixture@local.example:443#\u{1F642}";
  const remoteText = "vless://fixture@remote.example:443#snapshot";
  const key = "subscription-content:v1:1:" + createHash("sha256").update(localText).digest("hex");
  const legacySubscriptions = openSqliteDatabase(join(data, "subscriptions.sqlite"));
  applySqliteMigrations(legacySubscriptions.database, oldMigrations);
  legacySubscriptions.database.exec(`INSERT INTO subscription_store_meta VALUES ('legacy_kv_imported', '1');
    INSERT INTO subscription_groups (id, group_order, name, enabled, allowed_statuses_json,
      min_app_version, max_app_version) VALUES ('independent', 0, 'Existing data', 1, '["normal"]', '', '');`);
  const insertSource = legacySubscriptions.database.prepare(`INSERT INTO subscription_sources
    (id, group_id, source_order, name, source_type, url, content_key, enabled, auto_rename, update_enabled)
    VALUES (?, 'independent', ?, ?, ?, ?, ?, 1, 0, ?)`);
  insertSource.run("1", 0, "Managed", "content", "", key, 0);
  insertSource.run("2", 1, "Frozen upstream", "url", "https://remote.example/old", "", 0);
  insertSource.run("3", 2, "Traffic only", "url", "https://traffic.example/", "", 1);
  insertSource.run("4", 3, "Changed URL", "url", "https://different.example/", "", 0);
  const insertCache = legacySubscriptions.database.prepare("INSERT INTO subscription_runtime_cache VALUES (?, ?, ?, ?, ?)");
  insertCache.run("2", "https://remote.example/old", 1000, '{"uploadBytes":100}', 2000);
  insertCache.run("3", "https://traffic.example/", 500, '{"downloadBytes":300}', 1000);
  insertCache.run("4", "https://stale.example/", 1000, null, 1000);
  legacySubscriptions.close();

  const config = openSqliteDatabase(join(data, "config.sqlite"));
  config.database.exec("CREATE TABLE linux_config_kv (key TEXT PRIMARY KEY, value TEXT NOT NULL, expires_at INTEGER)");
  const put = config.database.prepare("INSERT INTO linux_config_kv VALUES (?, ?, NULL)");
  put.run("state:v1", JSON.stringify({
    updatedAt: time,
    settings: { websiteUrl: "https://migrate.example/", registrationEnabled: false,
      latestAppVersion: "2.0.0", appDownloadUrl: "https://migrate.example/app.apk" },
    subscriptionVersions: { 1: 9, 2: 17, gone: 6 },
    subscriptionGroups: [{ id: "old-ignored", subscriptions: [] }],
  }));
  put.run(key, localText);
  put.run("subscription-cache:v1:2", remoteText);
  put.run("subscription-cache:v1:4", "vless://fixture@stale.example:443");
  put.run("system-log-settings:v1", JSON.stringify({ mode: "full", categories: { outbound: false } }));
  put.run("system-log-settings:v2:detail:outbound:responseBody", "true");
  put.run("system-log-settings:v2:endpoints", JSON.stringify({ "request:/old": true }));
  put.run("system-log-settings:v2:endpoint:" + Buffer.from("request:/old").toString("base64url"), "false");
  config.close();

  function run(mode) {
    const result = spawnSync(process.execPath, ["scripts/storage/migrate.mjs", "--linux-data", data,
      "--backup-dir", backup, mode], { cwd: backend, encoding: "utf8", windowsHide: true });
    return result;
  }
  const dryRun = run("--dry-run");
  assert.equal(dryRun.status, 0, dryRun.stderr);
  const dryReport = JSON.parse(dryRun.stdout);
  assert.equal(dryReport.existingSubscriptionCatalog, true);
  assert.deepEqual(dryReport.unmatchedCacheIds, ["4"]);
  assert.deepEqual(dryReport.missingDisabledSnapshotIds, ["4"]);
  assert.equal(existsSync(join(data, "logs.sqlite")), false);
  assert.equal(existsSync(join(backup, "config.sqlite")), true);

  for (const mode of ["--apply", "--apply", "--verify"]) {
    const result = run(mode);
    assert.equal(result.status, 0, result.stderr);
    const report = JSON.parse(result.stdout);
    assert.equal(report.cachedBodies, 1);
    assert.equal(report.managedBodies, 1);
    assert.equal(report.trafficMetadataOnly, 1);
  }
  const USERS_DB = openSqliteDatabase(join(data, "users.sqlite"));
  const SUBSCRIPTIONS_DB = openSqliteDatabase(join(data, "subscriptions.sqlite"));
  opened.push(USERS_DB, SUBSCRIPTIONS_DB);
  const env = { USERS_DB, SUBSCRIPTIONS_DB };
  const { groups, versions } = await readSubscriptionCatalog(env, { includeContent: true });
  const [managed, remote] = groups[0].subscriptions;
  assert.equal(managed.content, localText);
  assert.equal(await readSubscriptionContent(env, remote), remoteText);
  assert.deepEqual(Object.fromEntries(versions), { 1: 9, 2: 17, 3: 0, 4: 0, gone: 6 });
  const { settings } = await readAppSettingsRecord(env);
  assert.equal(settings.registrationEnabled, false);
  assert.equal(settings.latestAppVersion, "2.0.0");
  const adminSettings = (await readAdminAppSettingsRecord(env)).settings;
  assert.equal(adminSettings.resourceSource, "remote_url");
  assert.equal(adminSettings.distributionStrategy, "direct");
  assert.equal(adminSettings.remoteSourceUrl, "https://migrate.example/app.apk");
  assert.equal(USERS_DB.database.prepare("SELECT COUNT(*) AS count FROM users_mb").get().count, 1);
  assert.equal(USERS_DB.database.prepare("SELECT COUNT(*) AS count FROM system_log_payload_parts_mb").get().count, 1);
  USERS_DB.database.exec("UPDATE app_settings_mb SET website_url = 'https://after-cutover.example/'");
  assert.equal(run("--apply").status, 1);
  assert.equal((await readAppSettingsRecord(env)).settings.websiteUrl, "https://after-cutover.example/");
});

test("v45 data cutover preserves account-device-IP totals, backs up the legacy log file and leaves it untouched", async (t) => {
  const root = mkdtempSync(join(tmpdir(), "lychee-relations-cutover-"));
  const opened = [];
  t.after(() => {
    for (const db of opened.reverse()) db.close();
    rmSync(root, { recursive: true, force: true });
  });
  const data = join(root, "data");
  const backup = join(root, "backup");
  mkdirSync(data);
  const users = openSqliteDatabase(join(data, "users.sqlite"));
  users.database.exec(readFileSync(new URL("./support/users-v45.sql", import.meta.url), "utf8"));
  users.database.exec(`INSERT INTO users_mb(uid,nickname,email,created_at) VALUES('alice','Alice','a@example.test','2026-01-01');
    INSERT INTO user_devices_mb(device_id,first_seen_at,last_seen_at) VALUES('dev','2026-01-01','2026-02-01'),('offline','2026-01-01','2026-02-01');
    INSERT INTO device_account_links_mb VALUES(1,1,1,'alice','2026-01-01','2026-02-01'),(2,2,1,'alice','2026-01-01','2026-02-01');
    INSERT INTO account_device_ip_stats_mb VALUES('alice','dev','::ffff:192.0.2.1',3,2,1,'2026-01-01','2026-01-02'),
      ('alice','dev','192.0.2.1',5,1,2,'2026-01-03','2026-02-01');
    UPDATE registration_settings SET registration_enabled=0;
    UPDATE device_login_policy_mb SET vip_max_devices=8;
    INSERT INTO api_rate_limits_mb VALUES ('activity:frequency:60000:/api/client:old', 1, 1, 2);
    INSERT INTO api_rate_limits_mb VALUES ('signal:login_failure:60000:old', 1, 1, 2);
    INSERT INTO api_rate_limits_mb VALUES ('login:base-limit', 1, 1, 2);`);
  users.close();
  const subscriptions = openSqliteDatabase(join(data, "subscriptions.sqlite"));
  applySqliteMigrations(subscriptions.database, "migrations/subscriptions");
  subscriptions.close();
  const logs = new DatabaseSync(join(data, "logs.sqlite"));
  logs.exec("CREATE TABLE system_logs_mb(id INTEGER PRIMARY KEY,message TEXT); INSERT INTO system_logs_mb VALUES(1,'legacy')");
  logs.close();

  function run(mode) {
    return spawnSync(process.execPath, ["scripts/storage/migrate.mjs", "--linux-data", data,
      "--backup-dir", backup, mode], { cwd: backend, encoding: "utf8", windowsHide: true });
  }
  const rehearsal = run("--dry-run");
  assert.equal(rehearsal.status, 0, rehearsal.stderr);
  for (const mode of ["--apply", "--apply", "--verify"]) {
    const result = run(mode);
    assert.equal(result.status, 0, result.stderr);
    assert.equal(JSON.parse(result.stdout).unlocated, 1);
  }

  const after = new DatabaseSync(join(data, "users.sqlite"));
  opened.push(after);
  const relation = after.prepare("SELECT * FROM account_device_ip_relations_mb").get();
  assert.deepEqual([relation.request_count, relation.login_count, relation.subscription_count], [8, 3, 3]);
  assert.deepEqual([relation.first_seen_at, relation.last_seen_at], [Date.parse("2026-01-01"), Date.parse("2026-02-01")]);
  assert.equal(after.prepare("SELECT ip FROM ip_addresses_mb").get().ip, "192.0.2.1");
  assert.equal(after.prepare("SELECT registration_enabled FROM app_settings_mb").get().registration_enabled, 0);
  assert.ok(!after.prepare("PRAGMA table_info(app_settings_mb)").all().some(c =>
    ["enabled", "standard_max_devices", "vip_max_devices", "device_updated_at"].includes(c.name)));
  assert.equal(after.prepare("SELECT COUNT(*) n FROM api_rate_limits_mb WHERE bucket_key LIKE 'activity:%' OR bucket_key LIKE 'signal:%'").get().n, 0);
  assert.equal(after.prepare("SELECT COUNT(*) n FROM api_rate_limits_mb WHERE bucket_key = 'login:base-limit'").get().n, 1);
  assert.equal(after.prepare("SELECT version FROM app_schema_mb WHERE component='users'").get().version, 48);

  const logsAfter = new DatabaseSync(join(data, "logs.sqlite"));
  opened.push(logsAfter);
  assert.equal(logsAfter.prepare("SELECT message FROM system_logs_mb").get().message, "legacy");
  const logsBackup = new DatabaseSync(join(backup, "logs.sqlite"), { readOnly: true });
  opened.push(logsBackup);
  assert.equal(logsBackup.prepare("SELECT message FROM system_logs_mb").get().message, "legacy");
});

test("Legacy KV-only installations preserve inline subscriptions and do not link unidentified cache bodies", async () => {
  const body = "vless://fixture@local.example:443";
  const entries = new Map([
    ["state:v1", JSON.stringify({ sources: [{ id: "5", nodesText: body }, { id: "6", url: "https://unverified.example" }] })],
    ["subscription-cache:v1:6", body],
  ]);
  const plan = await buildLegacyPlan(entries, null);
  assert.equal(plan.groups[0].subscriptions[0].content, body);
  assert.equal(plan.localBodies.size, 1);
  assert.equal(plan.warmed.size, 0);
  assert.deepEqual(plan.unmatchedCacheIds, ["6"]);
});
