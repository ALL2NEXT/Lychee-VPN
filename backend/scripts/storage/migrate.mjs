import { inspectCurrent, verifyCurrent, retireLogs } from "./activity-cutover.mjs";
import { createHash } from "node:crypto";
import { createReadStream, copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync,
  realpathSync, renameSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { basename, dirname, isAbsolute, join, relative, resolve } from "node:path";
import { backup, DatabaseSync } from "node:sqlite";
import { parseArgs } from "node:util";
import { fileURLToPath } from "node:url";
import { createLinuxStorage, openSqliteDatabase } from "../../server/entry/linux/storage.ts";
import { initializeUserSchemaDatabase } from "../../server/infrastructure/storage/user-schema.ts";
import { cloudflareStorage } from "./cloudflare.mjs";
import { buildLegacyPlan, columns } from "./legacy-data.mjs";
import { migrateStorageData } from "./import-data.mjs";

const databaseFiles = ["users.sqlite", "subscriptions.sqlite", "logs.sqlite"];
const snapshotFiles = [...databaseFiles, "config.sqlite", "legacy-config.json", "users.sql", "subscriptions.sql", "logs.sql"];
const migrations = fileURLToPath(new URL("../../migrations/", import.meta.url));

async function sha256(file) {
  const hash = createHash("sha256");
  for await (const chunk of createReadStream(file)) hash.update(chunk);
  return hash.digest("hex");
}

async function linuxBackup(data, directory) {
  const names = [];
  for (const file of [...databaseFiles, "config.sqlite"]) {
    const path = join(data, file);
    if (!existsSync(path)) continue;
    const database = new DatabaseSync(path, { readOnly: true });
    try {
      await backup(database, join(directory, file));
      names.push(file);
    } finally {
      database.close();
    }
  }
  return names;
}

async function obtainBackup(directory, identity, writeBackup, verifyOnly) {
  const path = join(directory, "manifest.json");
  if (!existsSync(path)) {
    if (verifyOnly) throw new Error("storage_backup_required");
    mkdirSync(directory, { recursive: true, mode: 0o700 });
    if (readdirSync(directory).length) throw new Error("storage_backup_directory_is_not_empty");
    const createdAt = new Date().toISOString();
    const files = Object.fromEntries(await Promise.all((await writeBackup(directory)).map(async (name) =>
      [name, await sha256(join(directory, name))])));
    const manifest = { version: 1, identity, createdAt, files };
    writeFileSync(path + ".tmp", JSON.stringify(manifest, null, 2) + "\n", { flag: "wx", mode: 0o600 });
    renameSync(path + ".tmp", path);
  }

  const manifest = JSON.parse(readFileSync(path, "utf8"));
  if (manifest.version !== 1 || !Number.isFinite(Date.parse(manifest.createdAt)) ||
      JSON.stringify(manifest.identity) !== JSON.stringify(identity)) {
    throw new Error("storage_backup_target_mismatch");
  }
  for (const [file, digest] of Object.entries(manifest.files)) {
    if (!snapshotFiles.includes(file) || await sha256(join(directory, file)) !== digest) {
      throw new Error(`storage_backup_checksum_mismatch:${basename(file)}`);
    }
  }
  return { ...manifest, digest: await sha256(path) };
}

function openBackup(directory, files, name) {
  return Object.hasOwn(files, name) ? new DatabaseSync(join(directory, name), { readOnly: true }) : null;
}

function readConfigBackup(directory, manifest) {
  const cutoff = Date.parse(manifest.createdAt);
  const configDb = openBackup(directory, manifest.files, "config.sqlite");
  if (configDb) {
    try {
      return new Map(configDb.prepare(
        "SELECT key, value FROM linux_config_kv WHERE expires_at IS NULL OR expires_at > ? ORDER BY key",
      ).all(cutoff).map((item) => [item.key, item.value]));
    } finally {
      configDb.close();
    }
  }
  if (!Object.hasOwn(manifest.files, "legacy-config.json")) return new Map();
  const entries = JSON.parse(readFileSync(join(directory, "legacy-config.json"), "utf8"));
  const decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });
  return new Map(entries.filter(({ key, expiresAt }) =>
    (expiresAt === null || expiresAt > cutoff) &&
    /^(?:state:v1$|system-log-settings:v[12]|subscription-(?:content|cache):v1:)/.test(key))
    .map(({ key, base64 }) => [key, decoder.decode(Buffer.from(base64, "base64"))]));
}

function createDryRunCopies(directory, manifest, scratch) {
  for (const name of databaseFiles) {
    if (!Object.hasOwn(manifest.files, name)) continue;
    const file = join(scratch, name);
    copyFileSync(join(directory, name), file);
    if (manifest.identity.platform !== "cloudflare" || name === "users.sqlite") continue;
    const database = new DatabaseSync(file);
    try {
      if (!columns(database, "d1_migrations").size) throw new Error(`d1_migration_history_missing:${name}`);
      database.exec(`CREATE TABLE linux_backend_migrations (
        name TEXT PRIMARY KEY, applied_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
      )`);
      const record = database.prepare("INSERT INTO linux_backend_migrations (name) VALUES (?)");
      for (const row of database.prepare("SELECT name FROM d1_migrations").all()) record.run(basename(row.name));
    } finally {
      database.close();
    }
  }
}

function openLinuxForVerification(data) {
  const connections = [];
  try {
    for (const file of databaseFiles) {
      const path = join(data, file);
      if (!existsSync(path)) throw new Error(`storage_database_missing:${file}`);
      connections.push(openSqliteDatabase(path));
    }
    const [USERS_DB, SUBSCRIPTIONS_DB, ACTIVITY_DB] = connections;
    return { USERS_DB, SUBSCRIPTIONS_DB, ACTIVITY_DB, close: () => connections.forEach((db) => db.close()) };
  } catch (error) {
    for (const db of connections) db.close();
    throw error;
  }
}

async function main() {
  const { values } = parseArgs({ options: {
    "linux-data": { type: "string" }, cloudflare: { type: "string" }, "legacy-kv-id": { type: "string" },
    "backup-dir": { type: "string" }, "dry-run": { type: "boolean" }, apply: { type: "boolean" },
    verify: { type: "boolean" },
  } });
  if (Boolean(values["linux-data"]) === Boolean(values.cloudflare) || !values["backup-dir"] ||
      [values["dry-run"], values.apply, values.verify].filter(Boolean).length > 1) {
    throw new Error("usage: npm run db:migrate -- (--linux-data DIR | --cloudflare WRANGLER --legacy-kv-id ID) --backup-dir DIR [--dry-run | --apply | --verify]");
  }
  const mode = values.apply ? "apply" : values.verify ? "verify" : "dry-run";
  const directory = resolve(values["backup-dir"]);
  const data = values["linux-data"] ? realpathSync(resolve(values["linux-data"])) : null;
  if (data === directory) throw new Error("choose_a_separate_backup_directory");
  const cloud = data ? null : cloudflareStorage(values.cloudflare, values["legacy-kv-id"]);
  const identity = cloud?.identity ?? { platform: "linux", data };
  const manifest = await obtainBackup(directory, identity, cloud?.backup ?? ((path) => linuxBackup(data, path)), mode === "verify");
  const legacyUsers = openBackup(directory, manifest.files, "users.sqlite");
  const oldLogs = openBackup(directory, manifest.files, "logs.sqlite");
  const legacySubscriptions = openBackup(directory, manifest.files, "subscriptions.sqlite");
  let target;
  let scratch;
  try {
    const current = inspectCurrent(legacyUsers,legacySubscriptions);
    if (current) console.error(JSON.stringify({unlocated:current.unlocated}));
    if (!current && legacyUsers && columns(legacyUsers,"account_device_ip_relations_mb").size) {
      throw new Error("already_upgraded_use_original_backup");
    }
    if (!current && cloud && !values["legacy-kv-id"]) throw new Error("legacy_namespace_required");
    const plan = current ? null : await buildLegacyPlan(readConfigBackup(directory, manifest), legacySubscriptions);
    if (mode === "dry-run") {
      const root = realpathSync(tmpdir());
      scratch = mkdtempSync(join(root, "lychee-storage-"));
      createDryRunCopies(directory, manifest, scratch);
      target = await createLinuxStorage(scratch, migrations);
    } else if (cloud) {
      if (mode === "apply") {
        cloud.migrateSchemas();
        await initializeUserSchemaDatabase(cloud.env.USERS_DB);
      }
      target = cloud.env;
    } else {
      target = mode === "verify" ? openLinuxForVerification(data) : await createLinuxStorage(data, migrations);
    }
    if (!target.ACTIVITY_DB) throw new Error("activity_database_unavailable");
    const report = current ? await verifyCurrent(current,legacySubscriptions,target) : await migrateStorageData(legacyUsers, target, plan, manifest.digest, mode === "verify",
      (database) => console.error(JSON.stringify({ mode, verifying: database })));
    if (!await target.ACTIVITY_DB.prepare("SELECT id FROM security_rules_mb WHERE id='frequency'").first()) {
      throw new Error("activity_schema_missing");
    }
    const oldTables = await retireLogs(oldLogs,target.ACTIVITY_DB,mode !== "verify");
    if (oldTables && mode === "verify") throw new Error("log_cutover_incomplete");
    console.log(JSON.stringify({ ok: true, oldTables, mode, backup: directory, ...report }, null, 2));
  } finally {
    target?.close?.();
    oldLogs?.close();
    legacySubscriptions?.close();
    legacyUsers?.close();
    if (scratch) {
      const root = realpathSync(tmpdir());
      const resolved = realpathSync(scratch);
      const child = relative(root, resolved);
      if (!isAbsolute(child) && child.startsWith("lychee-storage-") && dirname(resolved) === root) {
        rmSync(resolved, { recursive: true, force: true });
      }
    }
  }
}

main().catch((error) => {
  console.error(JSON.stringify({ ok: false, error: error instanceof Error ? error.message : String(error) }));
  process.exitCode = 1;
});
