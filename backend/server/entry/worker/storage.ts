import type {
  Database,
  DatabaseResult,
  PreparedStatement,
} from "../../infrastructure/storage/contracts.ts";
import { APK_MAX_UPLOAD_BYTES, APK_MIN_UPLOAD_BYTES, APK_UPLOAD_EXPIRY_MS, APK_UPLOAD_PART_BYTES, readValidationEvidence, sameApkObject, validApkRange } from "../../infrastructure/storage/managed-apk.ts";
import type { ApkValidationEvidence, ManagedApkStorage, StoredApkObject } from "../../infrastructure/storage/managed-apk.ts";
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
  const recordSuffix = ".validation";
  const stagePrefix = "apk-stage:";
  let cached: { key: string; identity: string; offset: number; data: Uint8Array } | undefined;

  function target(key: string) {
    const temporary = key.startsWith(stagePrefix);
    const bucket = temporary ? staging : objects;
    if (!bucket) throw new Error("apk_storage_unavailable");
    return { bucket, path: temporary ? key.slice(stagePrefix.length) : key };
  }
  function toObject(item: R2Object, key = item.key): StoredApkObject {
    return { backend: "r2", identityScheme: "r2-binding-v1", key, size: item.size,
      uploadedAt: item.uploaded.toISOString(), etag: item.etag, identity: item.version };
  }
  function decodeSession(value: string) {
    let fields: Record<string, unknown>;
    try {
      const encoded = value.replace(/-/g, "+").replace(/_/g, "/");
      fields = JSON.parse(atob(encoded + "=".repeat((4 - encoded.length % 4) % 4)));
      if (!fields || typeof fields !== "object") throw new Error();
    } catch { throw new Error("invalid_apk_upload_session"); }
    const safeKey = typeof fields.key === "string" && /^uploads\/[0-9a-f-]{36}\//.test(fields.key) &&
      fields.key.split("/")[2] === APK_FILENAME && fields.key.split("/").length === 3;
    if (!safeKey || typeof fields.id !== "string" || fields.id.length < 8 || fields.id.length > 512 ||
        typeof fields.size !== "number" || !Number.isSafeInteger(fields.size) ||
        fields.size < APK_MIN_UPLOAD_BYTES || fields.size > APK_MAX_UPLOAD_BYTES) throw new Error("invalid_apk_upload_session");
    return { key: fields.key as string, id: fields.id, size: fields.size };
  }

  async function getObject(key: string, expected: StoredApkObject, range?: R2Range) {
    const { bucket, path } = target(key);
    const result = await bucket.get(path, { onlyIf: { etagMatches: expected.etag }, ...(range ? { range } : {}) });
    if (!result || !("body" in result) || result.version !== expected.identity || result.size !== expected.size) {
      if (result && "body" in result) await result.body.cancel().catch(() => undefined);
      throw new Error("apk_object_changed");
    }
    return result;
  }

  return {
    backend: "r2",
    async getStatus() {
      let message = staging ? "" : "apk_staging_binding_not_configured";
      if (staging && staging !== objects) {
        try { await staging.head("uploads/"); } catch { message = "apk_staging_storage_unavailable"; }
      }
      return { backend: "r2", status: "connected", uploadAvailable: !message, availableBytes: null, message };
    },
    async listObjects() {
      const result: StoredApkObject[] = [];
      const evidence = new Map<string, ApkValidationEvidence>();
      let cursor: string | undefined;
      do {
        const page: R2Objects = await objects.list({ prefix: "v", limit: 1000, include: ["customMetadata"], ...(cursor ? { cursor } : {}) });
        for (const item of page.objects) {
          const version = /^v((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))\//.exec(item.key)?.[1];
          if (!version) continue;
          const key = "v" + version + "/" + APK_FILENAME;
          if (item.key === key) result.push(toObject(item));
          if (item.key === key + recordSuffix) {
            const record = readValidationEvidence(item.customMetadata?.validation);
            if (record) evidence.set(key, record);
          }
        }
        cursor = page.truncated ? page.cursor : undefined;
      } while (cursor);
      for (const object of result) object.validation = evidence.get(object.key);
      return result.sort((a, b) => b.uploadedAt.localeCompare(a.uploadedAt));
    },
    async statObject(key, withValidation) {
      const { bucket, path } = target(key);
      const [item, sidecar] = await Promise.all([
        bucket.head(path),
        withValidation ? bucket.head(path + recordSuffix) : null,
      ]);
      return item ? { ...toObject(item, key), validation: readValidationEvidence(sidecar?.customMetadata?.validation) } : null;
    },
    async readRange(key, offset, length, expected, exact = false) {
      if (!validApkRange(offset, length)) throw new Error("apk_storage_range_invalid");
      const object = expected || await this.statObject(key);
      if (!object) throw new Error("apk_object_not_found");
      if (offset + length > object.size) throw new Error("apk_storage_range_invalid");
      if (!length) return new Uint8Array(0);
      const blockStart = Math.floor(offset / APK_UPLOAD_PART_BYTES) * APK_UPLOAD_PART_BYTES;
      const blockEnd = Math.min(blockStart + APK_UPLOAD_PART_BYTES, object.size);
      if (!exact && cached?.key === key && cached.identity === object.identity && offset >= cached.offset &&
          offset + length <= cached.offset + cached.data.length) {
        return cached.data.slice(offset - cached.offset, offset - cached.offset + length);
      }
      // Use one exact R2 read for a range that straddles aligned blocks.
      const align = !exact && offset + length <= blockEnd;
      const readOffset = align ? blockStart : offset;
      const readLength = align ? blockEnd - blockStart : length;
      const response = await getObject(key, object, { offset: readOffset, length: readLength });
      const bytes = new Uint8Array(await response.arrayBuffer());
      if (bytes.length !== readLength) throw new Error("apk_storage_range_incomplete");
      if (!align) return bytes;
      cached = { key, identity: object.identity, offset: readOffset, data: bytes };
      return bytes.slice(offset - readOffset, offset - readOffset + length);
    },
    async hashObject(object, signal) {
      const response = await getObject(object.key, object);
      const digest = new crypto.DigestStream("SHA-256");
      const [result] = await Promise.all([digest.digest, response.body.pipeTo(digest, { signal })]);
      if (digest.bytesWritten !== BigInt(object.size)) throw new Error("apk_file_read_incomplete");
      return hex(new Uint8Array(result));
    },
    async readChecksum(key) {
      const { bucket, path } = target(key);
      const object = await bucket.get(path + ".sha256");
      if (!object) return null;
      if (object.size > 1024) {
        await object.body.cancel();
        throw new Error("apk_checksum_invalid");
      }
      return object.text();
    },
    async writeValidation(object, evidence) {
      const current = await this.statObject(object.key);
      if (!sameApkObject(object, current)) throw new Error("apk_object_changed");
      const { bucket, path } = target(object.key);
      await bucket.put(path + recordSuffix, "", { customMetadata: { validation: JSON.stringify(evidence) } });
    },
    validationCheckpoint(key) {
      const { bucket, path } = target(key);
      const checkpoint = path + ".validation-work";
      return {
        async read() {
          const data = await bucket.get(checkpoint);
          if (!data) return null;
          if (data.size > 256 * 1024) {
            await data.body.cancel();
            throw new Error("apk_validation_checkpoint_invalid");
          }
          try { return { data: await data.json(), etag: data.etag }; }
          catch { throw new Error("apk_validation_checkpoint_invalid"); }
        },
        async write(data, etag) {
          const result = await bucket.put(checkpoint, JSON.stringify(data), {
            onlyIf: etag ? { etagMatches: etag } : { etagDoesNotMatch: "*" },
          });
          return Boolean(result);
        },
        async clear() { await bucket.delete(checkpoint); },
      };
    },
    async beginUpload(expectedSize) {
      if (!staging) throw new Error("apk_upload_not_configured");
      // Lifecycle rules handle abandoned multipart uploads. This bounded sweep also
      // removes previously completed staging objects without slowing list refreshes.
      const page = await staging.list({ prefix: "uploads/", limit: 100 });
      const expired = page.objects.filter((object) => Date.now() - object.uploaded.getTime() > APK_UPLOAD_EXPIRY_MS);
      if (expired.length) await staging.delete(expired.map((object) => object.key));
      const key = "uploads/" + crypto.randomUUID() + "/" + APK_FILENAME;
      const upload = await staging.createMultipartUpload(key, {
        httpMetadata: { contentType: "application/vnd.android.package-archive" },
      });
      return btoa(JSON.stringify({ key, id: upload.uploadId, size: expectedSize })).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
    },
    async uploadPart(session, partNumber, bytes) {
      if (!staging) throw new Error("apk_upload_not_configured");
      const upload = decodeSession(session);
      const expected = Math.min(APK_UPLOAD_PART_BYTES, upload.size - (partNumber - 1) * APK_UPLOAD_PART_BYTES);
      if (expected < 1 || bytes.length !== expected) throw new Error("apk_upload_part_invalid");
      return (await staging.resumeMultipartUpload(upload.key, upload.id).uploadPart(partNumber, bytes)).etag;
    },
    async finishUpload(session, parts) {
      if (!staging) throw new Error("apk_upload_not_configured");
      const upload = decodeSession(session);
      if (parts.length !== Math.ceil(upload.size / APK_UPLOAD_PART_BYTES)) throw new Error("apk_upload_incomplete");
      const object = await staging.head(upload.key) || await staging.resumeMultipartUpload(upload.key, upload.id).complete(parts);
      if (object.size !== upload.size) {
        await staging.delete(upload.key);
        throw new Error("apk_upload_incomplete");
      }
    },
    stagingKey(session) { return stagePrefix + decodeSession(session).key; },
    async abortUpload(session) {
      if (!staging) return;
      const upload = decodeSession(session);
      try { await staging.resumeMultipartUpload(upload.key, upload.id).abort(); } catch { /* It may already be completed. */ }
      await this.deleteStaging(stagePrefix + upload.key);
    },
    async deleteStaging(key) {
      if (!key.startsWith(stagePrefix)) throw new Error("invalid_apk_upload_session");
      const { bucket, path } = target(key);
      await bucket.delete([path, path + ".validation-work"]);
    },
    async commitUpload(source, version, sha256, guard) {
      const response = await getObject(source.key, source);
      try { await guard(); } catch (error) {
        await response.body.cancel().catch(() => undefined);
        throw error;
      }
      const key = "v" + version + "/" + APK_FILENAME;
      const result = await objects.put(key, response.body, {
        onlyIf: { etagDoesNotMatch: "*" },
        httpMetadata: { contentType: "application/vnd.android.package-archive" },
        sha256,
      });
      if (!result) {
        await response.body.cancel().catch(() => undefined);
        throw new Error("apk_version_already_exists");
      }
      await objects.put(key + ".sha256", sha256 + "  " + APK_FILENAME + "\n", {
        httpMetadata: { contentType: "text/plain; charset=utf-8" },
      });
      return toObject(result);
    },
    async deleteObject(key) {
      await objects.delete([key, key + ".sha256", key + recordSuffix, key + ".validation-work"]);
    },
    async hasObject(key, expectedSize) {
      const object = await this.statObject(key);
      return Boolean(object && (expectedSize === undefined || object.size === expectedSize));
    },
  };
}

function hex(bytes: Uint8Array) {
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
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
    APK_STORAGES: apkStorage ? { r2: apkStorage } : {},
    R2_PUBLIC_BASE_URL: bindings.R2_PUBLIC_BASE_URL,
    APK_SIGNING_CERT_SHA256: bindings.APK_SIGNING_CERT_SHA256,
    APK_MAX_FILE_BYTES: bindings.APK_MAX_FILE_BYTES,
    DOWNLOAD_PROXY_CACHE: caches.default,
    runtimePlatform: "worker" as const,
  };
}
