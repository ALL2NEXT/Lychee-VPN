import { ADMIN_MANAGED_APKS_PATH } from "../../../contracts/admin-api.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import {
  APK_UPLOAD_PART_BYTES,
  beginManagedApkUpload, cancelManagedApkUpload, deleteManagedApk, finishManagedApkUpload,
  publishManagedApk, readManagedApkInventory, uploadManagedApkPart,
} from "./apk-storage/apk-storage.application.ts";
import { plainObject } from "../../shared/values.ts";

export async function handleAdminManagedApks(path: string, request: Request, env: Env) {
  if (!path.startsWith(ADMIN_MANAGED_APKS_PATH)) return null;
  if (request.method === "GET" && path === ADMIN_MANAGED_APKS_PATH) {
    return json(await readManagedApkInventory(env));
  }
  try {
    if (request.method === "POST" && path === `${ADMIN_MANAGED_APKS_PATH}/uploads`) {
      const body: unknown = await request.json();
      if (!plainObject(body)) throw new Error("apk_upload_request_invalid");
      return json(await beginManagedApkUpload(env, body.size), 201);
    }
    if (request.method === "PUT") {
      const match = path.slice(ADMIN_MANAGED_APKS_PATH.length).match(/^\/uploads\/parts\/(\d+)$/);
      if (!match) return null;
      const contentLength = request.headers.get("content-length");
      if (contentLength && (!/^\d+$/.test(contentLength) || Number(contentLength) > APK_UPLOAD_PART_BYTES)) {
        throw new Error("apk_upload_part_invalid");
      }
      const session = request.headers.get("x-apk-upload-session") || "";
      return json(await uploadManagedApkPart(env, session, Number(match[1]), await readBoundedChunk(request)));
    }
    if (request.method === "POST" && path === `${ADMIN_MANAGED_APKS_PATH}/uploads/complete`) {
      const body: unknown = await request.json();
      if (!plainObject(body) || typeof body.uploadSession !== "string" || !Array.isArray(body.parts)) {
        throw new Error("apk_upload_request_invalid");
      }
      return json(await finishManagedApkUpload(env, body.uploadSession, body.parts as Array<{ partNumber: number; etag: string }>), 201);
    }
    if (request.method === "DELETE" && path === `${ADMIN_MANAGED_APKS_PATH}/uploads`) {
      const body: unknown = await request.json();
      if (!plainObject(body) || typeof body.uploadSession !== "string") throw new Error("apk_upload_request_invalid");
      await cancelManagedApkUpload(env, body.uploadSession);
      return json({ ok: true });
    }
    const publish = path.slice(ADMIN_MANAGED_APKS_PATH.length).match(/^\/versions\/((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))\/publish$/);
    if (request.method === "POST" && publish) {
      const body: unknown = await request.json();
      if (!plainObject(body) || typeof body.rollbackConfirmed !== "boolean") throw new Error("apk_publish_request_invalid");
      return json({ ok: true, file: await publishManagedApk(env, publish[1], body.rollbackConfirmed) });
    }
    const deletion = path.slice(ADMIN_MANAGED_APKS_PATH.length).match(/^\/versions\/((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))$/);
    if (request.method === "DELETE" && deletion) {
      await deleteManagedApk(env, deletion[1]);
      return json({ ok: true });
    }
    return null;
  } catch (error) {
    const message = error instanceof Error ? error.message : "apk_management_failed";
    const status = message.includes("conflict") || message.includes("already_exists") || message.includes("operation_in_progress")
      ? 409
      : message.includes("unavailable") || message.includes("not_configured") || message.includes("space_insufficient")
        ? 503
        : 400;
    return json({ ok: false, error: message }, status);
  }
}

async function readBoundedChunk(request: Request) {
  if (!request.body) throw new Error("apk_upload_part_invalid");
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.length;
      if (total > APK_UPLOAD_PART_BYTES) {
        await reader.cancel("apk_upload_part_invalid");
        throw new Error("apk_upload_part_invalid");
      }
      chunks.push(value);
    }
  } finally { reader.releaseLock(); }
  if (total < 1) throw new Error("apk_upload_part_invalid");
  const bytes = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
  return bytes;
}
