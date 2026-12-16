import { mkdirSync, readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { DatabaseSync, type SQLInputValue } from "node:sqlite";
import type {
  Database,
  DatabaseResult,
  PreparedStatement,
} from "../../infrastructure/storage/contracts.ts";
import { initializeUserSchemaDatabase } from "../../infrastructure/storage/user-schema.ts";

type SqliteStatement = ReturnType<DatabaseSync["prepare"]>;

function asResult<T>(results: T[] = [], changes = 0): DatabaseResult<T> {
  return {
    results,
    meta: { changes },
  };
}

function normalizeSqliteValue(value: unknown): SQLInputValue {
  if (value === null || value === undefined) return null;
  if (typeof value === "boolean") return value ? 1 : 0;
  if (typeof value === "string" || typeof value === "number" || typeof value === "bigint") {
    return value;
  }
  if (value instanceof ArrayBuffer) return new Uint8Array(value);
  if (ArrayBuffer.isView(value)) {
    const bytes = new Uint8Array(value.byteLength);
    bytes.set(new Uint8Array(value.buffer, value.byteOffset, value.byteLength));
    return bytes;
  }
  throw new TypeError("sqlite_unsupported_bind_value");
}

class SqlitePreparedStatement implements PreparedStatement {
  private readonly database: DatabaseSync;
  private readonly sql: string;
  private readonly values: SQLInputValue[];

  constructor(database: DatabaseSync, sql: string, values: SQLInputValue[] = []) {
    this.database = database;
    this.sql = sql;
    this.values = values;
  }

  bind(...values: unknown[]): PreparedStatement {
    return new SqlitePreparedStatement(this.database, this.sql, values.map(normalizeSqliteValue));
  }

  belongsTo(database: DatabaseSync) {
    return this.database === database;
  }

  private statement(): SqliteStatement {
    return this.database.prepare(this.sql);
  }

  first<T = Record<string, unknown>>(columnName?: string): Promise<T | null> {
    const row = this.statement().get(...this.values) as Record<string, unknown> | undefined;
    if (!row) return Promise.resolve(null);
    return Promise.resolve((columnName === undefined ? row : row[columnName] ?? null) as T);
  }

  all<T = Record<string, unknown>>(): Promise<DatabaseResult<T>> {
    const rows = this.statement().all(...this.values) as T[];
    return Promise.resolve(asResult(rows));
  }

  run<T = Record<string, unknown>>(): Promise<DatabaseResult<T>> {
    return Promise.resolve(this.executeRun<T>());
  }

  executeRun<T = Record<string, unknown>>() {
    const result = this.statement().run(...this.values);
    return asResult<T>([], Number(result.changes));
  }

  executeForBatch<T = Record<string, unknown>>() {
    const statement = this.statement();
    return statement.columns().length > 0
      ? asResult(statement.all(...this.values) as T[])
      : this.executeRun<T>();
  }
}

export class SqliteDatabase implements Database {
  readonly database: DatabaseSync;

  constructor(database: DatabaseSync) {
    this.database = database;
  }

  prepare(query: string): PreparedStatement {
    return new SqlitePreparedStatement(this.database, query);
  }

  batch<T = unknown>(statements: PreparedStatement[]): Promise<DatabaseResult<T>[]> {
    const transaction = this.database.isTransaction;
    if (transaction) throw new Error("sqlite_batch_nested_transaction");
    this.database.exec("BEGIN IMMEDIATE");
    try {
      const results = statements.map((statement) => {
        if (!(statement instanceof SqlitePreparedStatement) || !statement.belongsTo(this.database)) {
          throw new TypeError("sqlite_batch_received_foreign_statement");
        }
        return statement.executeForBatch<T>();
      });
      this.database.exec("COMMIT");
      return Promise.resolve(results);
    } catch (error) {
      this.database.exec("ROLLBACK");
      throw error;
    }
  }

  close() {
    this.database.close();
  }
}

export function openSqliteDatabase(path: string) {
  const database = new DatabaseSync(path);
  try {
    database.exec(`
      PRAGMA foreign_keys = ON;
      PRAGMA busy_timeout = 5000;
      PRAGMA journal_mode = WAL;
      PRAGMA synchronous = NORMAL;
    `);
    return new SqliteDatabase(database);
  } catch (error) {
    database.close();
    throw error;
  }
}

export function applySqliteMigrations(database: DatabaseSync, directory: string) {
  database.exec(`
    CREATE TABLE IF NOT EXISTS linux_backend_migrations (
      name TEXT PRIMARY KEY,
      applied_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
    )
  `);
  const migrations = readdirSync(directory).filter((name) => /^\d+.*\.sql$/i.test(name)).sort();
  const applied = database.prepare("SELECT name FROM linux_backend_migrations WHERE name = ?");
  const record = database.prepare("INSERT INTO linux_backend_migrations (name) VALUES (?)");
  for (const name of migrations) {
    database.exec("BEGIN IMMEDIATE");
    try {
      if (!applied.get(name)) {
        database.exec(readFileSync(join(directory, name), "utf8"));
        record.run(name);
      }
      database.exec("COMMIT");
    } catch (error) {
      database.exec("ROLLBACK");
      throw new Error(`sqlite_migration_failed:${name}`, { cause: error });
    }
  }
}

export async function createLinuxStorage(dataDirectory: string, migrationDirectory: string) {
  mkdirSync(dataDirectory, { recursive: true });
  const users = openSqliteDatabase(join(dataDirectory, "users.sqlite"));
  let subscriptions: SqliteDatabase | undefined;
  let activity: SqliteDatabase | undefined;
  try {
    subscriptions = openSqliteDatabase(join(dataDirectory, "subscriptions.sqlite"));
    await initializeUserSchemaDatabase(users);
    applySqliteMigrations(subscriptions.database, join(migrationDirectory, "subscriptions"));

    try {
      activity = openSqliteDatabase(join(dataDirectory, "logs.sqlite"));
      applySqliteMigrations(activity.database, join(migrationDirectory, "activity"));
    } catch (error) {
      activity?.close();
      activity = undefined;
      console.error(JSON.stringify({
        message: "activity_database_unavailable",
        error: error instanceof Error ? error.message : String(error),
      }));
    }
    return {
      USERS_DB: users,
      SUBSCRIPTIONS_DB: subscriptions,
      ACTIVITY_DB: activity,
      close() {
        activity?.close();
        subscriptions?.close();
        users.close();
      },
    };
  } catch (error) {
    subscriptions?.close();
    users.close();
    throw error;
  }
}
