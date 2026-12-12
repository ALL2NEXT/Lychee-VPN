import { _SHA256 } from "@noble/hashes/sha2.js";
import type {
  ApkValidationCheckpoint, ApkValidationEvidence, ApkValidationResult, ManagedApkStorage, StoredApkObject,
} from "../../../infrastructure/storage/managed-apk.ts";
import { APK_PACKAGE_NAME } from "../../../shared/apk-branding.ts";
import {
  digestApkSection, finishApkValidation, normalizeFingerprint, prepareApkValidation, validateApk,
  type ApkValidationPlan,
} from "./apk-validation.ts";

const NATIVE_WORKER_HASH_MAX_BYTES = 1024 * 1024;
const CHECKPOINT_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const CHECKPOINT_FORMAT = 1;
// Bump when the verification rules or the pinned resumable hasher format changes.
const VERIFICATION_POLICY = "apk-v2-v3-2";
const hexSha256 = /^[0-9a-f]{64}$/;

type ChunkDigests = Parameters<typeof finishApkValidation>[1];
interface HashSnapshot { words: number[]; tail: number[]; bytes: number }
interface ValidationWork {
  format: number;
  binding: string;
  updatedAt: number;
  plan: ApkValidationPlan;
  offset: number;
  chunks: ChunkDigests;
  raw?: HashSnapshot;
}

export interface ApkValidationProgress {
  checkedBytes: number;
  totalBytes: number;
  stage: "preparing" | "hashing" | "finalizing" | "complete";
}

export interface ApkValidationAdvance {
  result: ApkValidationResult | null;
  progress: ApkValidationProgress;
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

export function evidenceFor(
  object: StoredApkObject, certificate: string, result?: ApkValidationResult, error?: string,
  publication?: ApkValidationEvidence["publication"],
): ApkValidationEvidence {
  return { policy: VERIFICATION_POLICY + ":" + certificate, identity: objectBinding(object), result, error, publication };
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

export function isPublishedObjectTrusted(object: StoredApkObject, certificate: string, version: string, expectedSha256: string) {
  const evidence = currentEvidence(object, certificate, version);
  const result = evidence?.result;
  if (!expectedSha256 || !hexSha256.test(expectedSha256) || !result || result.sha256 !== expectedSha256) return false;
  const published = evidence?.publication;
  return !published || (published.identity === objectBinding(object) && published.sha256 === expectedSha256);
}

export function publicationBindingForObject(object: StoredApkObject, sha256: string) {
  return { identity: objectBinding(object), sha256 };
}

export function priorPublicationBinding(object: StoredApkObject, expectedSha256: string) {
  const evidence = object.validation;
  if (evidence?.publication) return evidence.publication;
  if (evidence?.identity && evidence.result?.sha256 === expectedSha256) {
    return { identity: evidence.identity, sha256: expectedSha256 };
  }
  // A current release whose old validation record is missing or mismatched stays
  // blocked after revalidation until an administrator explicitly republishes it.
  return { identity: "", sha256: expectedSha256 };
}

export function configuredCertificate(raw = "") {
  try { return normalizeFingerprint(raw); } catch { return ""; }
}

export async function advanceApkValidation(
  storage: ManagedApkStorage, object: StoredApkObject, version: string, certificate: string, signal?: AbortSignal,
): Promise<ApkValidationAdvance> {
  if (!certificate) throw new Error("apk_signing_certificate_not_configured");
  signal?.throwIfAborted();
  const read = (offset: number, length: number) => {
    signal?.throwIfAborted();
    return storage.readRange(object.key, offset, length, object, true);
  };
  if (storage.backend === "filesystem" || object.size <= NATIVE_WORKER_HASH_MAX_BYTES) {
    const result = await validateApk(read, object.size, version, certificate, () => storage.hashObject(object, signal), storage.backend === "r2");
    return { result, progress: { checkedBytes: object.size, totalBytes: object.size, stage: "complete" } };
  }

  const checkpoint = storage.validationCheckpoint?.(object.key);
  if (!checkpoint) throw new Error("apk_validation_platform_unavailable");
  const binding = JSON.stringify([objectBinding(object), VERIFICATION_POLICY, certificate, version]);
  let saved: Awaited<ReturnType<typeof checkpoint.read>>;
  try { saved = await checkpoint.read(); } catch (error) {
    if (!(error instanceof Error) || error.message !== "apk_validation_checkpoint_invalid") throw error;
    await checkpoint.clear().catch(() => undefined);
    return { result: null, progress: progress(object.size, 0, "preparing") };
  }
  const work = saved?.data as ValidationWork | undefined;
  if (!isUsableCheckpoint(work, binding, object, version)) {
    const plan = await prepareApkValidation(read, object.size, version, certificate, true);
    signal?.throwIfAborted();
    const fresh: ValidationWork = { format: CHECKPOINT_FORMAT, binding, updatedAt: Date.now(), plan, offset: 0, chunks: {} };
    if (!await checkpoint.write(fresh, saved?.etag ?? null)) {
      return { result: null, progress: await latestProgress(checkpoint, binding, object, version) };
    }
    return { result: null, progress: progress(object.size, 0, "preparing") };
  }

  const hasher = new ResumableApkHash();
  if (work.raw) hasher.load(work.raw);
  if (work.offset === object.size) {
    const result = await finishApkValidation(work.plan, work.chunks,
      Array.from(hasher.digest(), (byte) => byte.toString(16).padStart(2, "0")).join(""));
    return { result, progress: progress(object.size, object.size, "complete") };
  }
  // One APK digest chunk per invocation, including the raw file hash in the same read.
  work.offset = await digestApkSection(read, work.plan, work.offset, work.chunks, (bytes) => hasher.update(bytes));
  work.raw = hasher.save();
  work.updatedAt = Date.now();
  signal?.throwIfAborted();
  if (!await checkpoint.write(work, saved!.etag)) {
    return { result: null, progress: await latestProgress(checkpoint, binding, object, version) };
  }
  return { result: null, progress: progress(object.size, work.offset, work.offset === object.size ? "finalizing" : "hashing") };
}

function progress(totalBytes: number, checkedBytes: number, stage: ApkValidationProgress["stage"]): ApkValidationProgress {
  return { checkedBytes, totalBytes, stage };
}

async function latestProgress(
  checkpoint: ApkValidationCheckpoint,
  binding: string, object: StoredApkObject, version: string,
) {
  try {
    const latest = await checkpoint.read();
    const work = latest?.data as ValidationWork | undefined;
    if (isUsableCheckpoint(work, binding, object, version)) {
      return progress(object.size, work.offset, work.offset === object.size ? "finalizing" : work.offset ? "hashing" : "preparing");
    }
  } catch { /* A concurrent writer or invalid checkpoint is retried by the next request. */ }
  return progress(object.size, 0, "preparing");
}

function isUsableCheckpoint(
  work: ValidationWork | undefined, binding: string, object: StoredApkObject, version: string,
): work is ValidationWork {
  if (!work || work.format !== CHECKPOINT_FORMAT || work.binding !== binding || !Number.isSafeInteger(work.updatedAt) ||
      work.updatedAt > Date.now() + 60_000 || Date.now() - work.updatedAt > CHECKPOINT_TTL_MS ||
      !Number.isSafeInteger(work.offset) || work.offset < 0 || work.offset > object.size) return false;
  const plan = work.plan;
  if (!plan || plan.metadata?.size !== object.size ||
      (version ? plan.metadata.versionName !== version : !/^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.test(plan.metadata.versionName)) ||
      plan.metadata.packageName !== APK_PACKAGE_NAME || !Number.isSafeInteger(plan.signingBlockStart) ||
      !Number.isSafeInteger(plan.centralDirectoryOffset) || !Number.isSafeInteger(plan.eocdOffset) ||
      plan.signingBlockStart < 0 || plan.signingBlockStart >= plan.centralDirectoryOffset ||
      plan.centralDirectoryOffset > plan.eocdOffset || plan.eocdOffset + 22 > object.size ||
      !plan.contentDigests || typeof plan.contentDigests !== "object") return false;
  const algorithms = Object.keys(plan.contentDigests);
  if (!algorithms.length || algorithms.some((name) =>
    (name !== "SHA-256" && name !== "SHA-512") || !/^[0-9a-f]+$/.test(plan.contentDigests[name as "SHA-256" | "SHA-512"] || "") ||
    plan.contentDigests[name as "SHA-256" | "SHA-512"]?.length !== (name === "SHA-256" ? 64 : 128))) return false;
  const maxChunks = Math.ceil(object.size / (1024 * 1024)) + 4;
  if (!work.chunks || typeof work.chunks !== "object" || Object.keys(work.chunks).some((name) => name !== "SHA-256" && name !== "SHA-512")) return false;
  for (const [algorithm, values] of Object.entries(work.chunks)) {
    const digestPattern = algorithm === "SHA-256" ? /^[A-Za-z0-9+/]{42}[AEIMQUYcgkosw048]=$/
      : /^[A-Za-z0-9+/]{84}[AQgw]==$/;
    if (!Array.isArray(values) || values.length > maxChunks || values.some((value) => !digestPattern.test(value))) return false;
  }
  if (work.offset === 0) return work.raw === undefined && Object.values(work.chunks).every((values) => !values?.length);
  const raw = work.raw;
  return Boolean(raw && Array.isArray(raw.words) && raw.words.length === 8 &&
    raw.words.every((word) => Number.isSafeInteger(word) && word >= -0x80000000 && word <= 0xffffffff) &&
    Array.isArray(raw.tail) && raw.tail.length < 64 && raw.tail.every((byte) => Number.isInteger(byte) && byte >= 0 && byte <= 255) &&
    raw.bytes === work.offset && raw.tail.length === work.offset % 64);
}
