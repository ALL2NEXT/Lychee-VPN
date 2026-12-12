import type { Env } from "../../../infrastructure/runtime/env.ts";
import {
  APK_MAX_UPLOAD_BYTES, APK_MIN_UPLOAD_BYTES, APK_UPLOAD_PART_BYTES, sameApkObject,
  type ApkValidationResult, type ManagedApkStorage, type ManagedApkStorageStatus, type StoredApkObject,
} from "../../../infrastructure/storage/managed-apk.ts";
import {
  acquireManagedOperationLock, publishAppRelease, readAppUpdateRecord, releaseManagedOperationLock,
  renewManagedOperationLock,
} from "../settings.repository.ts";
import { describeAppUpdatePublication, normalizePublicBaseUrl, resolveSourceUrl, versionedApkPath } from "../download-link.ts";
import { prepareDownloadProxySync, recoverDownloadProxySync } from "../download-proxy-sync.application.ts";
import { normalizeLatestAppVersion } from "../settings.domain.ts";
import type { DistributionStrategy, ManagedStorageSource } from "../settings.types.ts";
import {
  advanceApkValidation, configuredCertificate, currentEvidence, evidenceFor, priorPublicationBinding,
  publicationBindingForObject,
} from "./apk-verification.ts";

export { APK_UPLOAD_PART_BYTES };

interface ManagedApkRecord extends ApkValidationResult {
  resourceSource: ManagedStorageSource;
  key: string;
  uploadedAt: string;
  validationStatus: "verified" | "unverified" | "failed";
  validationMessage: string;
  isCurrent: boolean;
  downloadUrl: string;
  publicationIssue?: string;
}

export async function readManagedApkInventory(env: Env, source: ManagedStorageSource) {
  const record = await readAppUpdateRecord(env);
  const certificate = configuredCertificate(env.APK_SIGNING_CERT_SHA256);
  const storage = storageFor(env, source);
  let status: ManagedApkStorageStatus = {
    backend: source,
    status: "unconfigured",
    availableBytes: null,
    uploadAvailable: false,
    message: source === "local_file" && env.runtimePlatform === "worker"
      ? "apk_local_file_not_supported" : source === "r2" && env.runtimePlatform === "linux"
        ? "apk_r2_s3_not_configured" : "apk_storage_not_configured",
  };
  let objects: StoredApkObject[] = [];
  if (storage) {
    try {
      [status, objects] = await Promise.all([storage.getStatus(), storage.listObjects()]);
    } catch {
      status = { backend: source, status: "unavailable", availableBytes: null,
        uploadAvailable: false, message: "apk_storage_unavailable" };
    }
  }
  const connected = status.status === "connected";
  const validationAvailable = connected && Boolean(certificate);
  const sourcePublicUrl = publicStorageUrl(env, source);
  const publishAvailable = validationAvailable && Boolean(sourcePublicUrl);
  const message = status.message || (!certificate ? "apk_signing_certificate_not_configured"
    : !sourcePublicUrl ? "managed_public_url_not_configured" : "");
  const currentKey = record.resourceSource === source ? record.managedResourceKey : "";
  const publishedObject = connected ? objects.find((object) => currentKey === object.key) || null : undefined;
  const publication = await describeAppUpdatePublication(record, env,
    record.resourceSource === source ? publishedObject : undefined);
  return {
    resourceSource: source,
    storage: {
      ...status,
      uploadAvailable: status.uploadAvailable && validationAvailable,
      validationAvailable,
      publishAvailable,
      message,
      fileCount: connected ? objects.length : null,
      usedBytes: connected ? objects.reduce((total, object) => total + object.size, 0) : null,
    },
    currentVersion: currentKey ? record.latestAppVersion : "",
    publication,
    files: connected ? objects.map((object) => {
      const file = toManagedRecord(env, source, object, currentKey, certificate);
      return file.isCurrent && publication.cdnProxyStatus !== "ready"
        ? { ...file, downloadUrl: "", publicationIssue: publication.cdnProxyStatus }
        : file;
    }) : [],
  };
}

export async function beginManagedApkUpload(env: Env, source: ManagedStorageSource, size: unknown) {
  const storage = requireStorage(env, source);
  const expectedSize = Number(size);
  if (!Number.isSafeInteger(expectedSize) || expectedSize < APK_MIN_UPLOAD_BYTES || expectedSize > maxUploadBytes(env)) {
    throw new Error("apk_upload_size_invalid");
  }
  requireCertificate(env);
  const status = await storage.getStatus();
  if (status.status !== "connected") throw new Error("apk_storage_unavailable");
  if (!status.uploadAvailable) throw new Error("apk_upload_not_configured");
  if (status.availableBytes !== null && status.availableBytes < expectedSize) throw new Error("apk_storage_space_insufficient");
  const uploadSession = bindSession(source, await storage.beginUpload(expectedSize));
  return { uploadSession, partSize: APK_UPLOAD_PART_BYTES, maxBytes: maxUploadBytes(env) };
}

export async function uploadManagedApkPart(
  env: Env, source: ManagedStorageSource, session: string, partNumber: number, bytes: Uint8Array,
) {
  const storage = requireStorage(env, source);
  const rawSession = unbindSession(source, session);
  if (!Number.isSafeInteger(partNumber) || partNumber < 1 ||
      bytes.length < 1 || bytes.length > APK_UPLOAD_PART_BYTES) throw new Error("apk_upload_part_invalid");
  return { partNumber, etag: await storage.uploadPart(rawSession, partNumber, bytes) };
}

export async function cancelManagedApkUpload(env: Env, source: ManagedStorageSource, session: string) {
  const storage = requireStorage(env, source);
  await storage.abortUpload(unbindSession(source, session));
}

export async function finishManagedApkUpload(
  env: Env, source: ManagedStorageSource, session: string, parts: Array<{ partNumber: number; etag: string }>,
) {
  const storage = requireStorage(env, source);
  requireCertificate(env);
  const rawSession = unbindSession(source, session);
  if (!Array.isArray(parts) || !parts.length || parts.length > Math.ceil(maxUploadBytes(env) / APK_UPLOAD_PART_BYTES) ||
      parts.some((part, index) => !part || part.partNumber !== index + 1 ||
        typeof part.etag !== "string" || !part.etag || part.etag.length > 512)) throw new Error("apk_upload_part_invalid");
  await storage.finishUpload(rawSession, parts);
  return { ok: true };
}

export async function verifyManagedApkUpload(env: Env, source: ManagedStorageSource, session: string, signal?: AbortSignal) {
  const storage = requireStorage(env, source);
  const certificate = requireCertificate(env);
  const rawSession = unbindSession(source, session);
  const stagingKey = storage.stagingKey(rawSession);
  const object = await storage.statObject(stagingKey);
  if (!object) throw new Error("apk_upload_session_expired");

  try {
    const advanced = await advanceApkValidation(storage, object, "", certificate, signal);
    if (!advanced.result) return { pending: true, progress: advanced.progress };
    const validation = advanced.result;
    const result = await withOperationLock(env, async (token) => {
      signal?.throwIfAborted();
      const key = versionedApkPath(validation.versionName);
      const existing = await storage.statObject(key, true);
      const current = await readAppUpdateRecord(env);
      const currentKey = current.resourceSource === source ? current.managedResourceKey : "";
      if (existing) {
        const prior = currentEvidence(existing, certificate, validation.versionName)?.result;
        if (!prior) throw new Error("apk_validation_required");
        if (prior.sha256 !== validation.sha256) throw new Error("apk_version_content_conflict");
        return { ...toManagedRecord(env, source, existing, currentKey, certificate), alreadyExists: true };
      }
      const stored = await storage.commitUpload(object, validation.versionName, validation.sha256, async () => {
        await renewManagedOperationLock(env, token);
        signal?.throwIfAborted();
      });
      await renewManagedOperationLock(env, token);
      const publication = currentKey === stored.key
        ? { identity: "", sha256: current.managedSha256 }
        : undefined;
      const evidence = evidenceFor(stored, certificate, validation, undefined, publication);
      await storage.writeValidation(stored, evidence);
      return { ...toManagedRecord(env, source, { ...stored, validation: evidence }, currentKey, certificate), alreadyExists: false };
    });
    await storage.deleteStaging(stagingKey).catch(() => undefined);
    return { ...result, progress: advanced.progress };
  } catch (error) {
    if (error instanceof Error && /^apk_(?:zip|manifest|signature|signing_certificate_mismatch|package|version|checksum|file_size|validation_worker_limit|version_content_conflict|version_already_exists)/.test(error.message)) {
      await storage.deleteStaging(stagingKey).catch(() => undefined);
    }
    throw error;
  }
}

export async function verifyManagedApk(env: Env, source: ManagedStorageSource, version: string, signal?: AbortSignal) {
  const storage = requireStorage(env, source);
  const certificate = requireCertificate(env);
  requireVersion(version);
  const key = versionedApkPath(version);
  const object = await storage.statObject(key, true);
  if (!object) throw new Error("apk_not_found");
  if (currentEvidence(object, certificate, version)?.result) return { ok: true };

  let advanced: Awaited<ReturnType<typeof advanceApkValidation>>;
  try {
    advanced = await advanceApkValidation(storage, object, version, certificate, signal);
    if (!advanced.result) return { pending: true, progress: advanced.progress };
    const checksum = await storage.readChecksum(key);
    if (checksum && !checksumMatches(checksum, advanced.result.sha256)) throw new Error("apk_checksum_mismatch");
  } catch (error) {
    const code = error instanceof Error ? error.message : "";
    if (code === "apk_validation_checkpoint_invalid") {
      await storage.validationCheckpoint?.(key).clear().catch(() => undefined);
    } else if (/^apk_(?:zip|manifest|signature|signing_certificate_mismatch|package|version|checksum|file_size|validation_worker_limit)/.test(code)) {
      const record = await readAppUpdateRecord(env);
      const publication = record.resourceSource === source && record.managedResourceKey === key
        ? priorPublicationBinding(object, record.managedSha256) : undefined;
      await storeEvidence(env, storage, object, evidenceFor(object, certificate, undefined, code, publication), signal);
    }
    throw error;
  }
  const record = await readAppUpdateRecord(env);
  const publication = record.resourceSource === source && record.managedResourceKey === key
    ? priorPublicationBinding(object, record.managedSha256) : undefined;
  await storeEvidence(env, storage, object, evidenceFor(object, certificate, advanced.result, undefined, publication), signal);
  return { ok: true, progress: advanced.progress };
}

async function storeEvidence(
  env: Env, storage: ManagedApkStorage, object: StoredApkObject, evidence: ReturnType<typeof evidenceFor>, signal?: AbortSignal,
) {
  await withOperationLock(env, async (token) => {
    signal?.throwIfAborted();
    await renewManagedOperationLock(env, token);
    await storage.writeValidation(object, evidence);
    await storage.validationCheckpoint?.(object.key).clear().catch(() => undefined);
  });
}

export async function deleteManagedApk(env: Env, source: ManagedStorageSource, version: string) {
  const storage = requireStorage(env, source);
  requireVersion(version);
  return withOperationLock(env, async (token) => {
    const current = await readAppUpdateRecord(env);
    const key = versionedApkPath(version);
    if (current.resourceSource === source && current.managedResourceKey === key) {
      throw new Error("apk_current_release_cannot_be_deleted");
    }
    if (!await storage.statObject(key)) throw new Error("apk_not_found");
    await renewManagedOperationLock(env, token);
    await storage.deleteObject(key);
  });
}

export async function publishManagedApk(
  env: Env,
  source: ManagedStorageSource,
  version: string,
  strategy: DistributionStrategy,
  rollbackConfirmed: boolean,
  expectedCurrentVersion?: string,
) {
  const storage = requireStorage(env, source);
  const certificate = requireCertificate(env);
  requireVersion(version);
  if (strategy !== "direct" && strategy !== "cdn_proxy") throw new Error("invalid_distribution_strategy");
  return withOperationLock(env, async (token) => {
    try {
      const current = await recoverDownloadProxySync(env, token);
      if (expectedCurrentVersion !== undefined && current.latestAppVersion !== expectedCurrentVersion) {
        throw new Error("app_update_publish_conflict");
      }
      const key = versionedApkPath(version);
      const object = await storage.statObject(key, true);
      if (!object) throw new Error("apk_not_found");
      const validation = currentEvidence(object, certificate, version)?.result;
      if (!validation) throw new Error("apk_validation_required");
      if (current.latestAppVersion && compareSemver(version, current.latestAppVersion) < 0 && !rollbackConfirmed) {
        throw new Error("version_rollback_confirmation_required");
      }
      const next = {
        ...current,
        latestAppVersion: version,
        resourceSource: source,
        distributionStrategy: strategy,
        managedResourceKey: key,
        managedResourceIdentity: object.identity,
        managedSha256: validation.sha256,
        migrationStatus: "",
        migrationFallbackUrl: "",
      };
      const sourceResolution = await resolveSourceUrl(next, env, object, true);
      if (!sourceResolution.url || sourceResolution.status !== "ready") throw new Error(sourceResolution.status);
      if (strategy === "cdn_proxy") {
        if (!normalizePublicBaseUrl(env.DOWNLOAD_PROXY_PUBLIC_BASE_URL || "")) {
          throw new Error("worker_public_url_not_configured");
        }
        if (env.runtimePlatform !== "worker" &&
            (!env.DOWNLOAD_PROXY_WORKER_ADMIN_URL?.trim() || !env.DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN?.trim())) {
          throw new Error("worker_connection_not_configured");
        }
      }
      const proxySyncKey = await prepareDownloadProxySync(env, current, next, token, sourceResolution);
      const nextWithSyncKey = { ...next, cdnProxySyncKey: proxySyncKey };
      const publication = await describeAppUpdatePublication(nextWithSyncKey, env, object, true);
      if (!publication.appDownloadUrl || publication.cdnProxyStatus !== "ready") throw new Error(publication.cdnProxyStatus);
      const actual = await storage.statObject(key, true);
      if (!actual || !sameApkObject(object, actual) ||
          currentEvidence(actual, certificate, version)?.result?.sha256 !== validation.sha256) {
        throw new Error("apk_object_changed");
      }
      await publishAppRelease(env, source, strategy, version, key, actual.identity, validation.sha256, token, proxySyncKey);
      await storage.writeValidation(actual, evidenceFor(actual, certificate, validation, undefined,
        publicationBindingForObject(actual, validation.sha256)));
      await storage.validationCheckpoint?.(key).clear().catch(() => undefined);
      return { ...toManagedRecord(env, source, actual, key, certificate), publication };
    } catch (error) {
      await recoverDownloadProxySync(env, token).catch(() => undefined);
      throw error;
    }
  });
}

async function withOperationLock<T>(env: Env, action: (token: string) => Promise<T>) {
  const token = crypto.randomUUID();
  if (!await acquireManagedOperationLock(env, token)) throw new Error("app_update_operation_in_progress");
  try { return await action(token); }
  finally { await releaseManagedOperationLock(env, token); }
}

function toManagedRecord(
  env: Env, source: ManagedStorageSource, object: StoredApkObject, currentKey: string, certificate: string,
): ManagedApkRecord {
  const versionName = object.key.split("/")[0].slice(1);
  const evidence = currentEvidence(object, certificate, versionName);
  const validation = evidence?.result;
  const base = publicStorageUrl(env, source);
  return {
    resourceSource: source,
    versionName,
    versionCode: validation?.versionCode || 0,
    packageName: validation?.packageName || "",
    size: object.size,
    sha256: validation?.sha256 || "",
    signatureSha256: validation?.signatureSha256 || "",
    key: object.key,
    uploadedAt: object.uploadedAt,
    validationStatus: validation ? "verified" : evidence?.error ? "failed" : "unverified",
    validationMessage: validation ? "" : evidence?.error || "apk_validation_required",
    isCurrent: currentKey === object.key,
    downloadUrl: base ? base + "/" + object.key : "",
  };
}

function publicStorageUrl(env: Env, source: ManagedStorageSource) {
  return normalizePublicBaseUrl((source === "r2" ? env.R2_PUBLIC_BASE_URL : env.APK_PUBLIC_BASE_URL) || "");
}

function storageFor(env: Env, source: ManagedStorageSource) {
  return env.APK_STORAGES?.[source];
}

function requireStorage(env: Env, source: ManagedStorageSource): ManagedApkStorage {
  const storage = storageFor(env, source);
  if (!storage) throw new Error(source === "local_file" && env.runtimePlatform === "worker"
    ? "apk_local_file_not_supported" : "apk_storage_not_configured");
  return storage;
}

function bindSession(source: ManagedStorageSource, session: string) {
  return btoa(JSON.stringify({ source, session })).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function unbindSession(source: ManagedStorageSource, session: string) {
  if (!session || session.length > 4096) throw new Error("invalid_apk_upload_session");
  try {
    const encoded = session.replace(/-/g, "+").replace(/_/g, "/");
    const value = JSON.parse(atob(encoded + "=".repeat((4 - encoded.length % 4) % 4))) as { source?: unknown; session?: unknown };
    if (value.source !== source || typeof value.session !== "string" || !value.session) throw new Error();
    return value.session;
  } catch { throw new Error("invalid_apk_upload_session"); }
}

function requireCertificate(env: Env) {
  const certificate = configuredCertificate(env.APK_SIGNING_CERT_SHA256);
  if (!certificate) throw new Error("apk_signing_certificate_not_configured");
  return certificate;
}
function requireVersion(version: string) {
  if (normalizeLatestAppVersion(version) !== version || !version) throw new Error("invalid_latest_app_version");
}
function maxUploadBytes(env: Env) {
  const configured = Number(env.APK_MAX_FILE_BYTES);
  return Number.isSafeInteger(configured) && configured >= APK_MIN_UPLOAD_BYTES
    ? Math.min(configured, APK_MAX_UPLOAD_BYTES) : APK_MAX_UPLOAD_BYTES;
}
function checksumMatches(value: string, expected: string) {
  const match = /^([a-fA-F0-9]{64})(?:\s+\*?[^\r\n]+)?\s*$/.exec(value);
  return Boolean(match && match[1].toLowerCase() === expected);
}
function compareSemver(left: string, right: string) {
  const a = left.split(".").map(BigInt);
  const b = right.split(".").map(BigInt);
  for (let index = 0; index < 3; index += 1) if (a[index] !== b[index]) return a[index] > b[index] ? 1 : -1;
  return 0;
}
