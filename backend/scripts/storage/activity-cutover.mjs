import { deepStrictEqual } from "node:assert/strict";

const archivedTables = [
  ["system_log_payload_parts_mb","log_id,part_index"], ["system_logs_mb","id"],
  ["system_log_endpoint_rules_mb","rule_key"], ["system_log_categories_mb","category"],
  ["system_log_settings_mb","id"],
];

export function inspectCurrent(users, subscriptions) {
  if (!users?.prepare("SELECT 1 FROM sqlite_schema WHERE name='account_device_ip_stats_mb'").get()) return null;
  if (users.prepare("SELECT version FROM app_schema_mb WHERE component='users'").get()?.version < 38) return null;
  if (!subscriptions?.prepare("SELECT 1 FROM sqlite_schema WHERE name='subscription_versions'").get()) {
    throw new Error("snapshot_migration_required");
  }
  const unlocated = users.prepare(`SELECT COUNT(*) n FROM device_account_links_mb l
    WHERE NOT EXISTS (SELECT 1 FROM account_device_ip_stats_mb s JOIN user_devices_mb d ON d.device_id=s.device_id
      WHERE d.id=l.device_row_id AND s.user_uid=l.user_uid)`).get().n;
  const totals = users.prepare(`SELECT SUM(request_count) requests,SUM(login_count) logins,
    SUM(subscription_count) subscriptions FROM account_device_ip_stats_mb`).get();
  return {unlocated,totals};
}

export async function verifyCurrent(before, subscriptions, target) {
  const users = target.USERS_DB;
  const totals = await users.prepare(`SELECT SUM(request_count) requests,SUM(login_count) logins,
    SUM(subscription_count) subscriptions FROM account_device_ip_relations_mb`).first();
  deepStrictEqual({...totals},{...before.totals});
  deepStrictEqual(await users.prepare("SELECT COUNT(*) n FROM migration_unlocated_v45").first("n"),before.unlocated);
  for (const db of [users,target.SUBSCRIPTIONS_DB,target.ACTIVITY_DB]) {
    if ((await db.prepare("PRAGMA foreign_key_check").all()).results.length) throw new Error("foreign_key_check_failed");
  }
  for (const [table,order] of [["subscription_catalog","id"],["subscription_versions","source_id"],
    ["subscription_bodies","source_id"],["subscription_body_parts","source_id,part_index"]]) {
    await compareTable(subscriptions,target.SUBSCRIPTIONS_DB,table,order);
  }
  return before;
}

async function compareTable(snapshot, db, table, order) {
  const size = table.includes("parts") ? 4 : 200;
  const sql = `SELECT * FROM ${table} ORDER BY ${order} LIMIT ? OFFSET ?`;
  for (let offset=0;;offset+=size) {
    const expected = snapshot.prepare(sql).all(size,offset);
    const actual = (await db.prepare(sql).bind(size,offset).all()).results;
    // Never include row contents in migration errors.
    try { deepStrictEqual(actual.map(r=>({...r})),expected.map(r=>({...r}))); }
    catch { throw new Error(`snapshot_mismatch:${table}:${offset}`); }
    if (expected.length<size) return;
  }
}

export async function retireLogs(snapshot, db, apply) {
  const tables = [];
  for (const [name,order] of archivedTables) {
    if (!await db.prepare("SELECT name FROM sqlite_schema WHERE type='table' AND name=?").bind(name).first()) continue;
    if (!snapshot?.prepare("SELECT name FROM sqlite_schema WHERE type='table' AND name=?").get(name)) {
      throw new Error("missing_log_backup:"+name);
    }
    await compareTable(snapshot,db,name,order);
    tables.push(name);
  }
  if (apply && tables.length) await db.batch(tables.map(name=>db.prepare("DROP TABLE "+name)));
  return tables.length;
}
