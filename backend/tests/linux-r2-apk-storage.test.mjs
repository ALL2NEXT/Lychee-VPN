import assert from "node:assert/strict";
import test from "node:test";
import {
  AbortMultipartUploadCommand, CompleteMultipartUploadCommand, CreateMultipartUploadCommand,
  DeleteObjectCommand, GetObjectCommand, HeadBucketCommand, HeadObjectCommand,
  ListMultipartUploadsCommand, ListObjectsV2Command, PutObjectCommand, UploadPartCommand,
} from "@aws-sdk/client-s3";
import { createLinuxR2ApkStorage } from "../server/entry/linux/r2-apk-storage.ts";

const config = {
  accountId: "test-account", bucket: "release-bucket", stagingBucket: "private-staging",
  accessKeyId: "test-key", secretAccessKey: "test-secret",
};
const lastModified = new Date("2026-12-01T01:02:03.000Z");
const releaseKey = "v1.2.3/lychee-vpn.apk";
const objectMetadata = (size, etag = '"r2-object-etag"') => ({ ContentLength: size, ETag: etag, LastModified: lastModified });
const body = (bytes) => ({
  async transformToByteArray() { return Uint8Array.from(bytes); },
  async *[Symbol.asyncIterator]() { yield Uint8Array.from(bytes); },
  async cancel() {},
});

function fakeClient(handler) {
  const calls = [];
  return {
    calls,
    client: { async send(command) { calls.push(command); return handler(command); } },
  };
}

test("Linux R2 adapter reports bucket status and preserves metadata identity on ranged reads", async () => {
  const bytes = Uint8Array.from({ length: 64 }, (_, index) => index);
  const metadata = objectMetadata(bytes.length);
  const validation = { policy: "apk-validation-v1", identity: "r2-s3-v1:test", result: { sha256: "a".repeat(64) } };
  const fake = fakeClient(async (command) => {
    if (command instanceof HeadBucketCommand) return {};
    if (command instanceof HeadObjectCommand) {
      if (command.input.Key === `${releaseKey}.validation`) return { Metadata: { validation: JSON.stringify(validation) } };
      return metadata;
    }
    if (command instanceof ListObjectsV2Command) return {
      Contents: [{ Key: releaseKey, Size: bytes.length, ETag: metadata.ETag, LastModified: lastModified }],
    };
    if (command instanceof GetObjectCommand) {
      const [, startText, endText] = /bytes=(\d+)-(\d+)/.exec(command.input.Range) || [];
      const start = Number(startText);
      const end = Number(endText);
      return { ...metadata, ContentLength: end - start + 1, Body: body(bytes.subarray(start, end + 1)) };
    }
    throw new Error(`unexpected ${command.constructor.name}`);
  });
  const storage = createLinuxR2ApkStorage(config, fake.client);

  assert.deepEqual(await storage.getStatus(), {
    backend: "r2", status: "connected", uploadAvailable: true, availableBytes: null, message: "",
  });
  const [listed] = await storage.listObjects();
  assert.equal(listed.key, releaseKey);
  assert.equal(listed.identityScheme, "r2-s3-v1");
  assert.deepEqual(listed.validation, validation);

  const exactRange = await storage.readRange(releaseKey, 11, 7, listed, true);
  assert.deepEqual([...exactRange], [...bytes.subarray(11, 18)]);
  const rangeCall = fake.calls.filter((command) => command instanceof GetObjectCommand).at(-1);
  assert.equal(rangeCall.input.Bucket, config.bucket);
  assert.equal(rangeCall.input.IfMatch, metadata.ETag);
  assert.equal(rangeCall.input.Range, "bytes=11-17");
});

test("Linux R2 validation checkpoints use conditional writes and preserve compare-and-swap behavior", async () => {
  let checkpointMetadata = null;
  let checkpointBody = "";
  const fake = fakeClient(async (command) => {
    if (command instanceof HeadObjectCommand) return checkpointMetadata;
    if (command instanceof PutObjectCommand && command.input.Key.endsWith(".validation-work")) {
      if (!checkpointMetadata && command.input.IfNoneMatch === "*") {
        const error = new Error("condition failed"); error.name = "PreconditionFailed"; throw error;
      }
      if (checkpointMetadata && command.input.IfMatch !== checkpointMetadata.ETag) {
        const error = new Error("condition failed"); error.name = "PreconditionFailed"; throw error;
      }
      checkpointBody = typeof command.input.Body === "string" ? command.input.Body : "";
      checkpointMetadata = { ETag: '"checkpoint-2"', ContentLength: checkpointBody.length };
      return {};
    }
    if (command instanceof GetObjectCommand) return { Body: body(new TextEncoder().encode('{"checkedBytes":8192}')) };
    if (command instanceof DeleteObjectCommand) { checkpointMetadata = null; return {}; }
    throw new Error(`unexpected ${command.constructor.name}`);
  });
  const storage = createLinuxR2ApkStorage(config, fake.client);
  const checkpoint = storage.validationCheckpoint("apk-stage:uploads/123e4567-e89b-42d3-a456-426614174000/lychee-vpn.apk");

  assert.equal(await checkpoint.write({ checkedBytes: 4096 }, null), false);
  assert.equal(fake.calls.find((command) => command instanceof PutObjectCommand).input.IfNoneMatch, "*");
  checkpointMetadata = { ETag: '"checkpoint-1"', ContentLength: 22 };
  assert.deepEqual(await checkpoint.read(), { data: { checkedBytes: 8192 }, etag: '"checkpoint-1"' });
  assert.equal(await checkpoint.write({ checkedBytes: 8192 }, '"checkpoint-1"'), true);
  const writes = fake.calls.filter((command) => command instanceof PutObjectCommand);
  assert.equal(writes.at(-1).input.IfMatch, '"checkpoint-1"');
  assert.equal(JSON.parse(checkpointBody).checkedBytes, 8192);
  await checkpoint.clear();
  assert.equal(checkpointMetadata, null);
});

test("Linux R2 adapter creates a private multipart upload and verifies its completed size", async () => {
  const size = 64 * 1024;
  const fake = fakeClient(async (command) => {
    if (command instanceof ListMultipartUploadsCommand) return { Uploads: [] };
    if (command instanceof ListObjectsV2Command) return { Contents: [] };
    if (command instanceof CreateMultipartUploadCommand) return { UploadId: "multipart-upload-id" };
    if (command instanceof UploadPartCommand) return { ETag: '"part-1"' };
    if (command instanceof CompleteMultipartUploadCommand) return {};
    if (command instanceof HeadObjectCommand) return objectMetadata(size, '"finished-upload"');
    if (command instanceof AbortMultipartUploadCommand || command instanceof DeleteObjectCommand) return {};
    throw new Error(`unexpected ${command.constructor.name}`);
  });
  const storage = createLinuxR2ApkStorage(config, fake.client);
  const session = await storage.beginUpload(size);
  const part = await storage.uploadPart(session, 1, new Uint8Array(size));
  await storage.finishUpload(session, [{ partNumber: 1, etag: part }]);

  const create = fake.calls.find((command) => command instanceof CreateMultipartUploadCommand);
  const uploadPart = fake.calls.find((command) => command instanceof UploadPartCommand);
  const complete = fake.calls.find((command) => command instanceof CompleteMultipartUploadCommand);
  assert.equal(create.input.Bucket, config.stagingBucket);
  assert.match(create.input.Key, /^uploads\/[0-9a-f-]{36}\/lychee-vpn\.apk$/);
  assert.equal(uploadPart.input.Bucket, config.stagingBucket);
  assert.equal(uploadPart.input.PartNumber, 1);
  assert.equal(complete.input.MultipartUpload.Parts[0].ETag, part);
  assert.equal(storage.stagingKey(session).startsWith("apk-stage:uploads/"), true);
});
