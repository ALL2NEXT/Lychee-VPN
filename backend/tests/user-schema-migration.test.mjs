import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";

const schemaSql = readFileSync(new URL("./support/users-v45.sql", import.meta.url), "utf8");
const migrationSql = readFileSync(new URL("../migrations/users/0029_account_device_ip_stats_and_device_cleanup.sql", import.meta.url), "utf8");

test("users v38 to v39 migration preserves records and cascades account/device cleanup", () => {
  const db = new DatabaseSync(":memory:");
  try {
    db.exec("PRAGMA foreign_keys = ON");
    db.exec(schemaSql);
    const now = "2026-10-01T00:00:00Z";
    const userA = db.prepare("INSERT INTO users_mb (uid, nickname, email, created_at) VALUES (?, ?, ?, ?)")
      .run("migration-a", "Migration A", "migration-a@example.test", now).lastInsertRowid;
    const userB = db.prepare("INSERT INTO users_mb (uid, nickname, email, created_at) VALUES (?, ?, ?, ?)")
      .run("migration-b", "Migration B", "migration-b@example.test", now).lastInsertRowid;
    const deviceA = "a".repeat(64);
    const deviceB = "b".repeat(64);
    const addDevice = db.prepare(`INSERT INTO user_devices_mb
      (device_id, brand, model, first_seen_at, last_seen_at) VALUES (?, 'Fixture', 'Phone', ?, ?)`);
    addDevice.run(deviceA, now, now);
    addDevice.run(deviceB, now, now);

    // Recreate the v38 device ownership columns and deletion behavior before applying the checked-in migration.
    db.exec(`ALTER TABLE user_devices_mb ADD COLUMN user_id INTEGER REFERENCES users_mb(id) ON DELETE SET NULL;
      ALTER TABLE user_devices_mb ADD COLUMN created_at TEXT NOT NULL DEFAULT '';
      CREATE INDEX idx_user_devices_mb_user_seen ON user_devices_mb(user_id, last_seen_at DESC, id DESC);
      UPDATE user_devices_mb SET user_id = ${Number(userA)}, created_at = first_seen_at WHERE device_id = '${deviceA}';
      UPDATE user_devices_mb SET user_id = ${Number(userB)}, created_at = first_seen_at WHERE device_id = '${deviceB}';
      CREATE TRIGGER trg_user_sessions_revoke_device_switch_mb
      AFTER UPDATE OF user_id ON user_devices_mb WHEN NEW.user_id IS NOT OLD.user_id
      BEGIN
        UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
          revoke_reason = CASE WHEN revoked_at IS NULL THEN 'device_account_switch' ELSE revoke_reason END
        WHERE device_row_id = NEW.id AND revoked_at IS NULL;
      END;
      UPDATE app_schema_mb SET version = 38 WHERE component = 'users';`);

    const insertLink = db.prepare(`INSERT INTO device_account_links_mb
      (device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
      SELECT id, ?, ?, ?, ? FROM user_devices_mb WHERE device_id = ?`);
    insertLink.run(userA, "migration-a", now, now, deviceA);
    insertLink.run(userB, "migration-b", now, now, deviceB);
    const insertStats = db.prepare(`INSERT INTO account_device_ip_stats_mb
      (user_uid, device_id, ip, request_count, subscription_count, login_count, first_seen_at, last_seen_at)
      VALUES (?, ?, '192.0.2.1', 3, 2, 1, ?, ?)`);
    insertStats.run("migration-a", deviceA, now, now);
    insertStats.run("migration-b", deviceB, now, now);
    db.prepare(`INSERT INTO user_sessions_mb
      (id, user_id, device_row_id, access_token_hash, refresh_token_hash, created_at, access_expires_at,
       refresh_expires_at, absolute_expires_at, last_used_at)
      SELECT 'migration-session', ?, id, 'access-hash', 'refresh-hash', ?, ?, ?, ?, ?
      FROM user_devices_mb WHERE device_id = ?`)
      .run(userA, now, now, now, now, now, deviceA);
    db.prepare("INSERT INTO user_session_refresh_history_mb VALUES ('migration-session', 'old-refresh-hash', ?)").run(now);
    db.prepare(`INSERT INTO device_bans_mb (device_row_id, source_uid, reason, banned_at)
      SELECT id, 'migration-a', 'fixture-ban', ? FROM user_devices_mb WHERE device_id = ?`).run(now, deviceA);

    db.exec("BEGIN IMMEDIATE");
    try {
      db.exec(migrationSql);
      db.exec("COMMIT");
    } catch (error) {
      db.exec("ROLLBACK");
      throw error;
    }

    assert.equal(db.prepare("SELECT version FROM app_schema_mb WHERE component = 'users'").get().version, 39);
    const columns = db.prepare("PRAGMA table_info(user_devices_mb)").all().map(row => row.name);
    assert.deepEqual(columns, ["id", "device_id", "brand", "model", "android_version", "android_sdk", "app_version", "first_seen_at", "last_seen_at"]);
    assert.equal(db.prepare("SELECT first_seen_at FROM user_devices_mb WHERE device_id = ?").get(deviceA).first_seen_at, now);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM device_account_links_mb").get().count, 2);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM device_bans_mb WHERE reason = 'fixture-ban'").get().count, 1);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM account_device_ip_stats_mb").get().count, 2);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM user_sessions_mb WHERE id = 'migration-session'").get().count, 1);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM user_session_refresh_history_mb WHERE token_hash = 'old-refresh-hash'").get().count, 1);
    assert.ok(db.prepare("PRAGMA index_list(device_account_links_mb)").all().some(row => row.name === "idx_device_account_links_last_bound"));
    assert.ok(db.prepare("PRAGMA foreign_key_list(device_account_links_mb)").all()
      .some(row => row.from === "user_id" && row.on_delete === "CASCADE"));
    assert.ok(db.prepare("PRAGMA foreign_key_list(account_device_ip_stats_mb)").all()
      .some(row => row.from === "user_uid" && row.on_delete === "CASCADE"));
    assert.ok(db.prepare("PRAGMA foreign_key_list(account_device_ip_stats_mb)").all()
      .some(row => row.from === "device_id" && row.on_delete === "CASCADE"));

    db.prepare("DELETE FROM users_mb WHERE uid = 'migration-a'").run();
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM device_account_links_mb WHERE user_uid = 'migration-a'").get().count, 0);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM account_device_ip_stats_mb WHERE user_uid = 'migration-a'").get().count, 0);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM user_devices_mb WHERE device_id = ?").get(deviceA).count, 1);
    db.prepare("DELETE FROM user_devices_mb WHERE device_id = ?").run(deviceB);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM account_device_ip_stats_mb WHERE device_id = ?").get(deviceB).count, 0);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM device_account_links_mb WHERE user_uid = 'migration-b'").get().count, 0);
  } finally {
    db.close();
  }
});
