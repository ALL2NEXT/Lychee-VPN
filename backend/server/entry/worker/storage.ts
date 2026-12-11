import type {
  Database,
  DatabaseResult,
  PreparedStatement,
} from "../../infrastructure/storage/contracts.ts";
import { APK_UPLOAD_PART_BYTES } from "../../infrastructure/storage/managed-apk.ts";
import type { ManagedApkStorage, ManagedApkStorageStatus, StoredApkObject } from "../../infrastructure/storage/managed-apk.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";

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
  APK_BUCKET?: R2Bucket;
  APK_STAGING_BUCKET?: R2Bucket;
  R2_PUBLIC_BASE_URL?: string;
  APK_SIGNING_CERT_SHA256?: string;
  APK_MAX_FILE_BYTES?: string;
}

function createR2ApkStorage(objects: R2Bucket | undefined, staging: R2Bucket | undefined): ManagedApkStorage | undefined {
  if (!objects) return undefined;
  const rangeCacheBytes = 8 * 1024 * 1024;
  const stagingObjectMaxAgeMs = 24 * 60 * 60 * 1000;
  let cachedRangeKey = "";
  let cachedRangeOffset = -1;
  let cachedRange = new Uint8Array(0);
  const listObjects = async (): Promise<StoredApkObject[]> => {
    const result: StoredApkObject[] = [];
    let cursor: string | undefined;
    do {
      const page = await objects.list({ prefix: "v", limit: 1000, ...(cursor ? { cursor } : {}) });
      for (const item of page.objects) {
        const version = /^v((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))\//.exec(item.key)?.[1];
        if (!version || item.key !== `v${version}/${APK_FILENAME}`) continue;
        result.push({ key: item.key, size: item.size, uploadedAt: item.uploaded.toISOString(), etag: item.etag });
      }
      cursor = page.truncated ? page.cursor : undefined;
    } while (cursor);
    return result.sort((a, b) => b.uploadedAt.localeCompare(a.uploadedAt));
  };
  const status = async (): Promise<ManagedApkStorageStatus> => {
    if (staging) {
      let cursor: string | undefined;
      do {
        const page = await staging.list({ prefix: "uploads/", limit: 1000, ...(cursor ? { cursor } : {}) });
        const expired = page.objects.filter((object) => Date.now() - object.uploaded.getTime() > stagingObjectMaxAgeMs);
        await Promise.all(expired.map((object) => staging.delete(object.key)));
        cursor = page.truncated ? page.cursor : undefined;
      } while (cursor);
    }
    const listed = await listObjects();
    return {
      backend: "r2", status: "connected", uploadAvailable: Boolean(staging),
      fileCount: listed.length, usedBytes: listed.reduce((sum, object) => sum + object.size, 0),
      availableBytes: null, message: staging ? "" : "apk_staging_binding_not_configured",
    };
  };
  const decodeSession = (value: string) => {
    let decoded: unknown;
    try {
      const encoded = value.replace(/-/g, "+").replace(/_/g, "/");
      decoded = JSON.parse(atob(encoded + "=".repeat((4 - encoded.length % 4) % 4)));
    } catch { throw new Error("invalid_apk_upload_session"); }
    if (!decoded || typeof decoded !== "object" || Array.isArray(decoded)) throw new Error("invalid_apk_upload_session");
    const fields = decoded as Record<string, unknown>;
    if (typeof fields.key !== "string" || !/^uploads\/[0-9a-f-]{36}\/[a-zA-Z0-9][a-zA-Z0-9._-]*\.apk$/.test(fields.key) ||
        typeof fields.id !== "string" || fields.id.length < 8 || fields.id.length > 512 ||
        typeof fields.size !== "number" || !Number.isSafeInteger(fields.size)) throw new Error("invalid_apk_upload_session");
    return { key: fields.key, id: fields.id, size: fields.size };
  };
  return {
    backend: "r2",
    getStatus: status,
    listObjects,
    async readRange(key, offset, length) {
      const temporary = key.startsWith("apk-stage:");
      const bucket = temporary ? staging : objects;
      const path = temporary ? key.slice("apk-stage:".length) : key;
      if (!bucket) throw new Error("apk_storage_unavailable");
      if (!Number.isSafeInteger(offset) || !Number.isSafeInteger(length) || offset < 0 || length < 0) {
        throw new Error("apk_storage_range_invalid");
      }
      const rangeKey = `${temporary ? "staging" : "objects"}:${path}`;
      if (length <= rangeCacheBytes && offset >= cachedRangeOffset &&
          offset + length <= cachedRangeOffset + cachedRange.length && rangeKey === cachedRangeKey) {
        return cachedRange.slice(offset - cachedRangeOffset, offset - cachedRangeOffset + length);
      }
      const rangeOffset = length <= rangeCacheBytes ? Math.floor(offset / rangeCacheBytes) * rangeCacheBytes : offset;
      const rangeLength = length <= rangeCacheBytes ? rangeCacheBytes : length;
      const object = await bucket.get(path, { range: { offset: rangeOffset, length: rangeLength } });
      if (!object) throw new Error("apk_object_not_found");
      const bytes = new Uint8Array(await object.arrayBuffer());
      if (length <= rangeCacheBytes) {
        cachedRangeKey = rangeKey;
        cachedRangeOffset = rangeOffset;
        cachedRange = bytes;
        if (offset + length > cachedRangeOffset + cachedRange.length) throw new Error("apk_storage_range_invalid");
        return cachedRange.slice(offset - cachedRangeOffset, offset - cachedRangeOffset + length);
      }
      return bytes;
    },
    async readChecksum(key) {
      const object = await objects.get(`${key}.sha256`);
      if (!object) return null;
      if (object.size > 1024) throw new Error("apk_checksum_invalid");
      return await object.text();
    },
    async beginUpload(expectedSize) {
      if (!staging) throw new Error("apk_storage_not_configured");
      const nonce = crypto.randomUUID();
      const key = `uploads/${nonce}/${APK_FILENAME}`;
      const upload = await staging.createMultipartUpload(key, {
        httpMetadata: { contentType: "application/vnd.android.package-archive" },
      });
      return btoa(JSON.stringify({ key, id: upload.uploadId, size: expectedSize })).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
    },
    async uploadPart(session, partNumber, bytes) {
      if (!staging) throw new Error("apk_storage_not_configured");
      const upload = decodeSession(session);
      const expectedLength = Math.min(APK_UPLOAD_PART_BYTES,
        upload.size - (partNumber - 1) * APK_UPLOAD_PART_BYTES);
      if (!Number.isSafeInteger(partNumber) || partNumber < 1 || expectedLength < 1 || bytes.length !== expectedLength) {
        throw new Error("apk_upload_part_invalid");
      }
      return (await staging.resumeMultipartUpload(upload.key, upload.id).uploadPart(partNumber, bytes)).etag;
    },
    async finishUpload(session, parts) {
      if (!staging) throw new Error("apk_storage_not_configured");
      const upload = decodeSession(session);
      const ordered = parts.slice().sort((a, b) => a.partNumber - b.partNumber);
      const object = await staging.resumeMultipartUpload(upload.key, upload.id).complete(ordered);
      if (object.size !== upload.size) throw new Error("apk_upload_incomplete");
      return { stagingKey: `apk-stage:${upload.key}`, size: object.size };
    },
    async abortUpload(session) {
      if (!staging) return;
      const upload = decodeSession(session);
      await staging.resumeMultipartUpload(upload.key, upload.id).abort();
    },
    async deleteStaging(stagingKey) {
      const sourceKey = stagingKey.startsWith("apk-stage:") ? stagingKey.slice("apk-stage:".length) : "";
      if (!staging || !sourceKey || !/^uploads\/[0-9a-f-]{36}\/[a-zA-Z0-9][a-zA-Z0-9._-]*\.apk$/.test(sourceKey)) {
        throw new Error("invalid_apk_upload_session");
      }
      await staging.delete(sourceKey);
    },
    async commitUpload(stagingKey, version, expectedSize, sha256) {
      const sourceKey = stagingKey.startsWith("apk-stage:") ? stagingKey.slice("apk-stage:".length) : "";
      if (!staging || !sourceKey) throw new Error("apk_storage_unavailable");
      const source = await staging.get(sourceKey);
      if (!source || source.size !== expectedSize || !source.body) throw new Error("apk_upload_incomplete");
      const result = await objects.put(`v${version}/${APK_FILENAME}`, source.body, {
        onlyIf: { etagDoesNotMatch: "*" },
        httpMetadata: { contentType: "application/vnd.android.package-archive" },
        customMetadata: { sha256 },
      });
      if (!result) throw new Error("apk_version_already_exists");
      cachedRangeKey = "";
      try {
        const checksumResult = await objects.put(`v${version}/${APK_FILENAME}.sha256`, `${sha256}  ${APK_FILENAME}\n`, {
          onlyIf: { etagDoesNotMatch: "*" },
          httpMetadata: { contentType: "text/plain; charset=utf-8" },
        });
        if (!checksumResult) throw new Error("apk_version_already_exists");
      } catch (error) {
        await objects.delete(`v${version}/${APK_FILENAME}`);
        throw error;
      }
      await staging.delete(sourceKey);
    },
    async deleteObject(key) { await objects.delete(key); await objects.delete(`${key}.sha256`); cachedRangeKey = ""; },
    async hasObject(key, expectedSize) {
      const object = await objects.head(key);
      return Boolean(object && (expectedSize === undefined || object.size === expectedSize));
    },
  };
}

export function createWorkerEnv(bindings: WorkerBindings) {
  const apkStorage = createR2ApkStorage(bindings.APK_BUCKET, bindings.APK_STAGING_BUCKET);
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
    APK_STORAGE: apkStorage,
    R2_PUBLIC_BASE_URL: bindings.R2_PUBLIC_BASE_URL,
    APK_SIGNING_CERT_SHA256: bindings.APK_SIGNING_CERT_SHA256,
    APK_MAX_FILE_BYTES: bindings.APK_MAX_FILE_BYTES,
    DOWNLOAD_PROXY_CACHE: caches.default,
    runtimePlatform: "worker" as const,
  };
}
