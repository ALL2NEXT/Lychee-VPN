import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtemp, mkdir, readFile, readdir, rm, symlink } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { build } from "esbuild";
import { fileURLToPath } from "node:url";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { createLinuxApkStorage } from "../server/entry/linux/apk-storage.ts";
import { initializeUserSchemaDatabase } from "../server/infrastructure/storage/user-schema.ts";
import {
  acquireManagedOperationLock, beginManagedApkUpload, cancelManagedApkUpload, deleteManagedApk,
  finishManagedApkUpload, publishManagedApk, readAppUpdateRecord, readManagedApkInventory,
  releaseManagedOperationLock, uploadManagedApkPart, writeAppSettings,
} from "../server/modules/configuration/index.ts";
import { APK_UPLOAD_PART_BYTES } from "../server/infrastructure/storage/managed-apk.ts";
import { hashApkFile, validateApk } from "../server/modules/configuration/apk-storage/apk-validation.ts";
import { createTestSigner, makeSignedApk } from "./support/apk-fixture.mjs";

const { outputFiles: [workerStorageBundle] } = await build({
  stdin: { contents: 'export { createWorkerEnv } from "./server/entry/worker/storage.ts";',
    resolveDir: fileURLToPath(new URL("../", import.meta.url)) },
  bundle: true, platform: "browser", format: "esm", write: false,
});
const { createWorkerEnv } = await import("data:text/javascript;base64," + Buffer.from(workerStorageBundle.text).toString("base64"));

function reader(bytes) {
  return async (offset, length) => new Uint8Array(bytes.subarray(offset, offset + length));
}

async function uploadApk(env, bytes) {
  const started = await beginManagedApkUpload(env, bytes.length);
  if (env.runtimePlatform === "worker") {
    const session = JSON.parse(Buffer.from(started.uploadSession, "base64url").toString("utf8"));
    assert.match(session.key, /^uploads\/[0-9a-f-]{36}\/lychee-vpn\.apk$/);
    assert.equal(typeof session.id, "string");
    assert.equal(session.size, bytes.length);
  }
  const parts = [];
  for (let offset = 0, partNumber = 1; offset < bytes.length; offset += APK_UPLOAD_PART_BYTES, partNumber += 1) {
    parts.push(await uploadManagedApkPart(env, started.uploadSession, partNumber,
      new Uint8Array(bytes.subarray(offset, Math.min(bytes.length, offset + APK_UPLOAD_PART_BYTES)))));
  }
  return finishManagedApkUpload(env, started.uploadSession, parts);
}

test("validates binary manifest, numeric SemVer, APK v2 signature and full-file SHA-256", async () => {
  const fixture = makeSignedApk({ versionName: "4.3.1", versionCode: 431 });
  const result = await validateApk(reader(fixture.bytes), fixture.bytes.length, "4.3.1", fixture.certificateSha256);
  assert.equal(result.packageName, "io.github.all2next.vpn");
  assert.equal(result.versionName, "4.3.1");
  assert.equal(result.versionCode, 431);
  assert.equal(result.signatureSha256, fixture.certificateSha256);
  assert.equal(result.sha256, createHash("sha256").update(fixture.bytes).digest("hex"));
  assert.equal(await hashApkFile(reader(fixture.bytes), fixture.bytes.length), result.sha256);

  const tampered = Buffer.from(fixture.bytes);
  const payload = tampered.indexOf(Buffer.alloc(32, 0x41));
  assert.ok(payload > 0);
  tampered[payload] ^= 1;
  await assert.rejects(validateApk(reader(tampered), tampered.length, "4.3.1", fixture.certificateSha256), /apk_signature_invalid/);
  await assert.rejects(validateApk(reader(fixture.bytes), fixture.bytes.length, "4.3.0", fixture.certificateSha256), /apk_version_path_mismatch/);
  await assert.rejects(validateApk(reader(fixture.bytes), fixture.bytes.length, "4.3.1", "0".repeat(64)), /apk_signing_certificate_mismatch/);
  await assert.rejects(validateApk(reader(Buffer.from("PK\x03\x04")), 4, "", fixture.certificateSha256), /apk_file_size_invalid/);
  const wrongPackage = makeSignedApk({ packageName: "com.example.other" });
  await assert.rejects(validateApk(reader(wrongPackage.bytes), wrongPackage.bytes.length, "", wrongPackage.certificateSha256), /apk_package_name_mismatch/);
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
    USERS_DB, runtimePlatform: "linux", APK_STORAGE: createLinuxApkStorage(directory), APK_STORAGE_DIR: directory,
    APK_PUBLIC_BASE_URL: "https://download.example.com", APK_SIGNING_CERT_SHA256: fixture.certificateSha256,
  };

  const uploaded = await uploadApk(env, fixture.bytes);
  assert.equal(uploaded.versionName, "4.3.1");
  assert.equal(uploaded.validationStatus, "verified");
  assert.equal((await readAppUpdateRecord(env)).latestAppVersion, "");
  assert.equal((await env.APK_STORAGE.listObjects()).length, 1);
  assert.equal(await readFile(join(directory, "v4.3.1", "lychee-vpn.apk.sha256"), "utf8"), `${uploaded.sha256}  lychee-vpn.apk\n`);

  const duplicate = await uploadApk(env, fixture.bytes);
  assert.equal(duplicate.alreadyExists, true);
  const changedSameVersion = makeSignedApk({ versionName: "4.3.1", versionCode: 431, payloadByte: 0x42, signerIdentity });
  await assert.rejects(uploadApk(env, changedSameVersion.bytes), /apk_version_content_conflict/);
  assert.equal((await env.APK_STORAGE.listObjects()).length, 1);

  const invalid = Buffer.from(fixture.bytes);
  invalid[invalid.indexOf(Buffer.alloc(32, 0x41))] ^= 1;
  const invalidStart = await beginManagedApkUpload(env, invalid.length);
  const invalidPart = await uploadManagedApkPart(env, invalidStart.uploadSession, 1, new Uint8Array(invalid));
  await assert.rejects(finishManagedApkUpload(env, invalidStart.uploadSession, [invalidPart]), /apk_signature_invalid/);
  assert.deepEqual(await readdir(join(directory, ".uploads")), []);

  const current = await publishManagedApk(env, "4.3.1", false);
  assert.equal(current.downloadUrl, "https://download.example.com/v4.3.1/lychee-vpn.apk");
  assert.equal((await readAppUpdateRecord(env)).managedResourceKey, "v4.3.1/lychee-vpn.apk");
  await assert.rejects(deleteManagedApk(env, "4.3.1"), /apk_current_release_cannot_be_deleted/);

  const older = makeSignedApk({ versionName: "4.3.0", versionCode: 430, signerIdentity });
  await uploadApk(env, older.bytes);
  await assert.rejects(publishManagedApk(env, "4.3.0", false), /version_rollback_confirmation_required/);
  await publishManagedApk(env, "4.3.0", true);
  await deleteManagedApk(env, "4.3.1");
  assert.equal((await env.APK_STORAGE.listObjects()).some((item) => item.key.startsWith("v4.3.1/")), false);
  assert.equal((await readManagedApkInventory(env)).currentVersion, "4.3.0");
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
  const env = { USERS_DB, runtimePlatform: "linux", APK_STORAGE: storage, APK_PUBLIC_BASE_URL: "https://download.example.com",
    APK_SIGNING_CERT_SHA256: fixture.certificateSha256 };
  const token = "test-managed-lock";
  assert.equal(await acquireManagedOperationLock(env, token), true);
  await assert.rejects(writeAppSettings(env, {
    latestAppVersion: "3.0.0", resourceMode: "remote", remoteSourceUrl: "https://example.com/app.apk", cdnEnabled: false,
  }), /app_update_operation_in_progress/);
  await assert.rejects(uploadApk(env, fixture.bytes), /app_update_operation_in_progress/);
  await assert.rejects(deleteManagedApk(env, "4.0.0"), /app_update_operation_in_progress/);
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
  const workflowAsset = makeSignedApk({ versionName: "5.0.1", versionCode: 501, signerIdentity });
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
  const cancelled = await beginManagedApkUpload(env, 100_000);
  await uploadManagedApkPart(env, cancelled.uploadSession, 1, new Uint8Array(100_000));
  await cancelManagedApkUpload(env, cancelled.uploadSession);
  assert.equal(staging.uploads.size, 0);
  const fixture = makeSignedApk({ versionName: "5.0.0", versionCode: 500, payloadSize: APK_UPLOAD_PART_BYTES + 1024, signerIdentity });
  await uploadApk(env, fixture.bytes);
  assert.equal(await staging.head("uploads/stale/lychee-vpn.apk"), null);
  const inventory = await readManagedApkInventory(env);
  assert.equal(inventory.storage.backend, "r2");
  assert.equal(inventory.storage.status, "connected");
  assert.equal(inventory.storage.fileCount, 2);
  assert.equal(inventory.storage.availableBytes, null);
  assert.deepEqual(inventory.files.map((file) => file.key).sort(), [
    "v5.0.0/lychee-vpn.apk", "v5.0.1/lychee-vpn.apk",
  ]);
  assert.ok(inventory.files.every((file) => file.validationStatus === "verified"));
  assert.equal(staging.records.size, 0);

  await publishManagedApk(env, "5.0.1", false);
  assert.equal((await readAppUpdateRecord(env)).managedResourceKey, "v5.0.1/lychee-vpn.apk");
  await deleteManagedApk(env, "5.0.0");
  assert.equal(await objects.head("v5.0.0/lychee-vpn.apk.sha256"), null);
  assert.ok(await objects.head("latest/lychee-vpn.apk"));
});

test("absent Worker R2 bindings report unconfigured without blocking remote downloads", async (t) => {
  const USERS_DB = openSqliteDatabase(":memory:");
  t.after(() => USERS_DB.close());
  await initializeUserSchemaDatabase(USERS_DB);
  const env = { USERS_DB, runtimePlatform: "worker" };
  const inventory = await readManagedApkInventory(env);
  assert.equal(inventory.storage.status, "unconfigured");
  assert.equal(inventory.storage.uploadAvailable, false);
  assert.equal(await beginManagedApkUpload(env, 100_000).catch((error) => error.message), "apk_storage_not_configured");
  await writeAppSettings(env, {
    latestAppVersion: "2.0.0", resourceMode: "remote", remoteSourceUrl: "https://files.example/app.apk", cdnEnabled: false,
  });
  assert.equal((await readAppUpdateRecord(env)).remoteSourceUrl, "https://files.example/app.apk");
});

class FakeR2Bucket {
  constructor() { this.records = new Map(); this.uploads = new Map(); }
  async list({ prefix = "", limit = 1000 } = {}) {
    const objects = [...this.records.entries()].filter(([key]) => key.startsWith(prefix)).slice(0, limit)
      .map(([key, record]) => ({ key, size: record.bytes.length, uploaded: record.uploaded, etag: record.etag }));
    return { objects, truncated: false, cursor: undefined };
  }
  async get(key, options = {}) {
    const record = this.records.get(key);
    if (!record) return null;
    const offset = options.range?.offset ?? 0;
    const length = options.range?.length ?? record.bytes.length;
    const selected = record.bytes.subarray(offset, offset + length);
    return {
      size: record.bytes.length, uploaded: record.uploaded, etag: record.etag,
      body: new ReadableStream({ start(controller) { controller.enqueue(selected.slice()); controller.close(); } }),
      async arrayBuffer() { return selected.slice().buffer; },
      async text() { return selected.toString("utf8"); },
    };
  }
  async head(key) {
    const record = this.records.get(key);
    return record ? { key, size: record.bytes.length, uploaded: record.uploaded, etag: record.etag } : null;
  }
  async put(key, value, options = {}) {
    if (options.onlyIf?.etagDoesNotMatch === "*" && this.records.has(key)) return null;
    const bytes = await toBytes(value);
    const etag = createHash("sha256").update(bytes).digest("hex");
    this.records.set(key, { bytes, etag, uploaded: new Date(), customMetadata: options.customMetadata || {} });
    return { etag };
  }
  async delete(key) { this.records.delete(key); }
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
        return { size: bytes.length, etag: result.etag };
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
