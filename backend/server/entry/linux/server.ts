import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { mkdir } from "node:fs/promises";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { fileURLToPath, URL as NodeURL } from "node:url";
import { resolve } from "node:path";
import { fetchBackend, scheduledBackend } from "../../app/bootstrap.ts";
import { resolveAdminBasePath } from "../../infrastructure/http/admin-access.ts";
import { normalizeClientIp } from "../../infrastructure/http/client-ip.ts";
import type { BackendExecutionContext, Env } from "../../infrastructure/runtime/env.ts";
import { createLinuxStorage } from "./storage.ts";
import { createLinuxApkStorage } from "./apk-storage.ts";
import { createLinuxR2ApkStorage } from "./r2-apk-storage.ts";

const host = process.env.HOST?.trim() || "127.0.0.1";
const port = Number.parseInt(process.env.PORT || "8788", 10);
const adminPath = process.env.ADMIN_PATH?.trim() || "";
const adminToken = process.env.ADMIN_TOKEN || "";
const dataDirectory = resolve(process.env.LINUX_DATA_DIR || "./data/linux");
const apkStorageDirectory = resolve(process.env.APK_STORAGE_DIR || `${dataDirectory}/apk`);
const workerAdminUrl = process.env.DOWNLOAD_PROXY_WORKER_ADMIN_URL?.trim() || "";
const publicBaseUrl = process.env.DOWNLOAD_PROXY_PUBLIC_BASE_URL?.trim() || (() => {
  try { return workerAdminUrl ? new URL(workerAdminUrl).origin : ""; } catch { return ""; }
})();
const migrationDirectory = process.env.LINUX_MIGRATIONS_DIR
  ? resolve(process.env.LINUX_MIGRATIONS_DIR)
  : fileURLToPath(new NodeURL("./migrations/", import.meta.url));

if (!resolveAdminBasePath(adminPath)) {
  throw new Error("ADMIN_PATH must be 1-128 letters, numbers, underscores, or hyphens");
}
if (!adminToken.trim()) throw new Error("ADMIN_TOKEN must be set before starting the Linux backend");
if (!Number.isInteger(port) || port < 1 || port > 65535) {
  throw new Error("PORT must be an integer between 1 and 65535");
}

const storage = await createLinuxStorage(dataDirectory, migrationDirectory);
if (!process.env.APK_STORAGE_DIR) {
  await mkdir(apkStorageDirectory, { recursive: true, mode: 0o2750 }).catch(() => undefined);
}
const env: Env = {
  ...storage,
  ADMIN_PATH: adminPath,
  ADMIN_TOKEN: adminToken,
  GITHUB_TOKEN: process.env.GITHUB_TOKEN,
  SERVICE_NAME: "vpn-backend",
  CLIENT_TRANSPORT_PRIVATE_KEY: process.env.CLIENT_TRANSPORT_PRIVATE_KEY,
  DOWNLOAD_PROXY_PUBLIC_BASE_URL: publicBaseUrl,
  DOWNLOAD_PROXY_WORKER_ADMIN_URL: workerAdminUrl,
  DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN: process.env.DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN,
  APK_STORAGES: {
    local_file: createLinuxApkStorage(apkStorageDirectory),
    ...(process.env.R2_ACCOUNT_ID?.trim() && process.env.R2_BUCKET?.trim() &&
      process.env.R2_ACCESS_KEY_ID?.trim() && process.env.R2_SECRET_ACCESS_KEY?.trim()
      ? { r2: createLinuxR2ApkStorage({
          accountId: process.env.R2_ACCOUNT_ID.trim(),
          bucket: process.env.R2_BUCKET.trim(),
          stagingBucket: process.env.R2_STAGING_BUCKET?.trim() || undefined,
          accessKeyId: process.env.R2_ACCESS_KEY_ID.trim(),
          secretAccessKey: process.env.R2_SECRET_ACCESS_KEY.trim(),
        }) }
      : {}),
  },
  APK_STORAGE_DIR: apkStorageDirectory,
  APK_PUBLIC_BASE_URL: process.env.APK_PUBLIC_BASE_URL?.trim(),
  R2_ACCOUNT_ID: process.env.R2_ACCOUNT_ID?.trim(),
  R2_BUCKET: process.env.R2_BUCKET?.trim(),
  R2_STAGING_BUCKET: process.env.R2_STAGING_BUCKET?.trim(),
  R2_ACCESS_KEY_ID: process.env.R2_ACCESS_KEY_ID?.trim(),
  R2_SECRET_ACCESS_KEY: process.env.R2_SECRET_ACCESS_KEY?.trim(),
  R2_PUBLIC_BASE_URL: process.env.R2_PUBLIC_BASE_URL?.trim(),
  APK_SIGNING_CERT_SHA256: process.env.APK_SIGNING_CERT_SHA256?.trim(),
  APK_MAX_FILE_BYTES: process.env.APK_MAX_FILE_BYTES?.trim(),
  runtimePlatform: "linux",
};

const pendingTasks = new Set<Promise<unknown>>();
const executionContext = (): BackendExecutionContext => ({
  waitUntil(promise: Promise<unknown>) {
    const task = Promise.resolve(promise);
    pendingTasks.add(task);
    void task.catch((error: unknown) => {
      console.error(JSON.stringify({
        message: "background_task_failed",
        error: error instanceof Error ? error.message : String(error),
      }));
    }).finally(() => pendingTasks.delete(task));
  },
});

function requestFromNode(message: IncomingMessage, signal: AbortSignal) {
  const peerIp = normalizeClientIp(message.socket.remoteAddress);
  const fromLocalProxy = peerIp === "127.0.0.1" || peerIp === "::1";
  const forwardedProto = message.headers["x-forwarded-proto"];
  const proto = fromLocalProxy && (Array.isArray(forwardedProto) ? forwardedProto[0] : forwardedProto)
    ?.split(",", 1)[0].trim().toLowerCase() === "https" ? "https" : "http";
  const authority = message.headers.host || `${host}:${port}`;
  const url = new URL(message.url || "/", `${proto}://${authority}`);
  const headers = new Headers();
  const hopByHopHeaders = new Set([
    "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "te", "trailer", "transfer-encoding", "upgrade", "host", "cf-connecting-ip",
  ]);
  for (const [name, value] of Object.entries(message.headers)) {
    if (value === undefined || hopByHopHeaders.has(name.toLowerCase())) continue;
    if (Array.isArray(value)) value.forEach((item) => headers.append(name, item));
    else headers.set(name, value);
  }
  const clientIp = (fromLocalProxy ? normalizeClientIp(message.headers["cf-connecting-ip"]) : "") || peerIp;
  if (clientIp) headers.set("cf-connecting-ip", clientIp);

  const method = message.method || "GET";
  const hasBody = method !== "GET" && method !== "HEAD";
  const init = {
    method,
    headers,
    signal,
    ...(hasBody ? {
      body: Readable.toWeb(message) as unknown as globalThis.ReadableStream<Uint8Array>,
      duplex: "half" as const,
    } : {}),
  } as RequestInit & { duplex?: "half" };
  return new Request(url, init);
}

async function sendResponse(response: Response, outgoing: ServerResponse) {
  outgoing.statusCode = response.status;
  outgoing.statusMessage = response.statusText;
  for (const [name, value] of response.headers) {
    if (name.toLowerCase() === "set-cookie") continue;
    outgoing.setHeader(name, value);
  }
  const cookies = response.headers.getSetCookie();
  if (cookies.length) outgoing.setHeader("set-cookie", cookies);
  if (!response.body) {
    outgoing.end();
    return;
  }
  await pipeline(
    Readable.fromWeb(response.body as unknown as import("node:stream/web").ReadableStream),
    outgoing,
  );
}

const server = createServer((incoming, outgoing) => {
  const abortController = new AbortController();
  incoming.once("aborted", () => abortController.abort());
  outgoing.once("close", () => { if (!outgoing.writableFinished) abortController.abort(); });
  void (async () => {
    try {
      const request = requestFromNode(incoming, abortController.signal);
      const response = await fetchBackend(request, env, executionContext());
      await sendResponse(response, outgoing);
    } catch (error) {
      if (outgoing.destroyed) return;
      console.error(JSON.stringify({
        message: "linux_http_request_failed",
        error: error instanceof Error ? error.name : "Error",
      }));
      if (!outgoing.headersSent) {
        outgoing.statusCode = 500;
        outgoing.setHeader("content-type", "application/json; charset=utf-8");
        outgoing.end('{"error":"internal_error"}');
      } else {
        outgoing.destroy();
      }
    }
  })();
});

server.on("clientError", (_error, socket) => {
  socket.end("HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n");
});

async function runScheduledCleanup() {
  const tasks: Promise<unknown>[] = [];
  const context: BackendExecutionContext = {
    waitUntil(promise: Promise<unknown>) { tasks.push(Promise.resolve(promise)); },
  };
  scheduledBackend(env, context);
  await Promise.allSettled(tasks);
}

function millisecondsUntilNextCleanup() {
  const now = new Date();
  const next = new Date(now);
  next.setUTCHours(19, 0, 0, 0);
  if (next.getTime() <= now.getTime()) next.setUTCDate(next.getUTCDate() + 1);
  return next.getTime() - now.getTime();
}

let cleanupTimer: NodeJS.Timeout;
function scheduleCleanup() {
  cleanupTimer = setTimeout(() => {
    void runScheduledCleanup()
      .catch((error: unknown) => {
        console.error(JSON.stringify({
          message: "scheduled_cleanup_failed",
          error: error instanceof Error ? error.message : String(error),
        }));
      })
      .finally(scheduleCleanup);
  }, millisecondsUntilNextCleanup());
  cleanupTimer.unref();
}

server.listen(port, host, () => {
  console.info(JSON.stringify({
    message: "linux_backend_started",
    service: env.SERVICE_NAME,
    host,
    port,
    dataDirectory,
  }));
  scheduleCleanup();
});

let shuttingDown = false;
async function shutdown(signal: string) {
  if (shuttingDown) return;
  shuttingDown = true;
  clearTimeout(cleanupTimer);
  console.info(JSON.stringify({ message: "linux_backend_stopping", signal }));
  await new Promise<void>((resolveClose) => server.close(() => resolveClose()));
  await Promise.allSettled([...pendingTasks]);
  storage.close();
  process.exitCode = 0;
}

process.once("SIGINT", () => { void shutdown("SIGINT"); });
process.once("SIGTERM", () => { void shutdown("SIGTERM"); });
