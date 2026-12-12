export interface ApkValidationResult {
  versionName: string;
  versionCode: number;
  packageName: string;
  size: number;
  sha256: string;
  signatureSha256: string;
}

export interface ApkValidationEvidence {
  policy: string;
  identity: string;
  /** Identity bindings are namespaced by the adapter that can verify them. */
  objectBindings?: Record<string, string>;
  result?: ApkValidationResult;
  error?: string;
  /** Snapshot of the object identity and digest bound to its most recent publication. */
  publication?: { identity: string; sha256: string; identityScheme?: string };
  /** Separate publication records allow the Worker and Linux S3 adapter to verify the same R2 object. */
  publicationBindings?: Record<string, { identity: string; sha256: string }>;
}

export interface StoredApkObject {
  backend: "r2" | "local_file";
  identityScheme?: string;
  key: string;
  size: number;
  uploadedAt: string;
  etag: string;
  identity: string;
  validation?: ApkValidationEvidence;
}

export const APK_UPLOAD_PART_BYTES = 8 * 1024 * 1024;
export const APK_MAX_UPLOAD_BYTES = 1024 * 1024 * 1024;
export const APK_MIN_UPLOAD_BYTES = 64 * 1024;
export const APK_VALIDATION_RECORD_LIMIT = 2048;
export const APK_UPLOAD_EXPIRY_MS = 24 * 60 * 60 * 1000;

export interface ManagedApkStorageStatus {
  backend: "r2" | "local_file";
  status: "connected" | "unconfigured" | "unavailable";
  uploadAvailable: boolean;
  availableBytes: number | null;
  message: string;
}

export interface ApkValidationCheckpoint {
  read(): Promise<{ data: unknown; etag: string } | null>;
  write(data: unknown, etag: string | null): Promise<boolean>;
  clear(): Promise<void>;
}

export interface ManagedApkStorage {
  readonly backend: "r2" | "local_file";
  getStatus(): Promise<ManagedApkStorageStatus>;
  listObjects(): Promise<StoredApkObject[]>;
  statObject(key: string, withValidation?: boolean): Promise<StoredApkObject | null>;
  readRange(key: string, offset: number, length: number, expected?: StoredApkObject, exact?: boolean): Promise<Uint8Array>;
  hashObject(object: StoredApkObject, signal?: AbortSignal): Promise<string>;
  readChecksum(key: string): Promise<string | null>;
  writeValidation(object: StoredApkObject, evidence: ApkValidationEvidence): Promise<void>;
  validationCheckpoint?(key: string): ApkValidationCheckpoint;
  beginUpload(expectedSize: number): Promise<string>;
  uploadPart(uploadSession: string, partNumber: number, bytes: Uint8Array): Promise<string>;
  finishUpload(uploadSession: string, parts: Array<{ partNumber: number; etag: string }>): Promise<void>;
  stagingKey(uploadSession: string): string;
  abortUpload(uploadSession: string): Promise<void>;
  deleteStaging(stagingKey: string): Promise<void>;
  commitUpload(object: StoredApkObject, version: string, sha256: string, guard: () => Promise<void>): Promise<StoredApkObject>;
  deleteObject(key: string): Promise<void>;
  hasObject(key: string, expectedSize?: number): Promise<boolean>;
}

export function readValidationEvidence(raw: string | undefined): ApkValidationEvidence | undefined {
  if (!raw || raw.length > APK_VALIDATION_RECORD_LIMIT) return;
  try {
    const record = JSON.parse(raw) as ApkValidationEvidence;
    if (typeof record.policy === "string" && typeof record.identity === "string") return record;
  } catch { /* An invalid record requires revalidation. */ }
}

export function sameApkObject(a: StoredApkObject, b: StoredApkObject | null) {
  return Boolean(b && a.backend === b.backend && a.key === b.key && a.identity === b.identity &&
    a.size === b.size && a.etag === b.etag);
}

export function validApkRange(offset: number, length: number) {
  return Number.isSafeInteger(offset) && offset >= 0 && Number.isSafeInteger(length) && length >= 0 &&
    length <= 32 * 1024 * 1024 && Number.isSafeInteger(offset + length);
}
