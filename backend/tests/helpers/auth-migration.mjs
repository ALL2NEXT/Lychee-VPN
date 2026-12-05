import { USER_SCHEMA_STATEMENTS } from "../../server/infrastructure/storage/user-schema.ts";
import { AUTH_SCHEMA_STATEMENTS } from "../../server/infrastructure/storage/auth-schema.ts";
import { deviceIdFor, seedLegacy, sha256 } from "./auth.mjs";

const snapshotTables = [
  "users_mb", "user_devices_mb", "device_account_links_mb", "device_bans_mb", "user_usage_mb",
  "registration_codes_mb", "vip_activation_codes_mb", "notifications_mb", "notification_reads_mb",
];

export async function businessData(db) {
  const results = await db.batch(snapshotTables.map((table) => db.prepare(`SELECT * FROM ${table} ORDER BY rowid`)));
  return Object.fromEntries(snapshotTables.map((table, index) => [table, results[index].results]));
}

export async function seedVersion31(db) {
  const previous = USER_SCHEMA_STATEMENTS.filter((sql) => !AUTH_SCHEMA_STATEMENTS.includes(sql))
    .map((sql) => sql.replace(/VALUES \('users', \d+,/, "VALUES ('users', 31,"));
  await db.batch(previous.map((sql) => db.prepare(sql)));
  const email = "migration@example.test";
  const deviceId = deviceIdFor("migration-device");
  const bannedDeviceId = deviceIdFor("previously-banned-device");
  const uid = await seedLegacy(db, email, { deviceId });
  const date = new Date().toISOString();
  const future = new Date(Date.now() + 86400000).toISOString();
  const id = (await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(uid).first()).id;
  await db.batch([
    db.prepare("UPDATE users_mb SET vip_expires_at = ?, identity_type = 'bot' WHERE id = ?").bind(future, id),
    db.prepare(`INSERT INTO user_devices_mb (user_id, device_id, created_at, last_seen_at) VALUES (?, ?, ?, ?)`)
      .bind(id, bannedDeviceId, date, date),
    db.prepare(`INSERT INTO device_account_links_mb (device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
      SELECT id, user_id, ?, ?, ? FROM user_devices_mb WHERE user_id = ?`).bind(uid, date, date, id),
    db.prepare(`INSERT INTO device_bans_mb (device_row_id, source_uid, reason, banned_at)
      SELECT id, ?, 'admin_device_ban', ? FROM user_devices_mb WHERE device_id = ?`).bind(uid, date, bannedDeviceId),
    db.prepare(`INSERT INTO user_usage_mb (user_id, session_id, started_at, ended_at, reported_at, upload_bytes, download_bytes)
      VALUES (?, 'before-migration', ?, ?, ?, 410, 630)`).bind(id, date, date, date),
    db.prepare("INSERT INTO registration_codes_mb(code, created_at) VALUES ('REGABCDEFGHJKMN', ?)").bind(date),
    db.prepare("INSERT INTO vip_activation_codes_mb(code, created_at, duration_days) VALUES ('VIPABCDEFGHJKMN', ?, 10)").bind(date),
    db.prepare(`INSERT INTO notifications_mb(title, body, status, created_at, updated_at)
      VALUES ('notice', 'prior notice', 'published', ?, ?)`).bind(date, date),
    db.prepare(`INSERT INTO notification_reads_mb(notification_id, user_id, read_at)
      SELECT id, ?, ? FROM notifications_mb WHERE title = 'notice'`).bind(id, date),
    db.prepare(`INSERT INTO user_sessions_mb (id, user_id, device_row_id, access_token_hash, refresh_token_hash,
        created_at, access_expires_at, refresh_expires_at, absolute_expires_at, last_used_at)
      SELECT 'session-before-proof', user_id, id, ?, ?, ?, ?, ?, ?, ? FROM user_devices_mb WHERE device_id = ?`)
      .bind(sha256("fixture-access"), sha256("fixture-refresh"), date, future, future, future, date, deviceId),
  ]);
  return { uid, deviceId, bannedDeviceId, email };
}
