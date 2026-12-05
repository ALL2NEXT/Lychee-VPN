import assert from "node:assert/strict";
import { createHash, pbkdf2Sync, randomBytes, randomUUID } from "node:crypto";
import { readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { Miniflare, Response as MiniflareResponse, convertV4MiniflareOptions } from "miniflare";

export const workerOrigin = "https://worker.test";
export const adminPath = "/local-admin/api";
export const testPassword = "fictitious test passphrase 481";
export const deviceIdFor = (value) => createHash("sha256").update(value).digest("hex");
export const sha256 = (value) => createHash("sha256").update(value).digest("base64url");

export function setupWorker(t, options = {}) {
  const buildDir = fileURLToPath(new URL("../../.wrangler/build/", import.meta.url));
  const assets = readdirSync(buildDir).filter((name) => /\.(html|css|client\.js)$/.test(name));
  const adminToken = randomBytes(32).toString("base64url");
  const mailToken = randomBytes(32).toString("base64url");
  const delivered = [];
  const mailEnabled = options.mail !== false;
  const mf = new Miniflare(convertV4MiniflareOptions({
    cf: false, modulesRoot: buildDir,
    modules: [
      { type: "ESModule", path: join(buildDir, "serverless.js") },
      ...assets.map((name) => ({ type: "Text", path: join(buildDir, name) })),
    ],
    compatibilityDate: "2026-08-14", compatibilityFlags: ["nodejs_compat"],
    kvNamespaces: ["CONFIG"], d1Databases: ["USERS_DB", ...(options.tiered ? ["SUBSCRIPTIONS_DB"] : [])],
    bindings: {
      ADMIN_PATH: "local-admin", ADMIN_TOKEN: adminToken,
      ...(mailEnabled ? {
        AUTH_MAIL_ENDPOINT: "https://mailer.test/send", AUTH_MAIL_FROM: "app@example.test",
        AUTH_MAIL_TOKEN: mailToken, AUTH_EMAIL_CODE_SECRET: randomBytes(32).toString("base64url"),
      } : {}),
      ...options.bindings,
    },
    outboundService: async (request) => {
      assert.equal(new URL(request.url).pathname, "/send");
      assert.equal(request.headers.get("authorization"), `Bearer ${mailToken}`);
      const body = await request.json();
      const code = /\b\d{8}\b/.exec(body.text)?.[0];
      delivered.push({ email: body.to[0], code, subject: body.subject });
      return new MiniflareResponse(JSON.stringify({ accepted: true }), { headers: { "content-type": "application/json" } });
    },
  }));
  t.after(() => mf.dispose());
  const fetcher = (url, init) => mf.dispatchFetch(url, init);
  return { mf, fetcher, delivered, adminToken };
}

export async function testKey() {
  const pair = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
  const { kty, crv, x, y } = await crypto.subtle.exportKey("jwk", pair.publicKey);
  return { header: { typ: "dpop+jwt", alg: "ES256", jwk: { kty, crv, x, y } }, privateKey: pair.privateKey };
}

export async function proof(key, url, { method = "GET", body, token, nonce, claims } = {}) {
  const { origin, pathname, search } = new URL(url);
  const encode = (data) => Buffer.from(JSON.stringify(data)).toString("base64url");
  const header = encode(key.header);
  const payload = encode({
    jti: randomUUID(), iat: Math.floor(Date.now() / 1000), htm: method, htu: origin + pathname,
    ath: token && sha256(token), nonce, qsh: sha256(search), bht: sha256(body === undefined ? "" : JSON.stringify(body)),
    ...claims,
  });
  const signature = await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, key.privateKey,
    Buffer.from(header + "." + payload));
  return header + "." + payload + "." + Buffer.from(signature).toString("base64url");
}

export function client(fetcher, { origin = workerOrigin, adminToken, ip = "192.0.2.65" } = {}) {
  return async function call(path, options = {}) {
    const { method = "GET", body, admin, session, key, nonce, refreshToken, headers = {}, status } = options;
    const url = origin + path;
    const token = refreshToken || session?.accessToken;
    const signer = key || session?.key;
    const response = await fetcher(url, {
      method,
      headers: {
        "CF-Connecting-IP": ip,
        ...(body === undefined ? {} : { "content-type": "application/json" }),
        ...(admin ? { authorization: "Bearer " + adminToken } : {}),
        ...(session ? { authorization: "DPoP " + session.accessToken } : {}),
        ...(signer ? { DPoP: await proof(signer, url, { method, body, token, nonce }) } : {}),
        ...headers,
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    const content = await response.text();
    if (status !== undefined) assert.equal(response.status, status, `${method} ${path}: ${response.status}`);
    return {
      response,
      data: response.headers.get("content-type")?.includes("application/json") ? JSON.parse(content) : content,
    };
  };
}

export async function enroll(call, purpose, credentials, key, status = 200) {
  const { deviceId, email } = credentials;
  const { data } = await call("/api/auth/challenge", { method: "POST", body: { deviceId, email, purpose }, status: 200 });
  const response = await call("/api/account/" + purpose, {
    method: "POST", body: { ...credentials, challenge: data.challenge }, key, nonce: data.challenge, status,
  });
  return { ...response, session: { ...response.data, key } };
}

export function refresh(call, session, status = 200, key = session.key) {
  return call("/api/auth/refresh", {
    method: "POST", body: { refreshToken: session.refreshToken }, refreshToken: session.refreshToken, key, status: status ?? undefined,
  });
}

export async function emailCode(call, delivered, email, purpose = "register", status = 202) {
  const previous = delivered.length;
  await call("/api/auth/email/send-code", { method: "POST", body: { email, purpose }, status });
  if (status !== 202) return;
  for (let n = 0; n < 100; n++) {
    const match = delivered.slice(previous).find((item) => item.email === email && item.code);
    if (match) return match.code;
    await new Promise((resolve) => setTimeout(resolve, 10));
  }
  throw new Error("mock_email_not_delivered");
}

export async function seedLegacy(db, email, { password = testPassword, uid = randomUUID(), deviceId, appVersion = "1.2.0" } = {}) {
  const salt = randomBytes(16);
  const hash = pbkdf2Sync(password, salt, 100_000, 32, "sha256");
  const passwordHash = `pbkdf2-sha256$100000$${salt.toString("base64")}$${hash.toString("base64")}`;
  const timestamp = new Date().toISOString();
  await db.prepare("INSERT INTO users_mb (uid, nickname, email, password_hash, created_at) VALUES (?, ?, ?, ?, ?)")
    .bind(uid, "Existing", email, passwordHash, timestamp).run();
  if (deviceId) {
    await db.prepare(`INSERT INTO user_devices_mb (user_id, device_id, app_version, created_at, last_seen_at)
      SELECT id, ?, ?, ?, ? FROM users_mb WHERE uid = ?`).bind(deviceId, appVersion, timestamp, timestamp, uid).run();
  }
  return uid;
}
