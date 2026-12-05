import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import test from "node:test";
import { SYSTEM_LOG_SETTINGS_KEY } from "../server/modules/system-log/system-log-settings.repository.ts";
import {
  adminPath, client, deviceIdFor, emailCode, enroll, proof, refresh, seedLegacy, setupWorker, sha256,
  testKey, testPassword, workerOrigin,
} from "./helpers/auth.mjs";

test("Worker 会话认证、设备签名、实时授权与刷新轮换", async (t) => {
  const { fetcher, mf, adminToken } = setupWorker(t);
  const call = client(fetcher, { adminToken });
  await call("/health", { status: 200 });
  const db = await mf.getD1Database("USERS_DB");
  const deviceId = deviceIdFor("primary");
  const email = "legacy@example.test";
  const uid = await seedLegacy(db, email, { deviceId });
  const victimUid = await seedLegacy(db, "other@example.test", { deviceId: deviceIdFor("other") });
  const key = await testKey();
  const otherKey = await testKey();
  const credentials = { deviceId, email, password: testPassword, appVersion: "3.0.0", model: "test device" };
  let session, second;

  await t.test("旧设备记录不允许访问受保护路由，也不能走无密码注册", async () => {
    for (const [method, path] of [
      ["GET", "/api/client"], ["GET", "/api/subscription/7"], ["GET", "/api/client/notifications"],
      ["POST", "/api/client/notifications/1/read"], ["POST", "/api/client/notifications/read-all"],
      ["POST", "/api/account/sync"], ["PATCH", "/api/account/profile"], ["POST", "/api/account/activate-vip"],
      ["POST", "/api/account/delete"], ["POST", "/api/account/report"], ["POST", "/api/account/security-report"],
      ["GET", "/api/auth/sessions"], ["POST", "/api/auth/logout-all"],
    ]) {
      await call(path + "?deviceId=" + deviceId, {
        method, body: method === "GET" ? undefined : { deviceId, uid }, status: 401,
      });
    }
    await call("/api/account/register", { method: "POST", body: { deviceId }, status: 400 });
    await call("/api/account/login", { method: "POST", body: { deviceId, email }, status: 401 });
  });

  await t.test("密码验证后保留 UID 并升级哈希，错误响应不区分未知邮箱", async () => {
    const wrong = { ...credentials, password: "incorrect-password" };
    const [known, unknown] = await Promise.all([
      enroll(call, "login", wrong, key, 401),
      enroll(call, "login", { ...wrong, email: "unknown@example.test" }, key, 401),
    ]);
    assert.deepEqual(known.data, unknown.data);
    session = (await enroll(call, "login", credentials, key)).session;
    assert.equal(session.account.uid, uid);
    assert.equal(session.tokenType, "DPoP");
    assert.equal(Buffer.from(session.accessToken, "base64url").length, 32);
    assert.equal(Buffer.from(session.refreshToken, "base64url").length, 32);
    const row = await db.prepare(`SELECT u.password_hash, s.access_token_hash, s.refresh_token_hash
      FROM users_mb u JOIN user_sessions_mb s ON s.user_id = u.id WHERE s.id = ?`).bind(session.sessionId).first();
    assert.match(row.password_hash, /^pbkdf2-sha256-nfc\$600000\$/);
    assert.equal(row.access_token_hash, sha256(session.accessToken));
    assert.equal(row.refresh_token_hash, sha256(session.refreshToken));
  });

  await t.test("认证上下文绑定目标账户和设备，校验 DPoP 请求内容与重放", async () => {
    await call("/api/client", { session: { ...session, accessToken: randomBytes(32).toString("base64url") }, status: 401 });
    await call("/api/client", { session, key: otherKey, status: 401 });
    await call(adminPath + "/users", { session, status: 401 });
    const path = "/api/account/profile";
    const method = "PATCH";
    const body = { nickname: "Own profile", uid: victimUid, deviceId: deviceIdFor("other"), userId: 2 };
    const signed = await proof(key, workerOrigin + path, { method, body, token: session.accessToken });
    const altered = await call(path, { method, body: { ...body, nickname: "modified" }, session, headers: { DPoP: signed }, status: 401 });
    assert.equal(altered.data.error, "invalid_dpop_proof");
    const attempts = await Promise.all(Array.from({ length: 2 }, () => call(path, { method, body, session, headers: { DPoP: signed } })));
    assert.deepEqual(attempts.map((result) => result.response.status).sort(), [200, 401]);
    assert.equal(attempts.find((result) => result.response.status === 200).data.account.uid, uid);
    assert.equal((await db.prepare("SELECT nickname FROM users_mb WHERE uid = ?").bind(victimUid).first()).nickname, "Existing");
    const stale = await proof(key, workerOrigin + "/api/client", {
      token: session.accessToken, claims: { iat: Math.floor(Date.now() / 1000) - 300 },
    });
    await call("/api/client", { session, headers: { DPoP: stale }, status: 401 });
    const signedQuery = await proof(key, workerOrigin + "/api/client?refresh=1", { token: session.accessToken });
    await call("/api/client?refresh=2", { session, headers: { DPoP: signedQuery }, status: 401 });
    await call(adminPath + "/state", { method: "PUT", admin: true, status: 200, body: {
      subscriptionGroups: [{ id: "vip", name: "VIP", allowedMembershipTypes: ["vip"],
        subscriptions: [{ id: "7", name: "VIP", sourceType: "content", content: "vless://credential@node.test:443#member" }] }],
    } });
    await call("/api/subscription/7?vipActive=true", { session, status: 403 });
  });

  await t.test("挑战仅消费一次且访问到期可以续签；刷新重复报文不撤销胜出的凭据", async () => {
    const { data } = await call("/api/auth/challenge", { method: "POST", body: { ...credentials, purpose: "login" }, status: 200 });
    const body = { ...credentials, challenge: data.challenge };
    const responses = await Promise.all(Array.from({ length: 2 }, () =>
      call("/api/account/login", { method: "POST", body, key, nonce: data.challenge })));
    assert.deepEqual(responses.map((result) => result.response.status).sort(), [200, 401]);
    session = { ...responses.find((result) => result.response.status === 200).data, key };
    await db.prepare("UPDATE user_sessions_mb SET access_expires_at = '2000-01-01T00:00:00.000Z' WHERE id = ?")
      .bind(session.sessionId).run();
    await call("/api/client", { session, status: 401 });
    await refresh(call, session, 401, otherKey);
    const path = "/api/auth/refresh";
    const rtBody = { refreshToken: session.refreshToken };
    const signed = await proof(key, workerOrigin + path, { method: "POST", body: rtBody, token: session.refreshToken });
    const attempts = await Promise.all(Array.from({ length: 2 }, () =>
      call(path, { method: "POST", body: rtBody, headers: { DPoP: signed } })));
    assert.deepEqual(attempts.map((result) => result.response.status).sort(), [200, 401]);
    const replacement = { ...attempts.find((result) => result.response.status === 200).data, key };
    assert.notEqual(replacement.refreshToken, session.refreshToken);
    assert.equal(replacement.sessionId, session.sessionId);
    assert.equal(replacement.absoluteExpiresAt, session.absoluteExpiresAt);
    await call("/api/client", { session: replacement, status: 200 });
    await refresh(call, session, 401); // A new valid proof demonstrates refresh-token reuse.
    await call("/api/client", { session: replacement, status: 401 });
    const audit = await call(`${adminPath}/users/${uid}/auth`, { admin: true, status: 200 });
    assert.ok(audit.data.events.some((event) => event.event === "refresh_reuse"));
  });

  await t.test("并发轮换中有新签名的旧凭据重用会撤销整个家族", async () => {
    session = (await enroll(call, "login", credentials, key)).session;
    const responses = await Promise.all([
      refresh(call, session, null),
      refresh(call, session, null),
    ]);
    const first = responses.find((response) => response.response.status === 200);
    assert.ok(first);
    assert.equal(responses.filter((response) => response.response.status === 401).length, 1);
    await call("/api/client", { session: { ...first.data, key }, status: 401 });
  });

  await t.test("设备恢复使用密码换绑，管理员和客户端能够撤销作用域内的会话", async () => {
    session = (await enroll(call, "login", credentials, key)).session;
    const replacementKey = await testKey();
    second = (await enroll(call, "login", { ...credentials, deviceId: deviceIdFor("second") }, otherKey)).session;
    const recovered = (await enroll(call, "login", credentials, replacementKey)).session;
    await call("/api/client", { session, status: 401 });
    const { data } = await call("/api/auth/sessions", { session: recovered, status: 200 });
    assert.equal(data.sessions.length, 2);
    assert.equal(data.sessions.find((item) => item.current).id, recovered.sessionId);
    await call("/api/auth/sessions/" + second.sessionId, { method: "DELETE", session: recovered, status: 200 });
    await call("/api/client", { session: second, status: 401 });
    await call(`${adminPath}/devices/${deviceId}/auth`, { method: "DELETE", admin: true, status: 200 });
    await call("/api/client", { session: recovered, status: 401 });
    await enroll(call, "login", { ...credentials, email: "other@example.test" }, key, 403);
  });

  await t.test("详细日志只保留元数据；账户和设备封禁实时停用会话", async () => {
    const kv = await mf.getKVNamespace("CONFIG");
    await kv.put(SYSTEM_LOG_SETTINGS_KEY, JSON.stringify({ categories: { request: true },
      details: { requestUrl: true, requestHeaders: true, requestBody: true, responseBody: true, responseHeaders: true } }));
    session = (await enroll(call, "login", credentials, key)).session;
    await call("/api/client", { session, status: 200 });
    await call(`${adminPath}/users/${uid}/ban`, { admin: true, method: "POST", status: 200 });
    await call("/api/client", { session, status: 401 });
    await call(`${adminPath}/users/${uid}/ban`, { admin: true, method: "DELETE", status: 200 });
    await call("/api/client", { session, status: 401 });
    const rows = await db.prepare("SELECT content FROM system_log_payload_parts_mb").all();
    assert.ok(rows.results.length > 0);
    const capture = rows.results.map((row) => row.content).join("");
    for (const credential of [testPassword, session.accessToken, session.refreshToken, adminToken]) {
      assert.equal(capture.includes(credential), false);
    }
    assert.doesNotMatch(capture, /"dpop"|"authorization"/i);
  });
});

test("邮箱所有权、密码重置与更改、设备上限、退出及认证限流", async (t) => {
  const { fetcher, mf, delivered, adminToken } = setupWorker(t, { bindings: { AUTH_MAX_DEVICES: "2" } });
  const call = client(fetcher, { adminToken });
  const email = "new@example.test";
  const deviceId = deviceIdFor("new");
  const credentials = { deviceId, email, password: testPassword };
  const key = await testKey();
  await call("/health", { status: 200 });
  const db = await mf.getD1Database("USERS_DB");
  const emailCodeValue = await emailCode(call, delivered, email).catch(async (error) => {
    const stored = await db.prepare("SELECT count(*) AS n FROM auth_email_codes_mb").first("n");
    const events = (await db.prepare("SELECT event FROM auth_events_mb").all()).results;
    throw new Error(`${error.message}; code rows=${stored}; events=${events.map((item) => item.event)}`);
  });
  await enroll(call, "register", { ...credentials, emailCode: "1234567" }, key, 400);
  const { session } = await enroll(call, "register", { ...credentials, emailCode: emailCodeValue }, key);
  assert.equal(session.account.emailVerified, true);
  await enroll(call, "register", { ...credentials, emailCode: emailCodeValue }, key, 400);
  const another = (await enroll(call, "login", { ...credentials, deviceId: deviceIdFor("new-second") }, await testKey())).session;
  const limited = await enroll(call, "login", { ...credentials, deviceId: deviceIdFor("new-third") }, await testKey(), 403);
  assert.equal(limited.data.error, "device_limit_reached");
  await call("/api/auth/logout", { method: "POST", session: another, status: 200 });
  await call("/api/client", { session: another, status: 401 });
  let active = (await enroll(call, "login", { ...credentials, deviceId: deviceIdFor("new-third") }, await testKey())).session;
  await call("/api/auth/logout-all", { method: "POST", session, status: 200 });
  await call("/api/client", { session, status: 401 });
  await call("/api/client", { session: active, status: 401 });
  active = (await enroll(call, "login", credentials, key)).session;

  const resetCode = await emailCode(call, delivered, email, "reset");
  const missing = await call("/api/auth/email/send-code", {
    method: "POST", body: { email: "none@example.test", purpose: "reset" }, status: 202,
  });
  assert.deepEqual(missing.data, { ok: true, accepted: true });
  const resetPassword = "recovery test passphrase 922";
  const reset = { email, code: resetCode, newPassword: resetPassword };
  const attempts = await Promise.all([call("/api/auth/password/reset", { method: "POST", body: reset }),
    call("/api/auth/password/reset", { method: "POST", body: reset })]);
  assert.deepEqual(attempts.map(({ response }) => response.status).sort(), [200, 400]);
  await call("/api/client", { session: active, status: 401 });
  active = (await enroll(call, "login", { ...credentials, password: resetPassword }, key)).session;
  await call("/api/auth/password/change", {
    method: "POST", body: { currentPassword: resetPassword, newPassword: "passwordpassword" }, session: active, status: 400,
  });
  await call("/api/auth/password/change", {
    method: "POST", body: { currentPassword: resetPassword, newPassword: testPassword }, session: active, status: 200,
  });
  await refresh(call, active, 401);
  await call("/api/client", { session: active, status: 401 });
  for (let n = 0; n < 4; n++) {
    const { response } = await call("/api/auth/email/send-code", {
      method: "POST", body: { email: "limited@example.test", purpose: "reset" }, status: n < 3 ? 202 : 429,
    });
    if (n === 3) assert.ok(Number(response.headers.get("retry-after")) > 0);
  }
  assert.equal(await db.prepare("SELECT count(*) AS count FROM auth_email_codes_mb WHERE email = ?").bind(email).first("count"), 0);
});

test("未配置邮件服务时不发送也不接受邮件凭据", async (t) => {
  const { fetcher, mf } = setupWorker(t, { mail: false });
  const call = client(fetcher);
  const email = "disabled-mail@example.test";
  await call("/health", { status: 200 });
  await seedLegacy(await mf.getD1Database("USERS_DB"), email);
  const credentials = { email, deviceId: deviceIdFor("disabled-mail"), password: testPassword };
  await call("/api/auth/email/send-code", { method: "POST", body: { email, purpose: "reset" }, status: 503 });
  await enroll(call, "register", { ...credentials, emailCode: "12345678" }, await testKey(), 503);
  const { session } = await enroll(call, "login", credentials, await testKey());
  assert.equal(session.account.emailVerified, false);
  await call("/api/auth/email/verify", { method: "POST", session, body: { code: "12345678" }, status: 503 });
});

test("旧账户可验证邮箱，重用告警仅发给已验证的邮箱", async (t) => {
  const { fetcher, mf, delivered } = setupWorker(t);
  const call = client(fetcher);
  await call("/health", { status: 200 });
  const email = "verified-legacy@example.test";
  await seedLegacy(await mf.getD1Database("USERS_DB"), email);
  const key = await testKey();
  const { session } = await enroll(call, "login", { email, deviceId: deviceIdFor("verify-existing"), password: testPassword }, key);
  assert.equal(session.account.emailVerified, false);
  await call("/api/auth/email/verification-code", { method: "POST", session, status: 202 });
  for (let i = 0; !delivered.length && i < 100; i++) await new Promise((resolve) => setTimeout(resolve, 10));
  assert.equal(delivered[0]?.email, email);
  const body = { code: delivered[0].code };
  await call("/api/auth/email/verify", { method: "POST", session, body, status: 200 });
  await call("/api/auth/email/verify", { method: "POST", session, body, status: 400 });
  assert.equal((await call("/api/auth/sessions", { session, status: 200 })).data.emailVerified, true);
  await refresh(call, session);
  await refresh(call, session, 401);
  for (let i = 0; delivered.length < 2 && i < 100; i++) await new Promise((resolve) => setTimeout(resolve, 10));
  assert.equal(delivered[1]?.email, email);
  assert.equal(delivered[1]?.subject, "Lychee VPN 登录安全提醒");
  assert.equal(delivered[1]?.code, undefined);
});

test("会员兑换、通知已读和安全上报按可信账户生效", async (t) => {
  const { fetcher, mf, adminToken } = setupWorker(t, { mail: false });
  const call = client(fetcher, { adminToken });
  await call("/health", { status: 200 });
  const db = await mf.getD1Database("USERS_DB");
  const activeEmail = "business-a@example.test";
  const otherEmail = "business-b@example.test";
  await seedLegacy(db, activeEmail);
  await seedLegacy(db, otherEmail);
  const active = (await enroll(call, "login", { email: activeEmail, deviceId: deviceIdFor("business-a"), password: testPassword }, await testKey())).session;
  const other = (await enroll(call, "login", { email: otherEmail, deviceId: deviceIdFor("business-b"), password: testPassword }, await testKey())).session;
  const identitySpoof = { uid: other.account.uid, userId: 2, deviceId: deviceIdFor("business-b") };
  const { data: codes } = await call(adminPath + "/vip-codes", { admin: true, method: "POST", body: { count: 1, durationDays: 7 }, status: 200 });
  await call("/api/account/activate-vip", { method: "POST", session: active, body: { ...identitySpoof, code: codes.codes[0] }, status: 200 });
  assert.equal((await call("/api/account/sync", { method: "POST", session: active, body: {}, status: 200 })).data.account.vipActive, true);
  assert.equal((await call("/api/account/sync", { method: "POST", session: other, body: {}, status: 200 })).data.account.vipActive, false);

  await call(adminPath + "/notifications", { method: "POST", admin: true, status: 201,
    body: { title: "Test notification", body: "Published message", status: "published" } });
  assert.equal((await call("/api/client/notifications", { session: active, status: 200 })).data.unreadCount, 1);
  await call("/api/client/notifications/read-all", { method: "POST", session: active, body: identitySpoof, status: 200 });
  assert.equal((await call("/api/client/notifications", { session: active, status: 200 })).data.unreadCount, 0);
  assert.equal((await call("/api/client/notifications", { session: other, status: 200 })).data.unreadCount, 1);

  await call("/api/account/security-report", { method: "POST", session: active, status: 200, body: { ...identitySpoof, codes: ["adb_enabled"] } });
  assert.equal(await db.prepare("SELECT identity_type FROM users_mb WHERE email = ?").bind(activeEmail).first("identity_type"), "bot");
  assert.equal(await db.prepare("SELECT identity_type FROM users_mb WHERE email = ?").bind(otherEmail).first("identity_type"), "human");
});
