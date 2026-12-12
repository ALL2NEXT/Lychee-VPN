import { _SHA256 } from "@noble/hashes/sha2.js";
import type {
  ApkValidationEvidence, ApkValidationResult, ManagedApkStorage, StoredApkObject,
} from "../../../infrastructure/storage/managed-apk.ts";
import { APK_PACKAGE_NAME } from "../../../shared/apk-branding.ts";
import {
  digestApkSection, finishApkValidation, normalizeFingerprint, prepareApkValidation, validateApk,
  type ApkValidationPlan,
} from "./apk-validation.ts";

const NATIVE_WORKER_HASH_MAX_BYTES = 1024 * 1024;
// Bump when the verification rules or the pinned resumable hasher format changes.
const VERIFICATION_POLICY = "apk-v2-v3-2";
const hexSha256 = /^[0-9a-f]{64}$/;

type ChunkDigests = Parameters<typeof finishApkValidation>[1];
interface HashSnapshot { words: number[]; tail: number[]; bytes: number }
interface ValidationWork {
  binding: string;
  plan: ApkValidationPlan;
  offset: number;
  chunks: ChunkDigests;
  raw?: HashSnapshot;
}

/** Adapt the pinned library's state, without implementing a digest algorithm. */
class ResumableApkHash extends _SHA256 {
  load(snapshot: HashSnapshot) {
    this.S.set(snapshot.words);
    this.buffer.set(snapshot.tail);
    this.pos = snapshot.tail.length;
    this.length = snapshot.bytes;
  }

  save(): HashSnapshot {
    return { words: Array.from(this.S), tail: Array.from(this.buffer.subarray(0, this.pos)), bytes: this.length };
  }
}

function objectBinding(object: StoredApkObject) {
  return JSON.stringify([object.key, object.identity, object.etag, object.size]);
}

export function evidenceFor(object: StoredApkObject, certificate: string, result?: ApkValidationResult, error?: string): ApkValidationEvidence {
  return { policy: VERIFICATION_POLICY + ":" + certificate, identity: objectBinding(object), result, error };
}

export function currentEvidence(object: StoredApkObject, certificate: string, expectedVersion: string) {
  const record = object.validation;
  const expected = evidenceFor(object, certificate);
  if (!certificate || record?.policy !== expected.policy || record.identity !== expected.identity) return;
  const result = record.result;
  if (!result || (result.versionName === expectedVersion && result.size === object.size && result.packageName === APK_PACKAGE_NAME &&
      result.signatureSha256 === certificate && hexSha256.test(result.sha256) &&
      Number.isSafeInteger(result.versionCode) && result.versionCode > 0)) return record;
}

export function configuredCertificate(raw = "") {
  try { return normalizeFingerprint(raw); } catch { return ""; }
}

export async function advanceApkValidation(
  storage: ManagedApkStorage, object: StoredApkObject, version: string, certificate: string, signal?: AbortSignal,
): Promise<ApkValidationResult | null> {
  if (!certificate) throw new Error("apk_signing_certificate_not_configured");
  signal?.throwIfAborted();
  const read = (offset: number, length: number) => {
    signal?.throwIfAborted();
    return storage.readRange(object.key, offset, length, object, true);
  };
  if (storage.backend === "filesystem" || object.size <= NATIVE_WORKER_HASH_MAX_BYTES) {
    return validateApk(read, object.size, version, certificate, () => storage.hashObject(object, signal), storage.backend === "r2");
  }

  const checkpoint = storage.validationCheckpoint?.(object.key);
  if (!checkpoint) throw new Error("apk_validation_platform_unavailable");
  const saved = await checkpoint.read();
  const binding = JSON.stringify([objectBinding(object), VERIFICATION_POLICY, certificate, version]);
  const work = saved?.data as ValidationWork | undefined;
  if (work?.binding !== binding) {
    const plan = await prepareApkValidation(read, object.size, version, certificate, true);
    signal?.throwIfAborted();
    await checkpoint.write({ binding, plan, offset: 0, chunks: {} } satisfies ValidationWork, saved?.etag ?? null);
    return null;
  }

  const hasher = new ResumableApkHash();
  if (work.offset && (!work.raw || work.raw.words.length !== 8 || work.raw.bytes !== work.offset ||
      work.raw.tail.length !== work.offset % 64)) throw new Error("apk_validation_checkpoint_invalid");
  if (work.raw) hasher.load(work.raw);
  if (work.offset === object.size) return finishApkValidation(work.plan, work.chunks, Array.from(hasher.digest(), (byte) => byte.toString(16).padStart(2, "0")).join(""));
  // One APK digest chunk per invocation, including the raw file hash in the same read.
  work.offset = await digestApkSection(read, work.plan, work.offset, work.chunks, (bytes) => hasher.update(bytes));
  work.raw = hasher.save();
  signal?.throwIfAborted();
  await checkpoint.write(work, saved!.etag);
  return null;
}
