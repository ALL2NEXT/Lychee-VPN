import { createHash, randomUUID } from "node:crypto";
import {
  AbortMultipartUploadCommand,
  CompleteMultipartUploadCommand,
  CreateMultipartUploadCommand,
  DeleteObjectCommand,
  GetObjectCommand,
  HeadBucketCommand,
  HeadObjectCommand,
  ListMultipartUploadsCommand,
  ListObjectsV2Command,
  PutObjectCommand,
  S3Client,
  UploadPartCommand,
} from "@aws-sdk/client-s3";
import type { ListObjectsV2CommandOutput } from "@aws-sdk/client-s3";
import type { ManagedApkStorage, ManagedApkStorageStatus, StoredApkObject } from "../../infrastructure/storage/managed-apk.ts";
import {
  APK_MAX_UPLOAD_BYTES, APK_MIN_UPLOAD_BYTES, APK_UPLOAD_EXPIRY_MS, APK_UPLOAD_PART_BYTES, APK_VALIDATION_RECORD_LIMIT,
  readValidationEvidence, sameApkObject, validApkRange,
} from "../../infrastructure/storage/managed-apk.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";

interface R2S3Configuration {
  accountId: string;
  bucket: string;
  stagingBucket?: string;
  accessKeyId: string;
  secretAccessKey: string;
}

const CHECKPOINT_LIMIT = 256 * 1024;
const RECORD_SUFFIX = ".validation";
const STAGE_PREFIX = "apk-stage:";

export function createLinuxR2ApkStorage(configuration: R2S3Configuration, clientOverride?: S3Client): ManagedApkStorage {
  const client = clientOverride || new S3Client({
    region: "auto",
    endpoint: `https://${configuration.accountId}.r2.cloudflarestorage.com`,
    forcePathStyle: true,
    credentials: { accessKeyId: configuration.accessKeyId, secretAccessKey: configuration.secretAccessKey },
    maxAttempts: 2,
  });

  type Session = { backend: "r2"; key: string; uploadId: string; size: number };
  function encodeSession(session: Session) {
    return Buffer.from(JSON.stringify(session)).toString("base64url");
  }
  function decodeSession(raw: string): Session {
    try {
      const parsed = JSON.parse(Buffer.from(raw, "base64url").toString("utf8")) as Partial<Session>;
      if (parsed.backend !== "r2" || typeof parsed.key !== "string" ||
          !/^uploads\/[0-9a-f-]{36}\/lychee-vpn\.apk$/.test(parsed.key) ||
          typeof parsed.uploadId !== "string" || parsed.uploadId.length < 8 || parsed.uploadId.length > 512 ||
          !Number.isSafeInteger(parsed.size) || parsed.size! < APK_MIN_UPLOAD_BYTES || parsed.size! > APK_MAX_UPLOAD_BYTES) {
        throw new Error();
      }
      return parsed as Session;
    } catch { throw new Error("invalid_apk_upload_session"); }
  }
  function objectKey(key: string) {
    if (!/^v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\/lychee-vpn\.apk(?:\.(?:sha256|validation|validation-work))?$/.test(key)) {
      throw new Error("invalid_apk_object_key");
    }
    return key;
  }
  function target(key: string) {
    if (key.startsWith(STAGE_PREFIX)) {
      if (!configuration.stagingBucket) throw new Error("apk_upload_not_configured");
      const stagingKey = key.slice(STAGE_PREFIX.length);
      if (!/^uploads\/[0-9a-f-]{36}\/lychee-vpn\.apk(?:\.validation-work)?$/.test(stagingKey)) {
        throw new Error("invalid_apk_upload_session");
      }
      return { bucket: configuration.stagingBucket, key: stagingKey };
    }
    return { bucket: configuration.bucket, key: objectKey(key) };
  }
  async function head(bucket: string, key: string) {
    try { return await client.send(new HeadObjectCommand({ Bucket: bucket, Key: key })); }
    catch (error) {
      if (isMissing(error)) return null;
      throw error;
    }
  }
  function toObject(key: string, metadata: { ContentLength?: number; LastModified?: Date; ETag?: string }): StoredApkObject {
    const size = metadata.ContentLength;
    if (!Number.isSafeInteger(size) || size === undefined || !metadata.LastModified || !metadata.ETag) {
      throw new Error("apk_storage_object_metadata_invalid");
    }
    const etag = metadata.ETag;
    const uploadedAt = metadata.LastModified.toISOString();
    const identity = `r2-s3-v1:${etag}:${size}:${uploadedAt}`;
    return { backend: "r2", identityScheme: "r2-s3-v1", key, size,
      uploadedAt, etag, identity };
  }
  async function getObject(key: string, expected: StoredApkObject, range?: { start: number; end: number }) {
    const targetInfo = target(key);
    try {
      const response = await client.send(new GetObjectCommand({
        Bucket: targetInfo.bucket,
        Key: targetInfo.key,
        IfMatch: expected.etag,
        ...(range ? { Range: `bytes=${range.start}-${range.end}` } : {}),
      }));
      const ranged = Boolean(range);
      const changed = response.ETag !== expected.etag ||
        Boolean(response.LastModified && response.LastModified.toISOString() !== expected.uploadedAt) ||
        (!ranged && response.ContentLength !== expected.size);
      if (changed) {
        await cancelBody(response.Body);
        throw new Error("apk_object_changed");
      }
      return response;
    } catch (error) {
      if (isPreconditionFailed(error)) throw new Error("apk_object_changed");
      throw error;
    }
  }
  async function remove(bucket: string, key: string) {
    await client.send(new DeleteObjectCommand({ Bucket: bucket, Key: key }));
  }
  async function listValidationPage(bucket: string, prefix: string) {
    const result: StoredApkObject[] = [];
    let continuationToken: string | undefined;
    do {
      const page: ListObjectsV2CommandOutput = await client.send(new ListObjectsV2Command({
        Bucket: bucket, Prefix: prefix, MaxKeys: 1000, ...(continuationToken ? { ContinuationToken: continuationToken } : {}),
      }));
      for (const item of page.Contents || []) {
        const key = item.Key || "";
        if (!/^v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\/lychee-vpn\.apk$/.test(key)) continue;
        result.push(toObject(key, { ContentLength: item.Size, LastModified: item.LastModified, ETag: item.ETag }));
      }
      continuationToken = page.IsTruncated ? page.NextContinuationToken : undefined;
    } while (continuationToken);
    return result;
  }
  async function validationFromHead(key: string) {
    const targetInfo = target(key + RECORD_SUFFIX);
    const record = await head(targetInfo.bucket, targetInfo.key);
    return readValidationEvidence(record?.Metadata?.validation);
  }

  const storage: ManagedApkStorage = {
    backend: "r2",
    async getStatus(): Promise<ManagedApkStorageStatus> {
      try {
        await client.send(new HeadBucketCommand({ Bucket: configuration.bucket }));
        if (configuration.stagingBucket) {
          await client.send(new HeadBucketCommand({ Bucket: configuration.stagingBucket }));
          return { backend: "r2", status: "connected", uploadAvailable: true, availableBytes: null, message: "" };
        }
        return { backend: "r2", status: "connected", uploadAvailable: false, availableBytes: null,
          message: "apk_staging_bucket_not_configured" };
      } catch {
        return { backend: "r2", status: "unavailable", uploadAvailable: false, availableBytes: null,
          message: "apk_r2_s3_unavailable" };
      }
    },
    async listObjects() {
      const objects = await listValidationPage(configuration.bucket, "v");
      return Promise.all(objects.map(async (object) => ({ ...object, validation: await validationFromHead(object.key) })));
    },
    async statObject(key, withValidation = false) {
      const targetInfo = target(key);
      const [metadata, validation] = await Promise.all([
        head(targetInfo.bucket, targetInfo.key),
        withValidation ? validationFromHead(key) : Promise.resolve(undefined),
      ]);
      return metadata ? { ...toObject(key, metadata), validation } : null;
    },
    async readRange(key, offset, length, expected, exact = false) {
      if (!validApkRange(offset, length)) throw new Error("apk_storage_range_invalid");
      const object = expected || await storage.statObject(key);
      if (!object) throw new Error("apk_object_not_found");
      if (offset + length > object.size) throw new Error("apk_storage_range_invalid");
      if (length === 0) return new Uint8Array(0);
      const chunkSize = APK_UPLOAD_PART_BYTES;
      const alignedStart = Math.floor(offset / chunkSize) * chunkSize;
      const alignedEnd = Math.min(alignedStart + chunkSize, object.size) - 1;
      const useAlignedRead = !exact && offset + length - 1 <= alignedEnd;
      const start = useAlignedRead ? alignedStart : offset;
      const end = useAlignedRead ? alignedEnd : offset + length - 1;
      const response = await getObject(key, object, { start, end });
      const bytes = await response.Body!.transformToByteArray();
      if (bytes.length !== end - start + 1) throw new Error("apk_storage_range_incomplete");
      return useAlignedRead ? bytes.subarray(offset - start, offset - start + length) : bytes;
    },
    async hashObject(object, signal) {
      const response = await getObject(object.key, object);
      if (!response.Body) throw new Error("apk_file_read_incomplete");
      const hash = createHash("sha256");
      let size = 0;
      try {
        for await (const chunk of response.Body as AsyncIterable<Uint8Array>) {
          signal?.throwIfAborted();
          hash.update(chunk);
          size += chunk.byteLength;
        }
      } catch (error) {
        await cancelBody(response.Body);
        throw error;
      }
      const current = await storage.statObject(object.key);
      if (size !== object.size || !sameApkObject(object, current)) throw new Error("apk_object_changed");
      return hash.digest("hex");
    },
    async readChecksum(key) {
      const targetInfo = target(key + ".sha256");
      const metadata = await head(targetInfo.bucket, targetInfo.key);
      if (!metadata) return null;
      if (!Number.isSafeInteger(metadata.ContentLength) || metadata.ContentLength! > 1024) throw new Error("apk_checksum_invalid");
      const object = await client.send(new GetObjectCommand({ Bucket: targetInfo.bucket, Key: targetInfo.key, IfMatch: metadata.ETag }));
      return new TextDecoder().decode(await object.Body!.transformToByteArray());
    },
    async writeValidation(object, evidence) {
      const current = await storage.statObject(object.key);
      if (!sameApkObject(object, current)) throw new Error("apk_object_changed");
      await client.send(new PutObjectCommand({
        Bucket: configuration.bucket, Key: object.key + RECORD_SUFFIX, Body: new Uint8Array(0), ContentLength: 0,
        Metadata: { validation: JSON.stringify(evidence) }, ContentType: "application/octet-stream",
      }));
    },
    validationCheckpoint(key) {
      const checkpointTarget = target(key + ".validation-work");
      return {
        async read() {
          const metadata = await head(checkpointTarget.bucket, checkpointTarget.key);
          if (!metadata) return null;
          if (!Number.isSafeInteger(metadata.ContentLength) || metadata.ContentLength! > CHECKPOINT_LIMIT || !metadata.ETag) {
            await remove(checkpointTarget.bucket, checkpointTarget.key);
            throw new Error("apk_validation_checkpoint_invalid");
          }
          const result = await client.send(new GetObjectCommand({
            Bucket: checkpointTarget.bucket, Key: checkpointTarget.key, IfMatch: metadata.ETag,
          }));
          try { return { data: JSON.parse(new TextDecoder().decode(await result.Body!.transformToByteArray())), etag: metadata.ETag }; }
          catch { throw new Error("apk_validation_checkpoint_invalid"); }
        },
        async write(data, etag) {
          try {
            await client.send(new PutObjectCommand({
              Bucket: checkpointTarget.bucket, Key: checkpointTarget.key, Body: JSON.stringify(data),
              ContentType: "application/json", ...(etag ? { IfMatch: etag } : { IfNoneMatch: "*" }),
            }));
            return true;
          } catch (error) {
            if (isPreconditionFailed(error)) return false;
            throw error;
          }
        },
        async clear() { await remove(checkpointTarget.bucket, checkpointTarget.key); },
      };
    },
    async beginUpload(expectedSize) {
      if (!configuration.stagingBucket) throw new Error("apk_upload_not_configured");
      if (!Number.isSafeInteger(expectedSize) || expectedSize < APK_MIN_UPLOAD_BYTES || expectedSize > APK_MAX_UPLOAD_BYTES) {
        throw new Error("apk_upload_size_invalid");
      }
      await removeExpiredStages();
      const key = `uploads/${randomUUID()}/${APK_FILENAME}`;
      const result = await client.send(new CreateMultipartUploadCommand({
        Bucket: configuration.stagingBucket, Key: key, ContentType: "application/vnd.android.package-archive",
      }));
      if (!result.UploadId) throw new Error("apk_upload_not_configured");
      return encodeSession({ backend: "r2", key, uploadId: result.UploadId, size: expectedSize });
    },
    async uploadPart(session, partNumber, bytes) {
      const upload = decodeSession(session);
      const expectedBytes = Math.min(APK_UPLOAD_PART_BYTES, upload.size - (partNumber - 1) * APK_UPLOAD_PART_BYTES);
      if (!Number.isSafeInteger(partNumber) || partNumber < 1 || expectedBytes < 1 || bytes.length !== expectedBytes) {
        throw new Error("apk_upload_part_invalid");
      }
      const result = await client.send(new UploadPartCommand({
        Bucket: configuration.stagingBucket, Key: upload.key, UploadId: upload.uploadId, PartNumber: partNumber, Body: bytes,
      }));
      if (!result.ETag) throw new Error("apk_upload_part_invalid");
      return result.ETag;
    },
    async finishUpload(session, parts) {
      const stagingBucket = configuration.stagingBucket;
      if (!stagingBucket) throw new Error("apk_upload_not_configured");
      const upload = decodeSession(session);
      if (parts.length !== Math.ceil(upload.size / APK_UPLOAD_PART_BYTES) || parts.some((part, index) =>
          part.partNumber !== index + 1 || !part.etag)) throw new Error("apk_upload_incomplete");
      try {
        await client.send(new CompleteMultipartUploadCommand({
          Bucket: stagingBucket,
          Key: upload.key,
          UploadId: upload.uploadId,
          MultipartUpload: { Parts: parts.map((part) => ({ PartNumber: part.partNumber, ETag: part.etag })) },
        }));
      } catch (error) {
        if (isMissingUpload(error)) throw new Error("apk_upload_session_expired");
        throw error;
      }
      const object = await head(stagingBucket, upload.key);
      if (!object || object.ContentLength !== upload.size) {
        await remove(stagingBucket, upload.key);
        throw new Error("apk_upload_incomplete");
      }
    },
    stagingKey(session) { return STAGE_PREFIX + decodeSession(session).key; },
    async abortUpload(session) {
      const stagingBucket = configuration.stagingBucket;
      if (!stagingBucket) throw new Error("apk_upload_not_configured");
      const upload = decodeSession(session);
      await client.send(new AbortMultipartUploadCommand({
        Bucket: stagingBucket, Key: upload.key, UploadId: upload.uploadId,
      })).catch(() => undefined);
      await this.deleteStaging(STAGE_PREFIX + upload.key);
    },
    async deleteStaging(stagingKey) {
      const targetInfo = target(stagingKey);
      await Promise.all([
        remove(targetInfo.bucket, targetInfo.key),
        remove(targetInfo.bucket, targetInfo.key + ".validation-work"),
      ]);
    },
    async commitUpload(object, version, sha256, guard) {
      const source = await getObject(object.key, object);
      if (!source.Body) throw new Error("apk_file_read_incomplete");
      try {
        await guard();
        await client.send(new PutObjectCommand({
          Bucket: configuration.bucket,
          Key: `v${version}/${APK_FILENAME}`,
          Body: source.Body as never,
          ContentLength: object.size,
          ContentType: "application/vnd.android.package-archive",
          IfNoneMatch: "*",
        }));
      } catch (error) {
        await cancelBody(source.Body);
        if (isPreconditionFailed(error)) throw new Error("apk_version_already_exists");
        throw error;
      }
      const key = `v${version}/${APK_FILENAME}`;
      await client.send(new PutObjectCommand({
        Bucket: configuration.bucket, Key: key + ".sha256", Body: `${sha256}  ${APK_FILENAME}\n`,
        ContentType: "text/plain; charset=utf-8",
      }));
      const committed = await storage.statObject(key);
      if (!committed || committed.size !== object.size) throw new Error("apk_upload_commit_failed");
      return committed;
    },
    async deleteObject(key) {
      objectKey(key);
      await Promise.all([key, key + ".sha256", key + RECORD_SUFFIX, key + ".validation-work"]
        .map((object) => remove(configuration.bucket, object)));
    },
    async hasObject(key, expectedSize) {
      const object = await storage.statObject(key);
      return Boolean(object && (expectedSize === undefined || object.size === expectedSize));
    },
  };

  async function removeExpiredStages() {
    const stagingBucket = configuration.stagingBucket;
    if (!stagingBucket) return;
    let uploadMarker: string | undefined;
    let continuationToken: string | undefined;
    const expired: string[] = [];
    do {
      const page = await client.send(new ListMultipartUploadsCommand({
        Bucket: stagingBucket, Prefix: "uploads/", MaxUploads: 1000,
        ...(uploadMarker ? { KeyMarker: uploadMarker } : {}),
        ...(continuationToken ? { UploadIdMarker: continuationToken } : {}),
      }));
      for (const upload of page.Uploads || []) {
        if (upload.Key && upload.UploadId && upload.Initiated && Date.now() - upload.Initiated.getTime() > APK_UPLOAD_EXPIRY_MS) {
          await client.send(new AbortMultipartUploadCommand({
            Bucket: stagingBucket, Key: upload.Key, UploadId: upload.UploadId,
          })).catch(() => undefined);
        }
      }
      uploadMarker = page.IsTruncated ? page.NextKeyMarker : undefined;
      continuationToken = page.IsTruncated ? page.NextUploadIdMarker : undefined;
    } while (uploadMarker);
    continuationToken = undefined;
    do {
      const page: ListObjectsV2CommandOutput = await client.send(new ListObjectsV2Command({
        Bucket: stagingBucket, Prefix: "uploads/", MaxKeys: 100,
        ...(continuationToken ? { ContinuationToken: continuationToken } : {}),
      }));
      for (const object of page.Contents || []) {
        if (object.Key && object.LastModified && Date.now() - object.LastModified.getTime() > APK_UPLOAD_EXPIRY_MS) {
          expired.push(object.Key);
        }
      }
      continuationToken = page.IsTruncated ? page.NextContinuationToken : undefined;
    } while (continuationToken && expired.length < 1000);
    await Promise.all(expired.map((key) => remove(stagingBucket, key)));
  }
  return storage;
}

function isMissing(error: unknown) {
  const value = error as { name?: string; $metadata?: { httpStatusCode?: number } };
  return value?.name === "NotFound" || value?.name === "NoSuchKey" || value?.$metadata?.httpStatusCode === 404;
}

function isPreconditionFailed(error: unknown) {
  const value = error as { name?: string; $metadata?: { httpStatusCode?: number } };
  return value?.name === "PreconditionFailed" || value?.$metadata?.httpStatusCode === 412;
}

function isMissingUpload(error: unknown) {
  const value = error as { name?: string; $metadata?: { httpStatusCode?: number } };
  return value?.name === "NoSuchUpload" || value?.name === "NotFound" || value?.$metadata?.httpStatusCode === 404;
}

async function cancelBody(body: unknown) {
  const stream = body as { cancel?: (reason?: unknown) => Promise<unknown>; destroy?: (error?: Error) => void } | null;
  if (typeof stream?.cancel === "function") await stream.cancel().catch(() => undefined);
  else if (typeof stream?.destroy === "function") stream.destroy();
}
