import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { initializeUserSchemaDatabase } from "../../server/infrastructure/storage/user-schema.ts";

export const workerDatabases = ["USERS_DB", "SUBSCRIPTIONS_DB", "ACTIVITY_DB"];

export function migrationFiles(component) {
  const path = fileURLToPath(new URL(`../../migrations/${component}/`, import.meta.url));
  return readdirSync(path).filter((name) => name.endsWith(".sql")).sort().map((name) => join(path, name));
}

export async function applyD1Migration(db, file) {
  const statements = [];
  let sql = "";
  for (const line of readFileSync(file, "utf8").split(/\r?\n/)) {
    if (!line.trim() || line.trimStart().startsWith("--")) continue;
    sql += line + "\n";
    if (!line.endsWith(";")) continue;
    if (/^CREATE TRIGGER/i.test(sql.trimStart()) && line.trim() !== "END;") continue;
    statements.push(db.prepare(sql));
    sql = "";
  }
  if (sql) throw new Error(`unterminated_test_migration:${file}`);
  await db.batch(statements);
}

export async function initializeWorkerDatabases(mf, { users = true, subscriptions = true } = {}) {
  const [USERS_DB, SUBSCRIPTIONS_DB, ACTIVITY_DB] = await Promise.all(workerDatabases.map((name) => mf.getD1Database(name)));
  await Promise.all([
    users && initializeUserSchemaDatabase(USERS_DB),
    ...[[SUBSCRIPTIONS_DB, "subscriptions", subscriptions], [ACTIVITY_DB, "activity", true]].map(
      async ([db, component, enabled]) => {
        if (enabled) for (const file of migrationFiles(component)) await applyD1Migration(db, file);
      },
    ),
  ]);
  return { USERS_DB, SUBSCRIPTIONS_DB, ACTIVITY_DB };
}
