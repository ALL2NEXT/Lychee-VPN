import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtemp, mkdir, readFile, readdir, rm, symlink, writeFile, stat, utimes } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { build } from "esbuild";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { fileURLToPath } from "node:url";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { createLinuxApkStorage } from "../server/entry/linux/apk-storage.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import {
  acquireManagedOperationLock, beginManagedApkUpload, cancelManagedApkUpload, deleteManagedApk,
  finishManagedApkUpload, publishManagedApk, readAppUpdateRecord, readManagedApkInventory,
  readAppUpdateSettings, releaseManagedOperationLock, uploadManagedApkPart, verifyManagedApkUpload, verifyManagedApk,
  saveAdminAppSettings, writeAppSettings,
} from "../server/modules/configuration/index.ts";
import { APK_UPLOAD_PART_BYTES } from "../server/infrastructure/storage/managed-apk.ts";
import { validateApk } from "../server/modules/configuration/apk-storage/apk-validation.ts";
import { advanceApkValidation } from "../server/modules/configuration/apk-storage/apk-verification.ts";
import { handleAdminManagedApks } from "../server/modules/configuration/apk-storage.routes.ts";
import { createTestSigner, makeSignedApk } from "./support/apk-fixture.mjs";
import { initializeWorkerDatabases, workerDatabases } from "./support/storage.mjs";

const { outputFiles: [workerStorageBundle] } = await build({
  stdin: { contents: 'export { createWorkerEnv } from "./server/entry/worker/storage.ts";',
    resolveDir: fileURLToPath(new URL("../", import.meta.url)) },
  bundle: true, platform: "browser", format: "esm", write: false,
});
const { createWorkerEnv } = await import("data:text/javascript;base64," + Buffer.from(workerStorageBundle.text).toString("base64"));

test("validation route marks unexpected storage failures retryable but keeps APK errors permanent", async () => {
  async function send(error) {
    const uploadSession = Buffer.from(JSON.stringify({ source: "r2", session: "fixture-upload-session" })).toString("base64url");
    const request = new Request("https://worker.test/api/managed-apks/uploads/validate?source=r2", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ uploadSession }),
    });
    const env = {
      APK_SIGNING_CERT_SHA256: "a".repeat(64),
      APK_STORAGES: { r2: {
        backend: "r2",
        stagingKey: () => "apk-stage:uploads/fixture/lychee-vpn.apk",
        async deleteStaging() {},
        async statObject() { throw error; },
      } },
    };
    return handleAdminManagedApks(new URL(request.url).pathname, request, env);
  }
  assert.equal((await send(new Error("R2 transport reset"))).status, 503);
  assert.equal((await send(new Error("apk_signature_invalid"))).status, 400);
});

function reader(bytes) {
  return async (offset, length) => new Uint8Array(bytes.subarray(offset, offset + length));
}

async function uploadApk(env, bytes) {
  const source = env.runtimePlatform === "worker" ? "r2" : "local_file";
  const started = await beginManagedApkUpload(env, source, bytes.length);
  if (env.runtimePlatform === "worker") {
    const bound = JSON.parse(Buffer.from(started.uploadSession, "base64url").toString("utf8"));
    assert.equal(bound.source, source);
    const session = JSON.parse(Buffer.from(bound.session, "base64url").toString("utf8"));
    assert.match(session.key, /^uploads\/[0-9a-f-]{36}\/lychee-vpn\.apk$/);
    assert.equal(typeof session.id, "string");
    assert.equal(session.size, bytes.length);
  }
  const parts = [];
  for (let offset = 0, partNumber = 1; offset < bytes.length; offset += APK_UPLOAD_PART_BYTES, partNumber += 1) {
    parts.push(await uploadManagedApkPart(env, source, started.uploadSession, partNumber,
      new Uint8Array(bytes.subarray(offset, Math.min(bytes.length, offset + APK_UPLOAD_PART_BYTES)))));
  }
  await finishManagedApkUpload(env, source, started.uploadSession, parts);
  try {
    return await verifyUntilDone(() => verifyManagedApkUpload(env, source, started.uploadSession));
  } catch (error) {
    await cancelManagedApkUpload(env, source, started.uploadSession);
    throw error;
  }
}

async function verifyUntilDone(advance) {
  for (let step = 0; step < 100; step += 1) {
    const result = await advance();
    if (result.progress) {
      assert.equal(Number.isSafeInteger(result.progress.checkedBytes), true);
      assert.equal(Number.isSafeInteger(result.progress.totalBytes), true);
      assert.ok(result.progress.checkedBytes >= 0 && result.progress.checkedBytes <= result.progress.totalBytes);
      if (result.pending) assert.notEqual(result.progress.stage, "complete");
    }
    if (!result.pending) return result;
  }
  throw new Error("APK verification did not finish within the fixture's request budget");
}

const digest = (bytes) => createHash("sha256").update(bytes).digest("hex");
const validateFixture = (bytes, version, fingerprint) => validateApk(reader(bytes), bytes.length, version, fingerprint, async () => digest(bytes));

test("validates binary manifest, numeric SemVer, APK v2 signature and full-file SHA-256", async () => {
  const fixture = makeSignedApk({ versionName: "4.3.1", versionCode: 431 });
  const result = await validateFixture(fixture.bytes, "4.3.1", fixture.certificateSha256);
  assert.equal(result.packageName, "io.github.all2next.vpn");
  assert.equal(result.versionName, "4.3.1");
  assert.equal(result.versionCode, 431);
  assert.equal(result.signatureSha256, fixture.certificateSha256);
  assert.equal(result.sha256, createHash("sha256").update(fixture.bytes).digest("hex"));

  const tampered = Buffer.from(fixture.bytes);
  const payload = tampered.indexOf(Buffer.alloc(32, 0x41));
  assert.ok(payload > 0);
  tampered[payload] ^= 1;
  await assert.rejects(validateFixture(tampered, "4.3.1", fixture.certificateSha256), /apk_signature_invalid/);
  await assert.rejects(validateFixture(fixture.bytes, "4.3.0", fixture.certificateSha256), /apk_version_path_mismatch/);
  await assert.rejects(validateFixture(fixture.bytes, "4.3.1", "0".repeat(64)), /apk_signing_certificate_mismatch/);
  await assert.rejects(validateFixture(Buffer.from("PK\x03\x04"), "", fixture.certificateSha256), /apk_file_size_invalid/);
  const wrongPackage = makeSignedApk({ packageName: "com.example.other" });
  await assert.rejects(validateFixture(wrongPackage.bytes, "", wrongPackage.certificateSha256), /apk_package_name_mismatch/);
  const v3 = makeSignedApk({ signingScheme: 3 });
  assert.equal((await validateFixture(v3.bytes, "4.3.1", v3.certificateSha256)).sha256, digest(v3.bytes));
});

test("Linux filesystem stages, validates, lists and explicitly publishes immutable APKs", async (t) => {
  const directory = await mkdtemp(join(tmpdir(), "lychee-apk-linux-"));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const signerIdentity = createTestSigner();
  const fixture = makeSignedApk({ versionName: "4.3.1", versionCode: 431, signerIdentity });
  const env = {
    USERS_DB, runtimePlatform: "linux", APK_STORAGES: { local_file: createLinuxApkStorage(directory) }, APK_STORAGE_DIR: directory,
    APK_PUBLIC_BASE_URL: "https://download.example.com", APK_SIGNING_CERT_SHA256: fixture.certificateSha256,
  };

  const uploaded = await uploadApk(env, fixture.bytes);
  assert.equal(uploaded.versionName, "4.3.1");
  assert.equal(uploaded.validationStatus, "verified");
  assert.equal((await readAppUpdateRecord(env)).latestAppVersion, "");
  assert.equal((await env.APK_STORAGES.local_file.listObjects()).length, 1);
  assert.equal(await readFile(join(directory, "v4.3.1", "lychee-vpn.apk.sha256"), "utf8"), `${uploaded.sha256}  lychee-vpn.apk\n`);

  const duplicate = await uploadApk(env, fixture.bytes);
  assert.equal(duplicate.alreadyExists, true);
  const changedSameVersion = makeSignedApk({ versionName: "4.3.1", versionCode: 431, payloadByte: 0x42, signerIdentity });
  await assert.rejects(uploadApk(env, changedSameVersion.bytes), /apk_version_content_conflict/);
  assert.equal((await env.APK_STORAGES.local_file.listObjects()).length, 1);

  const invalid = Buffer.from(fixture.bytes);
  invalid[invalid.indexOf(Buffer.alloc(32, 0x41))] ^= 1;
  const invalidStart = await beginManagedApkUpload(env, "local_file", invalid.length);
  const invalidPart = await uploadManagedApkPart(env, "local_file", invalidStart.uploadSession, 1, new Uint8Array(invalid));
  await finishManagedApkUpload(env, "local_file", invalidStart.uploadSession, [invalidPart]);
  await assert.rejects(verifyManagedApkUpload(env, "local_file", invalidStart.uploadSession), /apk_signature_invalid/);
  assert.deepEqual(await readdir(join(directory, ".uploads")), []);

  const current = await publishManagedApk(env, "local_file", "4.3.1", "direct", false);
  assert.equal(current.downloadUrl, "https://download.example.com/v4.3.1/lychee-vpn.apk");
  assert.equal((await readAppUpdateRecord(env)).managedResourceKey, "v4.3.1/lychee-vpn.apk");
  await assert.rejects(deleteManagedApk(env, "local_file", "4.3.1"), /apk_current_release_cannot_be_deleted/);

  const older = makeSignedApk({ versionName: "4.3.0", versionCode: 430, signerIdentity });
  await uploadApk(env, older.bytes);
  await assert.rejects(publishManagedApk(env, "local_file", "4.3.0", "direct", false), /version_rollback_confirmation_required/);
  await publishManagedApk(env, "local_file", "4.3.0", "direct", true);
  await deleteManagedApk(env, "local_file", "4.3.1");
  assert.equal((await env.APK_STORAGES.local_file.listObjects()).some((item) => item.key.startsWith("v4.3.1/")), false);
  assert.equal((await readManagedApkInventory(env, "local_file")).currentVersion, "4.3.0");
});

test("filesystem upload cancellation, path checks and publish lock protect managed operations", async (t) => {
  const directory = await mkdtemp(join(tmpdir(), "lychee-apk-guard-"));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const storage = createLinuxApkStorage(directory);
  const fixture = makeSignedApk();
  const cancelled = await storage.beginUpload(fixture.bytes.length);
  const concurrentParts = await Promise.allSettled([
    storage.uploadPart(cancelled, 1, new Uint8Array(fixture.bytes)),
    storage.uploadPart(cancelled, 1, new Uint8Array(fixture.bytes)),
  ]);
  assert.equal(concurrentParts.filter((result) => result.status === "fulfilled").length, 1);
  assert.equal(concurrentParts.filter((result) => result.status === "rejected").length, 1);
  await storage.abortUpload(cancelled);
  assert.deepEqual(await readdir(join(directory, ".uploads")), []);
  await assert.rejects(storage.readRange("../../outside/lychee-vpn.apk", 0, 1), /invalid_apk_object_key/);
  await mkdir(join(directory, "v9.9.9"));
  const outside = join(directory, "outside.apk");
  await import("node:fs/promises").then(({ writeFile }) => writeFile(outside, "outside"));
  try {
    await symlink(outside, join(directory, "v9.9.9", "lychee-vpn.apk"));
    await assert.rejects(storage.hasObject("v9.9.9/lychee-vpn.apk"), /apk_storage_path_rejected/);
  } catch (error) {
    if (error.code !== "EPERM" && error.code !== "EACCES" && error.code !== "ENOTSUP") throw error;
  }

  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const env = { USERS_DB, runtimePlatform: "linux", APK_STORAGES: { local_file: storage }, APK_PUBLIC_BASE_URL: "https://download.example.com",
    APK_SIGNING_CERT_SHA256: fixture.certificateSha256 };
  const token = "test-managed-lock";
  assert.equal(await acquireManagedOperationLock(env, token), true);
  await assert.rejects(writeAppSettings(env, {
    latestAppVersion: "3.0.0", resourceSource: "remote_url", distributionStrategy: "direct", remoteSourceUrl: "https://example.com/app.apk",
  }), /app_update_operation_in_progress/);
  await assert.rejects(uploadApk(env, fixture.bytes), /app_update_operation_in_progress/);
  await assert.rejects(deleteManagedApk(env, "local_file", "4.0.0"), /app_update_operation_in_progress/);
  assert.deepEqual(await readdir(join(directory, ".uploads")), []);
  await releaseManagedOperationLock(env, token);
  assert.equal((await readAppUpdateRecord(env)).latestAppVersion, "");
});

test("Worker uses R2 bindings, lists workflow assets without latest, and uploads by multipart staging", async (t) => {
  const oldCaches = globalThis.caches;
  globalThis.caches = { default: {} };
  t.after(() => { if (oldCaches === undefined) delete globalThis.caches; else globalThis.caches = oldCaches; });
  const objects = new FakeR2Bucket();
  const staging = new FakeR2Bucket();
  await staging.put("uploads/stale/lychee-vpn.apk", Buffer.from("orphaned staging object"));
  staging.records.get("uploads/stale/lychee-vpn.apk").uploaded = new Date(Date.now() - 25 * 60 * 60 * 1000);
  const signerIdentity = createTestSigner();
  const workflowAsset = makeSignedApk({ versionName: "5.0.1", versionCode: 501, signerIdentity, payloadSize: 1024 * 1024 + 37 });
  const sha = createHash("sha256").update(workflowAsset.bytes).digest("hex");
  await objects.put("v5.0.1/lychee-vpn.apk", workflowAsset.bytes);
  await objects.put("v5.0.1/lychee-vpn.apk.sha256", `${sha}  lychee-vpn.apk\n`);
  await objects.put("latest/lychee-vpn.apk", workflowAsset.bytes);
  await objects.put("latest/lychee-vpn.apk.sha256", `${sha}  lychee-vpn.apk\n`);

  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const env = {
    ...createWorkerEnv({ APK_BUCKET: objects, APK_STAGING_BUCKET: staging, R2_PUBLIC_BASE_URL: "https://download.example.com",
      APK_SIGNING_CERT_SHA256: workflowAsset.certificateSha256 }),
    USERS_DB,
  };
  const cancelled = await beginManagedApkUpload(env, "r2", 100_000);
  await uploadManagedApkPart(env, "r2", cancelled.uploadSession, 1, new Uint8Array(100_000));
  await cancelManagedApkUpload(env, "r2", cancelled.uploadSession);
  assert.equal(staging.uploads.size, 0);
  const fixture = makeSignedApk({ versionName: "5.0.0", versionCode: 500, payloadSize: APK_UPLOAD_PART_BYTES + 1024, signerIdentity });
  const uploaded = await uploadApk(env, fixture.bytes);
  assert.equal(uploaded.sha256, digest(fixture.bytes));
  assert.equal(await staging.head("uploads/stale/lychee-vpn.apk"), null);
  const reads = objects.gets.length;
  const inventory = await readManagedApkInventory(env, "r2");
  assert.equal(inventory.storage.backend, "r2");
  assert.equal(inventory.storage.status, "connected");
  assert.equal(inventory.storage.fileCount, 2);
  assert.equal(inventory.storage.availableBytes, null);
  assert.deepEqual(inventory.files.map((file) => file.key).sort(), [
    "v5.0.0/lychee-vpn.apk", "v5.0.1/lychee-vpn.apk",
  ]);
  assert.equal(inventory.files.find((file) => file.versionName === "5.0.0").validationStatus, "verified");
  assert.equal(inventory.files.find((file) => file.versionName === "5.0.1").validationStatus, "unverified");
  assert.equal(objects.gets.length, reads);
  assert.equal(staging.records.size, 0);

  await assert.rejects(publishManagedApk(env, "r2", "5.0.1", "direct", false), /apk_validation_required/);
  await verifyUntilDone(() => verifyManagedApk(env, "r2", "5.0.1"));
  await publishManagedApk(env, "r2", "5.0.1", "direct", false);
  assert.equal((await readAppUpdateRecord(env)).managedResourceKey, "v5.0.1/lychee-vpn.apk");
  await deleteManagedApk(env, "r2", "5.0.0");
  assert.equal(await objects.head("v5.0.0/lychee-vpn.apk.sha256"), null);
  assert.ok(await objects.head("latest/lychee-vpn.apk"));
});

test("absent Worker R2 bindings report unconfigured without blocking remote downloads", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const env = { USERS_DB, runtimePlatform: "worker" };
  const inventory = await readManagedApkInventory(env, "r2");
  assert.equal(inventory.storage.status, "unconfigured");
  assert.equal(inventory.storage.uploadAvailable, false);
  assert.equal(await beginManagedApkUpload(env, "r2", 100_000).catch((error) => error.message), "apk_storage_not_configured");
  await writeAppSettings(env, {
    latestAppVersion: "2.0.0", resourceSource: "remote_url", distributionStrategy: "direct", remoteSourceUrl: "https://files.example/app.apk",
  });
  assert.equal((await readAppUpdateRecord(env)).remoteSourceUrl, "https://files.example/app.apk");
});

class FakeR2Bucket {
  constructor() { this.records = new Map(); this.uploads = new Map(); this.gets = []; this.sequence = 0; }
  async list({ prefix = "", limit = 1000 } = {}) {
    const objects = [...this.records.entries()].filter(([key]) => key.startsWith(prefix)).slice(0, limit)
      .map(([key, record]) => ({ ...record, key, size: record.bytes.length }));
    return { objects, truncated: false, cursor: undefined };
  }
  async get(key, options = {}) {
    this.gets.push({ key, options });
    const record = this.records.get(key);
    if (!record) return null;
    if (options.onlyIf?.etagMatches && options.onlyIf.etagMatches !== record.etag) return this.head(key);
    const offset = options.range?.offset ?? 0;
    const length = options.range?.length ?? record.bytes.length;
    const selected = record.bytes.subarray(offset, offset + length);
    return {
      key, size: record.bytes.length, uploaded: record.uploaded, etag: record.etag, version: record.version,
      body: new ReadableStream({ start(controller) { controller.enqueue(selected.slice()); controller.close(); } }),
      async arrayBuffer() { return Uint8Array.from(selected).buffer; },
      async text() { return selected.toString("utf8"); },
      async json() { return JSON.parse(selected.toString("utf8")); },
    };
  }
  async head(key) {
    const record = this.records.get(key);
    return record ? { ...record, key, size: record.bytes.length } : null;
  }
  async put(key, value, options = {}) {
    if (options.onlyIf?.etagDoesNotMatch === "*" && this.records.has(key)) return null;
    if (options.onlyIf?.etagMatches && options.onlyIf.etagMatches !== this.records.get(key)?.etag) return null;
    const bytes = await toBytes(value);
    if (options.onlyIf?.etagDoesNotMatch === "*" && this.records.has(key)) return null;
    if (options.onlyIf?.etagMatches && options.onlyIf.etagMatches !== this.records.get(key)?.etag) return null;
    const etag = digest(bytes);
    if (options.sha256) assert.equal(options.sha256, etag);
    const record = { bytes, etag, version: String(++this.sequence), uploaded: new Date(), customMetadata: options.customMetadata || {} };
    this.records.set(key, record);
    return this.head(key);
  }
  async delete(keys) { for (const key of Array.isArray(keys) ? keys : [keys]) this.records.delete(key); }
  createMultipartUpload(key) {
    const uploadId = `upload-${Math.random().toString(16).slice(2)}-fixture`;
    const state = { key, parts: new Map() };
    this.uploads.set(uploadId, state);
    return this.multipart(uploadId, state);
  }
  resumeMultipartUpload(key, uploadId) {
    const state = this.uploads.get(uploadId);
    if (!state || state.key !== key) throw new Error("multipart_upload_not_found");
    return this.multipart(uploadId, state);
  }
  multipart(uploadId, state) {
    return {
      uploadId,
      uploadPart: async (partNumber, bytes) => {
        const etag = createHash("sha256").update(bytes).digest("hex");
        state.parts.set(partNumber, Buffer.from(bytes));
        return { partNumber, etag };
      },
      complete: async (parts) => {
        const bytes = Buffer.concat(parts.map((part) => state.parts.get(part.partNumber)));
        const result = await this.put(state.key, bytes);
        this.uploads.delete(uploadId);
        return result;
      },
      abort: async () => { this.uploads.delete(uploadId); },
    };
  }
}

async function toBytes(value) {
  if (value instanceof Uint8Array) return Buffer.from(value);
  if (value instanceof ArrayBuffer) return Buffer.from(value);
  if (typeof value === "string") return Buffer.from(value);
  if (value instanceof ReadableStream) return Buffer.from(await new Response(value).arrayBuffer());
  if (value?.arrayBuffer) return Buffer.from(await value.arrayBuffer());
  throw new Error("unsupported_fake_r2_value");
}

test("Worker verification reports measured progress, reuses checkpoints, and serializes concurrent checkpoint advancement", async (t) => {
  const oldCaches = globalThis.caches;
  globalThis.caches = { default: {} };
  t.after(() => { if (oldCaches === undefined) delete globalThis.caches; else globalThis.caches = oldCaches; });
  const fixture = makeSignedApk({ versionName: "6.2.1", versionCode: 621, payloadSize: 3 * 1024 * 1024 });
  const bucket = new FakeR2Bucket();
  const key = "v6.2.1/lychee-vpn.apk";
  await bucket.put(key, fixture.bytes);
  const storage = createWorkerEnv({ APK_BUCKET: bucket }).APK_STORAGES.r2;
  const object = await storage.statObject(key);
  const initial = await advanceApkValidation(storage, object, "6.2.1", fixture.certificateSha256);
  assert.equal(initial.result, null);
  assert.deepEqual(initial.progress, { checkedBytes: 0, totalBytes: fixture.bytes.length, stage: "preparing" });

  const checkpointFactory = storage.validationCheckpoint.bind(storage);
  let readers = 0;
  let releaseReaders;
  const bothRead = new Promise((resolve) => { releaseReaders = resolve; });
  storage.validationCheckpoint = (candidate) => {
    const checkpoint = checkpointFactory(candidate);
    return {
      ...checkpoint,
      async read() {
        const saved = await checkpoint.read();
        if (saved && readers < 2) {
          readers += 1;
          if (readers === 2) releaseReaders();
          await bothRead;
        }
        return saved;
      },
    };
  };
  const concurrent = await Promise.all([
    advanceApkValidation(storage, object, "6.2.1", fixture.certificateSha256),
    advanceApkValidation(storage, object, "6.2.1", fixture.certificateSha256),
  ]);
  assert.ok(concurrent.every((item) => item.result === null));
  assert.ok(concurrent.every((item) => item.progress.checkedBytes === 1024 * 1024));
  const checkpoint = await checkpointFactory(key).read();
  assert.equal(checkpoint.data.offset, 1024 * 1024);
  assert.equal(checkpoint.data.raw.bytes, 1024 * 1024);

  const expired = { ...checkpoint.data, updatedAt: Date.now() - 8 * 24 * 60 * 60 * 1000 };
  assert.equal(await checkpointFactory(key).write(expired, checkpoint.etag), true);
  const restarted = await advanceApkValidation(storage, object, "6.2.1", fixture.certificateSha256);
  assert.equal(restarted.result, null);
  assert.deepEqual(restarted.progress, { checkedBytes: 0, totalBytes: fixture.bytes.length, stage: "preparing" });
  const refreshed = await checkpointFactory(key).read();
  assert.ok(Date.now() - refreshed.data.updatedAt < 1000);
  assert.equal(await checkpointFactory(key).write({ format: 1, binding: "wrong", offset: -1 }, refreshed.etag), true);
  const invalid = await advanceApkValidation(storage, object, "6.2.1", fixture.certificateSha256);
  assert.equal(invalid.result, null);
  assert.deepEqual(invalid.progress, { checkedBytes: 0, totalBytes: fixture.bytes.length, stage: "preparing" });
  const repaired = await checkpointFactory(key).read();
  assert.equal(repaired.data.binding, refreshed.data.binding);
  assert.equal(repaired.data.offset, 0);
  storage.validationCheckpoint = checkpointFactory;
});

test("R2 reads EOF and exact 8 MiB crossings, including a signing block and a central directory", async (t) => {
  const originalCaches = globalThis.caches;
  globalThis.caches = { default: {} };
  t.after(() => { if (originalCaches === undefined) delete globalThis.caches; else globalThis.caches = originalCaches; });
  const signerIdentity = createTestSigner();
  const baseline = makeSignedApk({ payloadSize: 0, signerIdentity }).bytes;
  const location = (apk) => {
    const eocd = apk.length - 22;
    const directory = apk.readUInt32LE(eocd + 16);
    const signing = directory - Number(apk.readBigUInt64LE(directory - 24)) - 8;
    return { directory, signing, eocd };
  };
  const edge = APK_UPLOAD_PART_BYTES;
  for (const section of ["signing", "directory"]) {
    const fixture = makeSignedApk({ payloadSize: edge - location(baseline)[section] - 16, signerIdentity });
    const offsets = location(fixture.bytes);
    const key = "v4.3.1/lychee-vpn.apk";
    const objects = new FakeR2Bucket();
    await objects.put(key, fixture.bytes);
    const { APK_STORAGES: storages } = createWorkerEnv({ APK_BUCKET: objects });
    const storage = storages.r2;
    const object = await storage.statObject(key);

    assert.deepEqual(await storage.readRange(key, edge - 24, 16, object), Uint8Array.from(fixture.bytes.subarray(edge - 24, edge - 8)));
    assert.deepEqual(await storage.readRange(key, edge - 8, 16, object), Uint8Array.from(fixture.bytes.subarray(edge - 8, edge + 8)));
    assert.deepEqual(objects.gets.at(-1).options.range, { offset: edge - 8, length: 16 });
    assert.deepEqual(await storage.readRange(key, fixture.bytes.length - 22, 22, object), Uint8Array.from(fixture.bytes.subarray(-22)));
    assert.equal((await storage.readRange(key, fixture.bytes.length, 0, object)).length, 0);
    for (const [offset, size] of [[-1, 1], [0, -1], [0.5, 1], [fixture.bytes.length, 1], [fixture.bytes.length + 1, 0]]) {
      await assert.rejects(storage.readRange(key, offset, size, object), /apk_storage_range_invalid/);
    }
    const start = offsets[section];
    const end = section === "signing" ? offsets.directory : offsets.eocd;
    assert.ok(start < edge && edge < end);
    assert.deepEqual(await storage.readRange(key, start, end - start, object), Uint8Array.from(fixture.bytes.subarray(start, end)));
    const outcome = await validateApk((offset, length) => storage.readRange(key, offset, length, object),
      fixture.bytes.length, "4.3.1", fixture.certificateSha256, async () => digest(fixture.bytes), true);
    assert.equal(outcome.versionName, "4.3.1");
  }
});

test("inventory trusts version-bound metadata, preserves remote settings on publication, and recovers expired leases", async (t) => {
  const directory = await mkdtemp(join(tmpdir(), "lychee-apk-evidence-"));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const fixture = makeSignedApk({ versionName: "2.0.0", versionCode: 200 });
  const storage = createLinuxApkStorage(directory);
  const env = { USERS_DB, runtimePlatform: "linux", APK_STORAGES: { local_file: storage }, APK_PUBLIC_BASE_URL: "https://downloads.example.com",
    APK_SIGNING_CERT_SHA256: fixture.certificateSha256 };
  const remote = { latestAppVersion: "1.5.0", resourceSource: "remote_url", distributionStrategy: "direct",
    remoteSourceUrl: "https://files.example.com/retained.apk" };
  assert.equal(await acquireManagedOperationLock(env, "expired"), true);
  await USERS_DB.prepare("UPDATE app_update_settings SET managed_operation_expires_at = 0").run();
  await saveAdminAppSettings(env, remote);
  const uploaded = await uploadApk(env, fixture.bytes);
  assert.equal(uploaded.sha256, digest(fixture.bytes));
  await publishManagedApk(env, "local_file", "2.0.0", "direct", false, "1.5.0");
  const live = await readAppUpdateRecord(env);
  assert.equal(live.resourceSource, "local_file");
  assert.equal(live.remoteAppVersion, "1.5.0");
  assert.equal(live.remoteSourceUrl, remote.remoteSourceUrl);
  assert.equal(live.distributionStrategy, "direct");
  assert.equal((await readAppUpdateSettings(env)).appDownloadUrl, uploaded.downloadUrl);

  const file = join(directory, "v2.0.0", "lychee-vpn.apk");
  const timestamp = await stat(file);
  const tampered = Buffer.from(fixture.bytes);
  tampered[tampered.indexOf(Buffer.alloc(32, 0x41))] ^= 1;
  await writeFile(file, tampered);
  await utimes(file, timestamp.atime, timestamp.mtime);
  assert.equal((await readManagedApkInventory(env, "local_file")).files[0].validationStatus, "unverified");
  assert.equal((await readManagedApkInventory(env, "local_file")).publication.cdnProxyStatus, "managed_publication_integrity_failed");
  assert.equal((await readAppUpdateSettings(env)).appDownloadUrl, "");
  await assert.rejects(publishManagedApk(env, "local_file", "2.0.0", "direct", false), /apk_validation_required/);
  await assert.rejects(verifyManagedApk(env, "local_file", "2.0.0"), /apk_signature_invalid/);
  assert.equal((await readManagedApkInventory(env, "local_file")).files[0].validationStatus, "failed");
  await writeFile(file, fixture.bytes);
  await verifyManagedApk(env, "local_file", "2.0.0");
  const checkedReplacement = await readManagedApkInventory(env, "local_file");
  assert.equal(checkedReplacement.files[0].validationStatus, "verified");
  assert.equal(checkedReplacement.files[0].publicationIssue, "managed_publication_integrity_failed");
  assert.equal(checkedReplacement.publication.cdnProxyStatus, "managed_publication_integrity_failed");
  await publishManagedApk(env, "local_file", "2.0.0", "direct", false, "2.0.0");
  assert.equal((await readManagedApkInventory(env, "local_file")).publication.cdnProxyStatus, "ready");
  assert.equal((await readAppUpdateSettings(env)).appDownloadUrl, uploaded.downloadUrl);

  let listReads = 0;
  const unavailable = { ...storage, listObjects: async () => { listReads += 1; throw new Error("disk offline"); } };
  const failed = await readManagedApkInventory({ ...env, APK_STORAGES: { local_file: unavailable } }, "local_file");
  assert.equal(listReads, 1);
  assert.equal(failed.storage.status, "unavailable");
  assert.equal(failed.storage.fileCount, null);
  assert.equal(failed.storage.usedBytes, null);
  await saveAdminAppSettings(env, remote);
  assert.equal((await readAppUpdateRecord(env)).latestAppVersion, "1.5.0");
});

test("local workerd runs authenticated R2 uploads, native digest, trusted publication and the unchanged client endpoint", async (t) => {
  const buildDir = fileURLToPath(new URL("../.wrangler/build/", import.meta.url));
  const assets = (await readdir(buildDir)).filter((name) => /\.(html|css|client\.js)$/.test(name));
  const fixture = makeSignedApk({ versionName: "7.0.1", versionCode: 701 });
  const mf = new Miniflare(convertV4MiniflareOptions({
    cf: false,
    modulesRoot: buildDir,
    modules: [{ type: "ESModule", path: join(buildDir, "serverless.js") },
      ...assets.map((file) => ({ type: "Text", path: join(buildDir, file) }))],
    compatibilityDate: "2026-08-14",
    compatibilityFlags: ["nodejs_compat"],
    d1Databases: workerDatabases,
    r2Buckets: ["APK_BUCKET", "APK_STAGING_BUCKET"],
    bindings: {
      ADMIN_PATH: "local-admin", ADMIN_TOKEN: "fixture-worker-token",
      R2_PUBLIC_BASE_URL: "https://downloads.example.com", APK_SIGNING_CERT_SHA256: fixture.certificateSha256,
    },
  }));
  t.after(() => mf.dispose());
  await initializeWorkerDatabases(mf);
  const route = "/local-admin/api/managed-apks";
  const auth = { authorization: "Bearer fixture-worker-token" };
  async function request(path, init = {}, expected = 200) {
    const requestPath = path.startsWith(route) ? path + (path.includes("?") ? "&" : "?") + "source=r2" : path;
    const response = await mf.dispatchFetch("https://worker.test" + requestPath, init);
    const payload = await response.json();
    assert.equal(response.status, expected, JSON.stringify(payload));
    return payload;
  }
  const json = (method, body, headers = auth) => ({ method, body: JSON.stringify(body),
    headers: { ...headers, "content-type": "application/json" } });
  for (const [method, suffix] of [["GET", ""], ["POST", "/uploads"], ["POST", "/versions/7.0.1/validate"],
    ["PUT", "/uploads/parts/1"], ["DELETE", "/versions/7.0.1"]]) {
    await request(route + suffix, { method }, 401);
  }
  const { uploadSession } = await request(route + "/uploads", json("POST", { size: fixture.bytes.length }), 201);
  const part = await request(route + "/uploads/parts/1", {
    method: "PUT", headers: { ...auth, "x-apk-upload-session": uploadSession, "content-type": "application/octet-stream" },
    body: fixture.bytes,
  });
  await request(route + "/uploads/complete", json("POST", { uploadSession, parts: [part] }));
  assert.equal((await request(route, { headers: auth })).files.length, 0);
  const result = await verifyUntilDone(() => request(route + "/uploads/validate", json("POST", { uploadSession })));
  assert.equal(result.sha256, digest(fixture.bytes));
  assert.equal((await request(route, { headers: auth })).files[0].validationStatus, "verified");
  assert.deepEqual(await request("/api/app/update"), { latestAppVersion: "", appDownloadUrl: "" });
  const published = await request(route + "/versions/7.0.1/publish", json("POST", {
    rollbackConfirmed: false, distributionStrategy: "direct",
  }));
  assert.equal(published.publication.resourceSource, "r2");
  assert.deepEqual(await request("/api/app/update"), {
    latestAppVersion: "7.0.1", appDownloadUrl: "https://downloads.example.com/v7.0.1/lychee-vpn.apk",
  });
  const bucket = await mf.getR2Bucket("APK_BUCKET");
  await bucket.put("v7.0.1/lychee-vpn.apk", fixture.bytes);
  assert.equal((await request(route, { headers: auth })).files[0].validationStatus, "unverified");
  await verifyUntilDone(() => request(route + "/versions/7.0.1/validate", json("POST", {})));
  assert.equal((await request(route, { headers: auth })).files[0].validationStatus, "verified");
  await request(route + "/versions/7.0.1", { method: "DELETE", headers: auth }, 400);
});
