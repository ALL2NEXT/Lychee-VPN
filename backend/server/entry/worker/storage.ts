import type {
  Database,
  DatabaseResult,
  PreparedStatement,
} from "../../infrastructure/storage/contracts.ts";

class CloudflarePreparedStatement implements PreparedStatement {
  constructor(private readonly database: D1Database, private readonly statement: D1PreparedStatement) {}

  nativeStatement(database: D1Database) {
    if (database !== this.database) throw new TypeError("cloudflare_batch_received_foreign_statement");
    return this.statement;
  }

  bind(...values: unknown[]): PreparedStatement {
    return new CloudflarePreparedStatement(this.database, this.statement.bind(...values));
  }

  first<T = Record<string, unknown>>(columnName?: string): Promise<T | null> {
    return columnName === undefined
      ? this.statement.first<T>()
      : this.statement.first<T>(columnName);
  }

  async all<T = Record<string, unknown>>(): Promise<DatabaseResult<T>> {
    const result = await this.statement.all<T>();
    return { results: result.results, meta: { changes: result.meta.changes } };
  }

  async run<T = Record<string, unknown>>(): Promise<DatabaseResult<T>> {
    const result = await this.statement.run<T>();
    return { results: result.results, meta: { changes: result.meta.changes } };
  }
}

class CloudflareDatabase implements Database {
  constructor(private readonly database: D1Database) {}

  prepare(query: string): PreparedStatement {
    return new CloudflarePreparedStatement(this.database, this.database.prepare(query));
  }

  async batch<T = unknown>(statements: PreparedStatement[]): Promise<DatabaseResult<T>[]> {
    const nativeStatements = statements.map((statement) => {
      if (!(statement instanceof CloudflarePreparedStatement)) {
        throw new TypeError("cloudflare_batch_received_foreign_statement");
      }
      return statement.nativeStatement(this.database);
    });
    const results = await this.database.batch<T>(nativeStatements);
    return results.map((result) => ({
      results: result.results,
      meta: { changes: result.meta.changes },
    }));
  }
}

export interface WorkerBindings extends Omit<
  Partial<CloudflareBindings>,
  "SERVICE_NAME" | "DOWNLOAD_PROXY_PUBLIC_BASE_URL"
> {
  ADMIN_PATH?: string;
  ADMIN_TOKEN?: string;
  GITHUB_TOKEN?: string;
  SERVICE_NAME?: string;
  CLIENT_TRANSPORT_PRIVATE_KEY?: string;
  DOWNLOAD_PROXY_PUBLIC_BASE_URL?: string;
}

export function createWorkerEnv(bindings: WorkerBindings) {
  return {
    ...(bindings.USERS_DB ? { USERS_DB: new CloudflareDatabase(bindings.USERS_DB) } : {}),
    ...(bindings.SUBSCRIPTIONS_DB
      ? { SUBSCRIPTIONS_DB: new CloudflareDatabase(bindings.SUBSCRIPTIONS_DB) }
      : {}),
    ...(bindings.LOGS_DB ? { LOGS_DB: new CloudflareDatabase(bindings.LOGS_DB) } : {}),
    ADMIN_PATH: bindings.ADMIN_PATH,
    ADMIN_TOKEN: bindings.ADMIN_TOKEN,
    GITHUB_TOKEN: bindings.GITHUB_TOKEN,
    SERVICE_NAME: bindings.SERVICE_NAME,
    CLIENT_TRANSPORT_PRIVATE_KEY: bindings.CLIENT_TRANSPORT_PRIVATE_KEY,
    DOWNLOAD_PROXY_PUBLIC_BASE_URL: bindings.DOWNLOAD_PROXY_PUBLIC_BASE_URL,
    DOWNLOAD_PROXY_CACHE: caches.default,
    runtimePlatform: "worker" as const,
  };
}
