export interface StoredApkObject {
  key: string;
  size: number;
  uploadedAt: string;
  etag: string;
}

export const APK_UPLOAD_PART_BYTES = 8 * 1024 * 1024;
export const APK_MAX_UPLOAD_BYTES = 1024 * 1024 * 1024;
export const APK_MIN_UPLOAD_BYTES = 64 * 1024;

export interface ManagedApkStorageStatus {
  backend: "r2" | "filesystem";
  status: "connected" | "unconfigured" | "unavailable";
  uploadAvailable: boolean;
  fileCount: number;
  usedBytes: number;
  availableBytes: number | null;
  message: string;
}

/** Platform adapter for the existing APK object layout. Parts are bounded by the route. */
export interface ManagedApkStorage {
  readonly backend: "r2" | "filesystem";
  getStatus(): Promise<ManagedApkStorageStatus>;
  listObjects(): Promise<StoredApkObject[]>;
  readRange(key: string, offset: number, length: number): Promise<Uint8Array>;
  readChecksum(key: string): Promise<string | null>;
  beginUpload(expectedSize: number): Promise<string>;
  uploadPart(uploadSession: string, partNumber: number, bytes: Uint8Array): Promise<string>;
  finishUpload(uploadSession: string, parts: Array<{ partNumber: number; etag: string }>): Promise<{ stagingKey: string; size: number }>;
  abortUpload(uploadSession: string): Promise<void>;
  deleteStaging(stagingKey: string): Promise<void>;
  commitUpload(stagingKey: string, version: string, expectedSize: number, sha256: string): Promise<void>;
  deleteObject(key: string): Promise<void>;
  hasObject(key: string, expectedSize?: number): Promise<boolean>;
}
