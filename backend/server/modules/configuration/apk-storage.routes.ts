import { ADMIN_MANAGED_APKS_PATH } from "../../../contracts/admin-api.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import {
  APK_UPLOAD_PART_BYTES,
  beginManagedApkUpload, cancelManagedApkUpload, deleteManagedApk, finishManagedApkUpload,
  publishManagedApk, readManagedApkInventory, uploadManagedApkPart, verifyManagedApk, verifyManagedApkUpload,
} from "./apk-storage/apk-storage.application.ts";
import { plainObject } from "../../shared/values.ts";
import type { ManagedStorageSource } from "./settings.types.ts";

export async function handleAdminManagedApks(path: string, request: Request, env: Env) {
  if (!path.startsWith(ADMIN_MANAGED_APKS_PATH)) return null;
  try {
    const source = managedSource(request);
    if (request.method === "GET" && path === ADMIN_MANAGED_APKS_PATH) {
      return json(await readManagedApkInventory(env, source));
    }
    if (request.method === "POST" && path === `${ADMIN_MANAGED_APKS_PATH}/uploads`) {
      const body: unknown = await request.json();
      if (!plainObject(body)) throw new Error("apk_upload_request_invalid");
      return json(await beginManagedApkUpload(env, source, body.size), 201);
    }
    if (request.method === "PUT") {
      const match = path.slice(ADMIN_MANAGED_APKS_PATH.length).match(/^\/uploads\/parts\/(\d+)$/);
      if (!match) return null;
      const contentLength = request.headers.get("content-length");
      if (contentLength && (!/^\d+$/.test(contentLength) || Number(contentLength) > APK_UPLOAD_PART_BYTES)) {
        throw new Error("apk_upload_part_invalid");
      }
      const session = request.headers.get("x-apk-upload-session") || "";
      return json(await uploadManagedApkPart(env, source, session, Number(match[1]), await readBoundedChunk(request)));
    }
    if (request.method === "POST" && path === `${ADMIN_MANAGED_APKS_PATH}/uploads/complete`) {
      const body: unknown = await request.json();
      if (!plainObject(body) || typeof body.uploadSession !== "string" || !Array.isArray(body.parts)) {
        throw new Error("apk_upload_request_invalid");
      }
      return json(await finishManagedApkUpload(env, source, body.uploadSession, body.parts as Array<{ partNumber: number; etag: string }>));
    }
    if (request.method === "POST" && path === ADMIN_MANAGED_APKS_PATH + "/uploads/validate") {
      const body: unknown = await request.json();
      if (!plainObject(body) || typeof body.uploadSession !== "string") throw new Error("apk_upload_request_invalid");
      return json(await verifyManagedApkUpload(env, source, body.uploadSession, request.signal));
    }
    if (request.method === "DELETE" && path === `${ADMIN_MANAGED_APKS_PATH}/uploads`) {
      const body: unknown = await request.json();
      if (!plainObject(body) || typeof body.uploadSession !== "string") throw new Error("apk_upload_request_invalid");
      await cancelManagedApkUpload(env, source, body.uploadSession);
      return json({ ok: true });
    }
    const action = path.slice(ADMIN_MANAGED_APKS_PATH.length)
      .match(/^\/versions\/((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))(?:\/(publish|validate))?$/);
    if (request.method === "POST" && action?.[2] === "validate") {
      return json(await verifyManagedApk(env, source, action[1], request.signal));
    }
    if (request.method === "POST" && action?.[2] === "publish") {
      const body: unknown = await request.json();
      if (!plainObject(body) || typeof body.rollbackConfirmed !== "boolean" ||
          (body.distributionStrategy !== "direct" && body.distributionStrategy !== "cdn_proxy") ||
          (body.expectedCurrentVersion !== undefined && typeof body.expectedCurrentVersion !== "string")) {
        throw new Error("apk_publish_request_invalid");
      }
      const { publication, ...file } = await publishManagedApk(env, source, action[1], body.distributionStrategy,
        body.rollbackConfirmed, body.expectedCurrentVersion);
      return json({ ok: true, file, publication });
    }
    if (request.method === "DELETE" && action && !action[2]) {
      await deleteManagedApk(env, source, action[1]);
      return json({ ok: true });
    }
    return null;
  } catch (error) {
    const message = error instanceof Error ? error.message : "apk_management_failed";
    const validationRequest = request.method === "POST" &&
      (path === `${ADMIN_MANAGED_APKS_PATH}/uploads/validate` ||
        /^\/versions\/[^/]+\/validate$/.test(path.slice(ADMIN_MANAGED_APKS_PATH.length)));
    const status = message.includes("conflict") || message.includes("already_exists") || message.includes("operation_in_progress")
      ? 409
      : message.includes("unavailable") || message.includes("not_configured") || message.includes("space_insufficient")
        ? 503
        : validationRequest && !message.startsWith("apk_") ? 503
        : 400;
    return json({ ok: false, error: message }, status);
  }
}

function managedSource(request: Request): ManagedStorageSource {
  const source = new URL(request.url).searchParams.get("source");
  if (source === "r2" || source === "local_file") return source;
  throw new Error("invalid_resource_source");
}

async function readBoundedChunk(request: Request) {
  if (!request.body) throw new Error("apk_upload_part_invalid");
  const reader = request.body.getReader();
  const contentLength = Number(request.headers.get("content-length"));
  const bytes = new Uint8Array(contentLength > 0 ? contentLength : APK_UPLOAD_PART_BYTES);
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      if (total + value.length > bytes.length) {
        await reader.cancel("apk_upload_part_invalid");
        throw new Error("apk_upload_part_invalid");
      }
      bytes.set(value, total);
      total += value.length;
    }
  } finally { reader.releaseLock(); }
  if (total < 1 || (contentLength && contentLength !== total)) throw new Error("apk_upload_part_invalid");
  return bytes.subarray(0, total);
}
