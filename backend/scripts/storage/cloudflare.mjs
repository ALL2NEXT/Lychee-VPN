import { spawnSync } from "node:child_process";
import { closeSync, openSync, readFileSync, writeFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { setTimeout } from "node:timers/promises";
import ts from "typescript";

const databaseNames = { USERS_DB: "users", SUBSCRIPTIONS_DB: "subscriptions", ACTIVITY_DB: "logs" };
const uuid = /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i;

export function cloudflareStorage(configPath, namespace) {
  const configFile = resolve(configPath);
  const { config, error } = ts.parseConfigFileTextToJson(configFile, readFileSync(configFile, "utf8"));
  if (error) throw new Error("invalid_wrangler_configuration");
  const account = config?.account_id;
  const token = process.env.CLOUDFLARE_API_TOKEN;
  if (!/^[\da-f]{32}$/i.test(account) || !token) throw new Error("cloudflare_account_or_token_missing");
  if (namespace && !/^[\da-f]{32}$/i.test(namespace)) throw new Error("valid_legacy_namespace_id_required");
  const ids = Object.fromEntries(Object.keys(databaseNames).map((binding) => {
    const id = config.d1_databases?.find((item) => item.binding === binding)?.database_id;
    if (!uuid.test(id)) throw new Error(`real_d1_id_required:${binding}`);
    return [binding, id];
  }));
  if (new Set(Object.values(ids)).size !== Object.keys(ids).length) throw new Error("d1_database_ids_must_be_distinct");

  const base = `https://api.cloudflare.com/client/v4/accounts/${account}`;
  const headers = { authorization: `Bearer ${token}` };
  const apiFetch = async (path, init = {}) => {
    for (let attempt = 0; ; attempt += 1) {
      const response = await fetch(base + path, {
        ...init, headers: { ...headers, ...init.headers }, signal: AbortSignal.timeout(60_000),
      });
      if (response.status !== 429 || attempt === 5) return response;
      const seconds = Number(response.headers.get("retry-after")) || Math.min(120, 10 * 2 ** attempt);
      await response.body?.cancel();
      await setTimeout(seconds * 1000);
    }
  };
  const env = Object.fromEntries(Object.entries(ids).map(([binding, id]) => [
    binding, new D1HttpDatabase(apiFetch, id, binding),
  ]));
  const wrangler = (args) => runCommand(process.execPath, [
    resolve("node_modules/wrangler/bin/wrangler.js"), ...args, "--config", configFile,
  ], { env: { ...process.env, CLOUDFLARE_ACCOUNT_ID: account } }, args.slice(0, 3).join("_"));

  return {
    identity: { platform: "cloudflare", account, ids, legacyNamespace: namespace },
    env,
    async backup(directory) {
      const names = [];
      for (const [binding, name] of Object.entries(databaseNames)) {
        const tableCount = await env[binding].prepare(
          "SELECT COUNT(*) AS n FROM sqlite_schema WHERE type = 'table' AND name <> '_cf_KV' AND name NOT GLOB 'sqlite_*'",
        ).first("n");
        if (!tableCount) continue;
        const sql = join(directory, name + ".sql");
        wrangler(["d1", "export", binding, "--remote", "--output", sql]);
        const sqlite = join(directory, name + ".sqlite");
        const fd = openSync(sql, "r");
        try {
          runCommand("sqlite3", ["-bail", sqlite], { stdio: [fd, "pipe", "pipe"] }, "sqlite_import_backup");
        } finally {
          closeSync(fd);
        }
        names.push(name + ".sql", name + ".sqlite");
      }
      if (!namespace) return names;
      const entries = await exportNamespace(apiFetch, namespace);
      writeFileSync(join(directory, "legacy-config.json"), JSON.stringify(entries), { mode: 0o600, flag: "wx" });
      return [...names, "legacy-config.json"];
    },
    migrateSchemas() {
      for (const binding of ["SUBSCRIPTIONS_DB", "ACTIVITY_DB"]) {
        wrangler(["d1", "migrations", "apply", binding, "--remote"]);
      }
    },
  };
}

function runCommand(command, args, options, action) {
  const result = spawnSync(command, args, { windowsHide: true, encoding: "utf8", ...options });
  if (result.status !== 0) throw new Error(`${action}_failed:${result.error?.code ?? result.status}`);
}

async function exportNamespace(apiFetch, namespace) {
  const base = `/storage/kv/namespaces/${namespace}`;
  const entries = [];
  let cursor;
  do {
    const params = new URLSearchParams({ limit: "1000", ...(cursor ? { cursor } : {}) });
    const response = await apiFetch(`${base}/keys?${params}`);
    if (!response.ok) throw new Error(`legacy_namespace_list_failed:${response.status}`);
    const page = await response.json();
    if (!page.success || !Array.isArray(page.result)) throw new Error("legacy_namespace_list_invalid");
    for (const key of page.result) {
      const value = await apiFetch(`${base}/values/${encodeURIComponent(key.name)}`);
      const expiresAt = key.expiration ? key.expiration * 1000 : null;
      if (value.status === 404 && expiresAt && expiresAt <= Date.now()) continue;
      if (!value.ok) throw new Error(`legacy_namespace_read_failed:${value.status}`);
      entries.push({
        key: key.name, base64: Buffer.from(await value.arrayBuffer()).toString("base64"),
        expiresAt, metadata: key.metadata,
      });
    }
    cursor = page.result_info?.cursor;
  } while (cursor);
  return entries;
}

class D1HttpStatement {
  constructor(database, sql, params = []) {
    this.database = database;
    this.sql = sql;
    this.params = params;
  }

  bind(...values) {
    // D1's REST API accepts string parameters. Preserve SQLite NULL and numeric types.
    let index = 0;
    const sql = this.sql.replaceAll("?", () => {
      const value = values[index++];
      return typeof value === "string" ? "?" : "json_extract(?, '$')";
    });
    if (index !== values.length) throw new Error("migration_sql_bind_count_mismatch");
    return new D1HttpStatement(this.database, sql, values.map((value) =>
      typeof value === "string" ? value : JSON.stringify(value ?? null)));
  }

  run() { return this.all(); }

  async all() {
    return (await this.database.batch([this]))[0];
  }

  async first(column) {
    const row = (await this.all()).results[0];
    return (column === undefined ? row : row?.[column]) ?? null;
  }
}

class D1HttpDatabase {
  constructor(apiFetch, id, binding) {
    this.apiFetch = apiFetch;
    this.id = id;
    this.binding = binding;
  }

  prepare(sql) {
    return new D1HttpStatement(this, sql);
  }

  async batch(statements) {
    const batch = statements.map((statement) => {
      if (statement.database !== this) throw new Error("migration_batch_received_foreign_statement");
      return { sql: statement.sql, params: statement.params };
    });
    const response = await this.apiFetch(`/d1/database/${this.id}/query`, {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ batch }),
    });
    if (!response.ok) throw new Error(`d1_migration_query_failed:${this.binding}:${response.status}`);
    const result = await response.json();
    if (!result.success || result.result?.length !== batch.length ||
        result.result.some((item) => item.success === false || !Array.isArray(item.results))) {
      throw new Error(`d1_migration_query_rejected:${this.binding}`);
    }
    return result.result;
  }
}
