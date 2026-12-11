import type { Env } from "../../../infrastructure/runtime/env.ts";
import type { ManagedApkStorageStatus, StoredApkObject } from "../../../infrastructure/storage/managed-apk.ts";
import { APK_MAX_UPLOAD_BYTES, APK_MIN_UPLOAD_BYTES, APK_UPLOAD_PART_BYTES } from "../../../infrastructure/storage/managed-apk.ts";
import {
  acquireManagedOperationLock, markAppUpdateWorkerSynchronized, publishManagedAppRelease,
  readAppUpdateRecord, releaseManagedOperationLock,
} from "../settings.repository.ts";
import { normalizePublicBaseUrl, resolveFinalDownloadUrl, versionedApkPath } from "../download-link.ts";
import { synchronizeDownloadSettingsWithWorker } from "../download-proxy-sync.application.ts";
import { hashApkFile, validateApk, type ApkValidationResult } from "./apk-validation.ts";

export { APK_UPLOAD_PART_BYTES };

export interface ManagedApkRecord extends ApkValidationResult {
  key: string;
  uploadedAt: string;
  validationStatus: "verified" | "unverified";
  validationMessage: string;
  isCurrent: boolean;
  downloadUrl: string;
}

export interface ManagedApkInventory {
  storage: ManagedApkStorageStatus;
  currentVersion: string;
  currentResourceKey: string;
  currentDistributionUrl: string;
  migrationStatus: string;
  files: ManagedApkRecord[];
}

export async function readManagedApkInventory(env: Env): Promise<ManagedApkInventory> {
  const record = await readAppUpdateRecord(env);
  if (!env.APK_STORAGE) {
    const backend = env.runtimePlatform === "worker" ? "r2" : "filesystem";
    return {
      storage: { backend, status: "unconfigured", uploadAvailable: false, fileCount: 0, usedBytes: 0,
        availableBytes: null, message: "apk_storage_not_configured" },
      currentVersion: record.resourceMode === "managed" ? record.latestAppVersion : "",
      currentResourceKey: record.managedResourceKey,
      currentDistributionUrl: "",
      migrationStatus: record.migrationStatus,
      files: [],
    };
  }
  let storage: ManagedApkStorageStatus;
  let objects: StoredApkObject[];
  try {
    [storage, objects] = await Promise.all([env.APK_STORAGE.getStatus(), env.APK_STORAGE.listObjects()]);
  } catch {
    return {
      storage: { backend: env.APK_STORAGE.backend, status: "unavailable", uploadAvailable: false,
        fileCount: 0, usedBytes: 0, availableBytes: null, message: "apk_storage_unavailable" },
      currentVersion: record.resourceMode === "managed" ? record.latestAppVersion : "",
      currentResourceKey: record.managedResourceKey,
      currentDistributionUrl: "",
      migrationStatus: record.migrationStatus,
      files: [],
    };
  }
  const files: ManagedApkRecord[] = [];
  for (const object of objects) {
    const match = /^v((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))\//.exec(object.key);
    if (!match) continue;
    let validation: ApkValidationResult | null = null;
    let validationMessage = "";
    try {
      validation = await validateApk(
        (offset, length) => env.APK_STORAGE!.readRange(object.key, offset, length),
        object.size,
        match[1],
        env.APK_SIGNING_CERT_SHA256 || "",
      );
    } catch (error) {
      validationMessage = error instanceof Error ? error.message : "apk_validation_failed";
      try {
        validation = {
          versionName: match[1], versionCode: 0, packageName: "", size: object.size,
          sha256: await hashApkFile((offset, length) => env.APK_STORAGE!.readRange(object.key, offset, length), object.size),
          signatureSha256: "",
        };
      } catch { /* Keep checksum unavailable if the object cannot be read. */ }
    }
    if (validation) {
      try {
        const checksum = await env.APK_STORAGE.readChecksum(object.key);
        if (!checksum) validationMessage ||= "apk_checksum_missing";
        else if (!checksumMatches(checksum, validation.sha256)) validationMessage ||= "apk_checksum_mismatch";
      } catch (error) {
        validationMessage ||= error instanceof Error ? error.message : "apk_checksum_invalid";
      }
    }
    files.push({
      key: object.key,
      versionName: validation?.versionName || match[1],
      versionCode: validation?.versionCode || 0,
      packageName: validation?.packageName || "",
      size: object.size,
      sha256: validation?.sha256 || "",
      signatureSha256: validation?.signatureSha256 || "",
      uploadedAt: object.uploadedAt,
      validationStatus: validation && !validationMessage ? "verified" : "unverified",
      validationMessage,
      isCurrent: record.resourceMode === "managed" && record.managedResourceKey === object.key,
      downloadUrl: distributionUrl(env, object.key),
    });
  }
  const currentResolution = await resolveFinalDownloadUrl(record, env);
  return {
    storage,
    currentVersion: record.resourceMode === "managed" ? record.latestAppVersion : "",
    currentResourceKey: record.managedResourceKey,
    currentDistributionUrl: currentResolution.url,
    migrationStatus: record.migrationStatus,
    files,
  };
}

export async function beginManagedApkUpload(env: Env, size: unknown) {
  if (!env.APK_STORAGE) throw new Error("apk_storage_not_configured");
  const expectedSize = Number(size);
  if (!Number.isSafeInteger(expectedSize) || expectedSize < APK_MIN_UPLOAD_BYTES || expectedSize > maxUploadBytes(env)) {
    throw new Error("apk_upload_size_invalid");
  }
  if (!env.APK_SIGNING_CERT_SHA256?.trim()) throw new Error("apk_signing_certificate_not_configured");
  const status = await env.APK_STORAGE.getStatus();
  if (status.status !== "connected") throw new Error("apk_storage_unavailable");
  if (!status.uploadAvailable) throw new Error("apk_upload_not_configured");
  if (status.availableBytes !== null && status.availableBytes < expectedSize) throw new Error("apk_storage_space_insufficient");
  const uploadSession = await env.APK_STORAGE.beginUpload(expectedSize);
  return { uploadSession, partSize: APK_UPLOAD_PART_BYTES, maxBytes: maxUploadBytes(env) };
}

export async function uploadManagedApkPart(env: Env, session: string, partNumber: number, bytes: Uint8Array) {
  if (!env.APK_STORAGE) throw new Error("apk_storage_not_configured");
  if (!session || session.length > 4096 || !Number.isSafeInteger(partNumber) || partNumber < 1 ||
      bytes.length < 1 || bytes.length > APK_UPLOAD_PART_BYTES) throw new Error("apk_upload_part_invalid");
  return { partNumber, etag: await env.APK_STORAGE.uploadPart(session, partNumber, bytes) };
}

export async function cancelManagedApkUpload(env: Env, session: string) {
  if (!env.APK_STORAGE) return;
  if (!session || session.length > 4096) throw new Error("invalid_apk_upload_session");
  await env.APK_STORAGE.abortUpload(session);
}

export async function finishManagedApkUpload(
  env: Env,
  session: string,
  parts: Array<{ partNumber: number; etag: string }>,
) {
  if (!env.APK_STORAGE) throw new Error("apk_storage_not_configured");
  if (!env.APK_SIGNING_CERT_SHA256?.trim()) throw new Error("apk_signing_certificate_not_configured");
  if (!Array.isArray(parts) || !parts.length || parts.length > Math.ceil(maxUploadBytes(env) / APK_UPLOAD_PART_BYTES) ||
      parts.some((part) => !Number.isSafeInteger(part.partNumber) || part.partNumber < 1 ||
        typeof part.etag !== "string" || part.etag.length > 512)) throw new Error("apk_upload_part_invalid");
  const staging = await env.APK_STORAGE.finishUpload(session, parts);
  const token = crypto.randomUUID();
  if (!await acquireManagedOperationLock(env, token)) {
    await env.APK_STORAGE.deleteStaging(staging.stagingKey).catch(() => undefined);
    throw new Error("app_update_operation_in_progress");
  }
  try {
    const validation = await validateApk(
      (offset, length) => env.APK_STORAGE!.readRange(staging.stagingKey, offset, length),
      staging.size,
      "",
      env.APK_SIGNING_CERT_SHA256,
    );
    const key = versionedApkPath(validation.versionName);
    const existing = (await env.APK_STORAGE.listObjects()).find((object) => object.key === key);
    if (existing) {
      const prior = await validateStoredApk(env, existing, validation.versionName);
      if (prior.sha256 === validation.sha256) {
        await env.APK_STORAGE.deleteStaging(staging.stagingKey);
        return { ...toManagedRecord(existing, prior, false, env), alreadyExists: true };
      }
      throw new Error("apk_version_content_conflict");
    }
    const checksum = await env.APK_STORAGE.readChecksum(staging.stagingKey).catch(() => null);
    if (checksum && !checksumMatches(checksum, validation.sha256)) throw new Error("apk_checksum_mismatch");
    await env.APK_STORAGE.commitUpload(staging.stagingKey, validation.versionName, staging.size, validation.sha256);
    const record: StoredApkObject = {
      key,
      size: staging.size,
      uploadedAt: new Date().toISOString(),
      etag: validation.sha256,
    };
    return { ...toManagedRecord(record, validation, false, env), alreadyExists: false };
  } catch (error) {
    await env.APK_STORAGE.deleteStaging(staging.stagingKey).catch(() => undefined);
    throw error;
  } finally {
    await releaseManagedOperationLock(env, token);
  }
}

export async function deleteManagedApk(env: Env, version: string) {
  if (!env.APK_STORAGE) throw new Error("apk_storage_not_configured");
  if (!isSemver(version)) throw new Error("invalid_latest_app_version");
  const token = crypto.randomUUID();
  if (!await acquireManagedOperationLock(env, token)) throw new Error("app_update_operation_in_progress");
  try {
    const current = await readAppUpdateRecord(env);
    const key = versionedApkPath(version);
    if (current.resourceMode === "managed" && current.managedResourceKey === key) {
      throw new Error("apk_current_release_cannot_be_deleted");
    }
    if (!await env.APK_STORAGE.hasObject(key)) throw new Error("apk_not_found");
    await env.APK_STORAGE.deleteObject(key);
  } finally {
    await releaseManagedOperationLock(env, token);
  }
}

export async function publishManagedApk(env: Env, version: string, rollbackConfirmed: boolean) {
  if (!env.APK_STORAGE) throw new Error("apk_storage_not_configured");
  if (!isSemver(version)) throw new Error("invalid_latest_app_version");
  const token = crypto.randomUUID();
  if (!await acquireManagedOperationLock(env, token)) throw new Error("app_update_operation_in_progress");
  let proxySyncKey = "";
  let previous: Awaited<ReturnType<typeof readAppUpdateRecord>> | null = null;
  try {
    previous = await readAppUpdateRecord(env);
    const key = versionedApkPath(version);
    const object = (await env.APK_STORAGE.listObjects()).find((item) => item.key === key);
    if (!object || !await env.APK_STORAGE.hasObject(key, object.size)) throw new Error("apk_not_found");
    const validation = await validateStoredApk(env, object, version);
    const cmp = previous.latestAppVersion ? compareSemver(version, previous.latestAppVersion) : 1;
    if (cmp < 0 && !rollbackConfirmed) throw new Error("version_rollback_confirmation_required");
    const next = {
      latestAppVersion: version,
      resourceMode: "managed" as const,
      remoteSourceUrl: "",
      cdnEnabled: false,
      managedResourceKey: key,
      managedSha256: validation.sha256,
      migrationStatus: "",
      migrationFallbackUrl: "",
      migrationLegacyJson: "",
      cdnProxySyncKey: "",
    };
    const distribution = await resolveFinalDownloadUrl(next, env);
    if (distribution.status !== "ready" || !distribution.url) throw new Error(distribution.status);
    if (env.runtimePlatform === "linux" &&
        (previous.cdnEnabled || Boolean(previous.cdnProxySyncKey))) {
      proxySyncKey = await synchronizeDownloadSettingsWithWorker(env, next, previous.cdnProxySyncKey || "");
    }
    await publishManagedAppRelease(env, version, key, validation.sha256, token, proxySyncKey);
    if (proxySyncKey) await markAppUpdateWorkerSynchronized(env, proxySyncKey);
    return { ...toManagedRecord(object, validation, true, env), distributionUrl: distribution.url };
  } catch (error) {
    if (proxySyncKey && previous) {
      try {
        const restoreKey = await synchronizeDownloadSettingsWithWorker(env, previous, proxySyncKey);
        await markAppUpdateWorkerSynchronized(env, restoreKey);
      } catch { /* The current Linux update remains unpublished until an administrator retries sync. */ }
    }
    throw error;
  } finally {
    await releaseManagedOperationLock(env, token);
  }
}

async function validateStoredApk(env: Env, object: StoredApkObject, expectedVersion: string) {
  if (!env.APK_STORAGE) throw new Error("apk_storage_not_configured");
  if (!env.APK_SIGNING_CERT_SHA256?.trim()) throw new Error("apk_signing_certificate_not_configured");
  const validation = await validateApk(
    (offset, length) => env.APK_STORAGE!.readRange(object.key, offset, length),
    object.size,
    expectedVersion,
    env.APK_SIGNING_CERT_SHA256,
  );
  const checksum = await env.APK_STORAGE.readChecksum(object.key);
  if (!checksum) throw new Error("apk_checksum_missing");
  if (!checksumMatches(checksum, validation.sha256)) throw new Error("apk_checksum_mismatch");
  return validation;
}

function checksumMatches(value: string, expected: string) {
  const match = /^([a-fA-F0-9]{64})(?:\s+\*?[^\r\n]+)?\s*$/.exec(value);
  return Boolean(match && match[1].toLowerCase() === expected);
}

function toManagedRecord(object: StoredApkObject, validation: ApkValidationResult, current: boolean, env: Env): ManagedApkRecord {
  return {
    ...validation,
    key: object.key,
    uploadedAt: object.uploadedAt,
    validationStatus: "verified",
    validationMessage: "",
    isCurrent: current,
    downloadUrl: distributionUrl(env, object.key),
  };
}

function distributionUrl(env: Env, key: string) {
  const base = env.APK_STORAGE?.backend === "r2" ? env.R2_PUBLIC_BASE_URL : env.APK_PUBLIC_BASE_URL;
  const normalized = normalizePublicBaseUrl(base || "");
  return normalized ? `${normalized}/${key}` : "";
}

function maxUploadBytes(env: Env) {
  const configured = Number(env.APK_MAX_FILE_BYTES);
  return Number.isSafeInteger(configured) && configured >= APK_MIN_UPLOAD_BYTES
    ? Math.min(configured, APK_MAX_UPLOAD_BYTES)
    : APK_MAX_UPLOAD_BYTES;
}

function isSemver(version: string) { return /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.test(version); }

function compareSemver(left: string, right: string) {
  const a = left.split(".").map(BigInt);
  const b = right.split(".").map(BigInt);
  for (let index = 0; index < 3; index += 1) if (a[index] !== b[index]) return a[index] > b[index] ? 1 : -1;
  return 0;
}
