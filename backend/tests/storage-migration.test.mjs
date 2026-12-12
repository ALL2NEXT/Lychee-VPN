import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { applySqliteMigrations, openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { USER_SCHEMA_MIGRATIONS, USER_SCHEMA_STATEMENTS } from "../server/infrastructure/storage/user-schema.ts";
import { readAdminAppSettingsRecord, readAppSettingsRecord } from "../server/modules/configuration/index.ts";
import { readLegacyLogSettings, buildLegacyPlan } from "../scripts/storage/legacy-data.mjs";
import { readSubscriptionContent } from "../server/modules/subscription/repository/subscription-body.repository.ts";
import { readSubscriptionCatalog } from "../server/modules/subscription/repository/subscription.repository.ts";
import { readSystemLogRecordingSettings } from "../server/modules/system-log/system-log-settings.repository.ts";
import { readSystemLogPayload } from "../server/modules/system-log/system-log.repository.ts";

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
  for (const sql of USER_SCHEMA_STATEMENTS) legacyUsers.database.exec(sql);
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

  const logs = openSqliteDatabase(join(data, "logs.sqlite"));
  applySqliteMigrations(logs.database, join(migrationDir, "logs"));
  logs.database.exec(`CREATE TRIGGER test_import_abort BEFORE INSERT ON system_logs_mb
    BEGIN SELECT RAISE(ABORT, 'injected_log_import_failure'); END;`);
  const interrupted = run("--apply");
  assert.equal(interrupted.status, 1);
  assert.match(interrupted.stderr, /injected_log_import_failure/);
  assert.equal(logs.database.prepare("SELECT COUNT(*) AS count FROM system_logs_mb").get().count, 0);
  logs.database.exec("DROP TRIGGER test_import_abort");
  logs.close();

  for (const mode of ["--apply", "--apply", "--verify"]) {
    const result = run(mode);
    assert.equal(result.status, 0, result.stderr);
    const report = JSON.parse(result.stdout);
    assert.equal(report.logs, 2);
    assert.equal(report.logPayloadParts, 1);
    assert.equal(report.cachedBodies, 1);
    assert.equal(report.managedBodies, 1);
    assert.equal(report.trafficMetadataOnly, 1);
  }
  const USERS_DB = openSqliteDatabase(join(data, "users.sqlite"));
  const SUBSCRIPTIONS_DB = openSqliteDatabase(join(data, "subscriptions.sqlite"));
  const LOGS_DB = openSqliteDatabase(join(data, "logs.sqlite"));
  opened.push(USERS_DB, SUBSCRIPTIONS_DB, LOGS_DB);
  const env = { USERS_DB, SUBSCRIPTIONS_DB, LOGS_DB };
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
  const logSettings = await readSystemLogRecordingSettings(env);
  assert.equal(logSettings.categories.outbound, false);
  assert.equal(logSettings.details.outbound.responseBody, true);
  assert.equal(logSettings.endpointRecording["request:/old"], false);
  assert.deepEqual((await readSystemLogPayload(env, "legacy-282")).payload, JSON.parse(payload));
  assert.equal((await readSystemLogPayload(env, "legacy-281")).payload, null);
  assert.equal(USERS_DB.database.prepare("SELECT COUNT(*) AS count FROM users_mb").get().count, 1);
  assert.equal(USERS_DB.database.prepare("SELECT COUNT(*) AS count FROM system_log_payload_parts_mb").get().count, 1);
  USERS_DB.database.exec("UPDATE app_display_settings SET website_url = 'https://after-cutover.example/'");
  assert.equal(run("--apply").status, 1);
  assert.equal((await readAppSettingsRecord(env)).settings.websiteUrl, "https://after-cutover.example/");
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
  assert.equal(readLegacyLogSettings(entries).categories.request, true);
});
