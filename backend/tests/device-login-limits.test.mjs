import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { initializeWorkerDatabases, workerDatabases } from "./support/storage.mjs";

const password = "sample-password-123";
const device = (value) => createHash("sha256").update(value).digest("hex");
const offsetIso = (epoch, offsetHours = 8) =>
  new Date(epoch + offsetHours * 60 * 60 * 1_000).toISOString().replace(/Z$/, `+${String(offsetHours).padStart(2, "0")}:00`);

function dispatcher(fetch, base = "https://test.invalid") {
  let ipNumber = 1;
  return async (path, options = {}) => {
    const { method = "GET", body, access, admin } = options;
    const headers = { "cf-connecting-ip": `203.0.113.${ipNumber++}` };
    if (access) headers.authorization = `Bearer ${access}`;
    if (admin) headers.authorization = "Bearer sample-admin-key";
    if (body) headers["content-type"] = "application/json";
    const response = await fetch(base + path, { method, headers, body: body && JSON.stringify(body) });
    const value = await response.json();
    return { ...value, status: response.status, headers: response.headers };
  };
}

function accountApi(call) {
  const post = (name, body, access) => call(`/api/account/${name}`, { method: "POST", body, access });
  return {
    register: (email, deviceId) => post("register", { email, password, deviceId }),
    login: (email, deviceId) => post("login", { email, password, deviceId }),
    complete: (challengeToken, selectedDeviceRowIds) => post("login/complete", {
      challengeToken, selectedDeviceRowIds, brand: "test", model: "phone",
    }),
    devices: (session) => post("devices", undefined, session.accessToken),
    revoke: (session, deviceRowId) => post("devices/revoke", { deviceRowId }, session.accessToken),
    revokeOthers: (session) => post("devices/revoke-others", {}, session.accessToken),
    refresh: (session) => post("refresh", { refreshToken: session.refreshToken }),
    sync: (session) => post("sync", {}, session.accessToken),
  };
}

test("device login quotas, challenge completion, session lists and admin controls", async (t) => {
  const root = fileURLToPath(new URL("../.wrangler/build/", import.meta.url));
  const worker = new Miniflare(convertV4MiniflareOptions({
    cf: false,
    modulesRoot: root,
    modules: [
      { type: "ESModule", path: join(root, "serverless.js") },
      ...readdirSync(root).filter((name) => /\.(html|css|client\.js)$/.test(name))
        .map((name) => ({ type: "Text", path: join(root, name) })),
    ],
    compatibilityDate: "2026-08-14",
    compatibilityFlags: ["nodejs_compat"],
    d1Databases: workerDatabases,
    bindings: { ADMIN_PATH: "local-admin", ADMIN_TOKEN: "sample-admin-key" },
  }));
  t.after(() => worker.dispose());
  await initializeWorkerDatabases(worker);
  const db = await worker.getD1Database("USERS_DB");
  const call = dispatcher((...args) => worker.dispatchFetch(...args));
  const api = accountApi(call);
  const admin = (path, options = {}) => call(`/local-admin/api${path}`, { ...options, admin: true });
  const policyPath = "/device-login-policy";

  const standard = await api.register("standard@example.test", device("standard-1"));
  assert.equal(standard.status, 200);
  const standardId = await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(standard.account.uid).first("id");
  const sessions = [standard.session];
  for (let i = 2; i <= 3; i += 1) {
    const result = await api.login("standard@example.test", device(`standard-${i}`));
    assert.equal(result.status, 200);
    sessions.push(result.session);
  }
  const denied = await api.login("standard@example.test", device("standard-4"));
  assert.equal(denied.status, 409);
  assert.equal(denied.error, "device_limit_reached");
  assert.equal(denied.quota.currentDevices, 3);
  assert.equal(denied.quota.maxDevices, 3);
  assert.equal(denied.quota.requiredSignOutCount, 1);
  assert.equal(denied.devices.length, 3);
  assert.equal(denied.session, undefined);
  const challengeRow = await db.prepare(
    "SELECT challenge_hash, used_at FROM login_device_challenges_mb WHERE user_id = ? ORDER BY created_at DESC LIMIT 1",
  ).bind(standardId).first();
  assert.equal(challengeRow.challenge_hash, createHash("sha256").update(denied.challengeToken).digest("hex"));
  assert.equal(challengeRow.used_at, null);

  const firstDeviceRowId = await db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?")
    .bind(device("standard-1")).first("id");
  const selected = denied.devices.find((entry) => entry.id === firstDeviceRowId);
  assert.ok(selected);
  const completed = await api.complete(denied.challengeToken, [selected.id]);
  assert.equal(completed.status, 200);
  assert.equal((await api.sync(sessions[0])).error, "session_revoked");
  assert.equal((await api.refresh(sessions[0])).error, "session_revoked");
  assert.equal((await api.sync(sessions[1])).account.uid, standard.account.uid);
  assert.equal((await api.sync(sessions[2])).account.uid, standard.account.uid);
  assert.equal((await api.sync(completed.session)).account.uid, standard.account.uid);
  const listed = await api.devices(completed.session);
  assert.equal(listed.status, 200);
  assert.equal(listed.devices.length, 3);
  assert.equal(listed.devices.filter((entry) => entry.isCurrentDevice).length, 1);
  assert.ok(listed.devices.every((entry) => entry.loginAt && entry.lastActiveAt));
  assert.equal(listed.quota.currentDevices, 3);

  const replay = await api.complete(denied.challengeToken, [selected.id]);
  assert.equal(replay.status, 410);
  assert.equal(replay.error, "login_challenge_expired");
  const changedFirstChar = denied.challengeToken[0] === "A" ? "B" : "A";
  const tampered = await api.complete(changedFirstChar + denied.challengeToken.slice(1), [selected.id]);
  assert.equal(tampered.status, 410);

  // Access Token 过期但 Refresh Token 有效时，设备仍占用额度。
  const secondRow = await db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?").bind(device("standard-2")).first("id");
  await db.prepare("UPDATE user_sessions_mb SET access_expires_at = ? WHERE device_row_id = ?")
    .bind(new Date(Date.now() - 1_000).toISOString(), secondRow).run();
  const stillFull = await api.login("standard@example.test", device("standard-5"));
  assert.equal(stillFull.status, 409);
  assert.ok(stillFull.devices.some((entry) => entry.id === secondRow));
  const staleChallengeHash = createHash("sha256").update(stillFull.challengeToken).digest("hex");
  await db.prepare("UPDATE login_device_challenges_mb SET expires_at = ? WHERE challenge_hash = ?")
    .bind(offsetIso(Date.now() - 60 * 60 * 1_000), staleChallengeHash).run();
  const expiredChallenge = await api.complete(stillFull.challengeToken, [firstDeviceRowId]);
  assert.equal(expiredChallenge.status, 410);
  assert.equal(expiredChallenge.error, "login_challenge_expired");

  // 已登录设备重新登录会替换 Session，不额外占用名额。
  const replacement = await api.login("standard@example.test", device("standard-4"));
  assert.equal(replacement.status, 200);
  assert.equal((await api.sync(completed.session)).error, "session_revoked");
  assert.equal(replacement.session != null, true);
  assert.equal((await api.devices(replacement.session)).quota.currentDevices, 3);

  // Refresh Token 或会话绝对期限过期后不再计数；仅 Access Token 过期不会释放 B 的名额。
  const expiredRow = await db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?").bind(device("standard-3")).first("id");
  await db.prepare("UPDATE user_sessions_mb SET absolute_expires_at = ? WHERE device_row_id = ?")
    .bind(new Date(Date.now() - 1_000).toISOString(), secondRow).run();
  await db.prepare("UPDATE user_sessions_mb SET refresh_expires_at = ? WHERE device_row_id = ?")
    .bind(new Date(Date.now() - 1_000).toISOString(), expiredRow).run();
  const afterExpiry = await api.login("standard@example.test", device("standard-6"));
  assert.equal(afterExpiry.status, 200);
  const afterExpiryList = await api.devices(afterExpiry.session);
  assert.equal(afterExpiryList.devices.length, 2);
  assert.equal(afterExpiryList.devices.some((entry) => entry.id === expiredRow || entry.id === secondRow), false);
  assert.equal(await db.prepare("SELECT COUNT(*) FROM device_account_links_mb WHERE device_row_id = ?").bind(expiredRow).first("COUNT(*)"), 1);
  assert.equal((await api.login("standard@example.test", device("standard-7"))).status, 200);

  const vip = await api.register("vip@example.test", device("vip-1"));
  const vipUserId = await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(vip.account.uid).first("id");
  await db.prepare("UPDATE users_mb SET vip_expires_at = ? WHERE id = ?")
    .bind(new Date(Date.now() + 86_400_000).toISOString(), vipUserId).run();
  for (let i = 2; i <= 5; i += 1) {
    assert.equal((await api.login("vip@example.test", device(`vip-${i}`))).status, 200);
  }
  const vipOverflow = await api.login("vip@example.test", device("vip-6"));
  assert.equal(vipOverflow.status, 409);
  assert.equal(vipOverflow.quota.maxDevices, 5);
  await db.prepare("UPDATE users_mb SET vip_expires_at = ? WHERE id = ?")
    .bind(new Date(Date.now() - 1_000).toISOString(), vipUserId).run();
  const vipExpired = await api.login("vip@example.test", device("vip-7"));
  assert.equal(vipExpired.status, 409);
  assert.equal(vipExpired.quota.maxDevices, 3);
  assert.equal(vipExpired.quota.requiredSignOutCount, 3);
  assert.equal(await db.prepare("SELECT COUNT(*) FROM user_sessions_mb WHERE user_id = ? AND revoked_at IS NULL")
    .bind(vipUserId).first("COUNT(*)"), 5);

  const offsetExpiry = await api.register("offset-expiry@example.test", device("offset-expiry-1"));
  assert.equal(offsetExpiry.status, 200);
  await api.login("offset-expiry@example.test", device("offset-expiry-2"));
  await api.login("offset-expiry@example.test", device("offset-expiry-3"));
  const offsetSessionId = await db.prepare(`SELECT s.id FROM user_sessions_mb s
    JOIN user_devices_mb d ON d.id = s.device_row_id WHERE d.device_id = ?`)
    .bind(device("offset-expiry-2")).first("id");
  await db.prepare("UPDATE user_sessions_mb SET refresh_expires_at = ?, absolute_expires_at = ? WHERE id = ?")
    .bind(offsetIso(Date.now() + 7 * 60 * 60 * 1_000), offsetIso(Date.now() + 7 * 60 * 60 * 1_000), offsetSessionId).run();
  const withinEightHours = await api.login("offset-expiry@example.test", device("offset-expiry-4"));
  assert.equal(withinEightHours.status, 409);
  assert.equal(withinEightHours.quota.currentDevices, 3);
  assert.equal(withinEightHours.quota.requiredSignOutCount, 1);
  const expiredWithinEightHours = offsetIso(Date.now() - 60 * 60 * 1_000);
  await db.prepare("UPDATE user_sessions_mb SET refresh_expires_at = ?, absolute_expires_at = ? WHERE id = ?")
    .bind(expiredWithinEightHours, expiredWithinEightHours, offsetSessionId).run();
  const afterOffsetExpiry = await api.login("offset-expiry@example.test", device("offset-expiry-4"));
  assert.equal(afterOffsetExpiry.status, 200);
  assert.equal((await api.devices(afterOffsetExpiry.session)).quota.currentDevices, 3);

  const challengeRelogin = await api.register("challenge-relogin@example.test", device("challenge-relogin-1"));
  const challengeReloginUserId = await db.prepare("SELECT id FROM users_mb WHERE uid = ?")
    .bind(challengeRelogin.account.uid).first("id");
  await admin(`/users/${challengeRelogin.account.uid}/device-limit`, { method: "PATCH", body: { maxDevices: 1 } });
  const reloginChallenge = await api.login("challenge-relogin@example.test", device("challenge-relogin-2"));
  assert.equal(reloginChallenge.status, 409);
  const reloginDeviceRowId = await db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?")
    .bind(device("challenge-relogin-1")).first("id");
  const duringChallengeLogin = await api.login("challenge-relogin@example.test", device("challenge-relogin-1"));
  assert.equal(duringChallengeLogin.status, 200);
  const staleSelection = await api.complete(reloginChallenge.challengeToken, [reloginDeviceRowId]);
  assert.equal(staleSelection.status, 409);
  assert.equal(staleSelection.error, "device_limit_reached");
  assert.notEqual(staleSelection.challengeToken, reloginChallenge.challengeToken);
  assert.equal((await api.sync(duringChallengeLogin.session)).status, 200);
  const refreshedSelection = await api.complete(staleSelection.challengeToken, [reloginDeviceRowId]);
  assert.equal(refreshedSelection.status, 200);
  assert.equal((await api.sync(duringChallengeLogin.session)).error, "session_revoked");
  assert.equal(await db.prepare("SELECT max_devices FROM user_device_login_limits_mb WHERE user_id = ?")
    .bind(challengeReloginUserId).first("max_devices"), 1);

  const changedList = await api.register("challenge-list-change@example.test", device("challenge-list-1"));
  await admin(`/users/${changedList.account.uid}/device-limit`, { method: "PATCH", body: { maxDevices: 1 } });
  const listChallenge = await api.login("challenge-list-change@example.test", device("challenge-list-2"));
  assert.equal(listChallenge.status, 409);
  const listDeviceRowId = await db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?")
    .bind(device("challenge-list-1")).first("id");
  await call("/api/account/logout", { method: "POST", access: changedList.session.accessToken });
  const changedSelection = await api.complete(listChallenge.challengeToken, [listDeviceRowId]);
  assert.equal(changedSelection.status, 409);
  assert.notEqual(changedSelection.challengeToken, listChallenge.challengeToken);
  assert.equal(changedSelection.devices.length, 0);
  assert.equal(changedSelection.quota.requiredSignOutCount, 0);
  const noLongerNeededSelection = await api.complete(changedSelection.challengeToken, []);
  assert.equal(noLongerNeededSelection.status, 200);

  assert.equal((await call(`/local-admin/api${policyPath}`)).status, 401);
  const changedPolicy = await admin(policyPath, {
    method: "PATCH", body: { enabled: true, standardMaxDevices: 2, vipMaxDevices: 4 },
  });
  assert.equal(changedPolicy.status, 200);
  const lowerGlobal = await admin(`/users/${standard.account.uid}/device-sessions`);
  assert.equal(lowerGlobal.devices.length, 3);
  assert.equal(lowerGlobal.quota.maxDevices, 2);
  const lowerLimitLogin = await api.login("standard@example.test", device("standard-lower-limit"));
  assert.equal(lowerLimitLogin.status, 409);
  assert.equal(lowerLimitLogin.quota.requiredSignOutCount, 2);
  const standardOverride = await admin(`/users/${standard.account.uid}/device-limit`, {
    method: "PATCH", body: { maxDevices: 1 },
  });
  assert.equal(standardOverride.status, 200);
  assert.equal(standardOverride.userMaxDevices, 1);
  assert.equal(standardOverride.quota.maxDevices, 1);
  const adminSessions = await admin(`/users/${standard.account.uid}/device-sessions`);
  assert.equal(adminSessions.status, 200);
  assert.ok(adminSessions.devices.length >= 1);
  const targetDevice = adminSessions.devices[0];
  const revoked = await admin(`/users/${standard.account.uid}/device-sessions/${targetDevice.id}`, { method: "DELETE" });
  assert.equal(revoked.status, 200);
  const restored = await admin(`/users/${standard.account.uid}/device-limit`, { method: "DELETE" });
  assert.equal(restored.userMaxDevices, null);
  assert.equal(restored.quota.maxDevices, 2);
  const crossAccountRevoke = await api.revoke(vip.session, firstDeviceRowId);
  assert.equal(crossAccountRevoke.status, 200);
  assert.equal(crossAccountRevoke.revokedSessions, 0);
  assert.equal((await api.sync(replacement.session)).account.uid, standard.account.uid);
  const revokedOthers = await api.revokeOthers(vip.session);
  assert.equal(revokedOthers.status, 200);
  assert.equal((await api.devices(vip.session)).devices.length, 1);
  await admin(policyPath, { method: "PATCH", body: { enabled: true, standardMaxDevices: 3, vipMaxDevices: 5 } });
  const concurrent = await api.register("concurrent@example.test", device("concurrent-1"));
  const concurrentUserId = await db.prepare("SELECT id FROM users_mb WHERE uid = ?")
    .bind(concurrent.account.uid).first("id");
  const concurrentReplies = await Promise.all(Array.from({ length: 8 }, (_, index) =>
    api.login("concurrent@example.test", device(`concurrent-${index + 2}`))));
  assert.equal(concurrentReplies.filter((reply) => reply.status === 200).length, 2);
  assert.equal(concurrentReplies.filter((reply) => reply.status === 409).length, 6);
  const concurrentDeviceCount = await db.prepare(`SELECT COUNT(DISTINCT s.device_row_id)
    FROM user_sessions_mb s JOIN user_devices_mb d ON d.id = s.device_row_id
    WHERE s.user_id = ? AND d.user_id = ? AND s.revoked_at IS NULL
      AND s.refresh_expires_at > ? AND s.absolute_expires_at > ?`)
    .bind(concurrentUserId, concurrentUserId, new Date().toISOString(), new Date().toISOString())
    .first("COUNT(DISTINCT s.device_row_id)");
  assert.equal(concurrentDeviceCount, 3);
  const challengeStale = await api.register("challenge-stale@example.test", device("challenge-stale-1"));
  const challengeStaleUserId = await db.prepare("SELECT id FROM users_mb WHERE uid = ?")
    .bind(challengeStale.account.uid).first("id");
  await admin(`/users/${challengeStale.account.uid}/device-limit`, { method: "PATCH", body: { maxDevices: 1 } });
  const stalePasswordChallenge = await api.login("challenge-stale@example.test", device("challenge-stale-2"));
  assert.equal(stalePasswordChallenge.status, 409);
  await db.prepare("UPDATE users_mb SET password_hash = 'changed-during-challenge' WHERE id = ?")
    .bind(challengeStaleUserId).run();
  const passwordChanged = await api.complete(stalePasswordChallenge.challengeToken, [stalePasswordChallenge.devices[0].id]);
  assert.equal(passwordChanged.status, 410);
  assert.equal(passwordChanged.error, "login_challenge_expired");
  const challengeRace = await api.register("challenge-race@example.test", device("challenge-race-1"));
  await admin(`/users/${challengeRace.account.uid}/device-limit`, {
    method: "PATCH", body: { maxDevices: 1 },
  });
  const raceChallenge = await api.login("challenge-race@example.test", device("challenge-race-2"));
  assert.equal(raceChallenge.status, 409);
  const raceSelectedId = raceChallenge.devices[0].id;
  const challengeRaceReplies = await Promise.all([
    api.complete(raceChallenge.challengeToken, [raceSelectedId]),
    api.complete(raceChallenge.challengeToken, [raceSelectedId]),
  ]);
  assert.deepEqual(challengeRaceReplies.map((reply) => reply.status).sort(), [200, 410]);
  assert.equal(challengeRaceReplies.find((reply) => reply.status === 410).error, "login_challenge_expired");
  const challengeRaceWinner = challengeRaceReplies.find((reply) => reply.status === 200);
  assert.equal((await api.devices(challengeRaceWinner.session)).devices.length, 1);

  const unlimited = await admin(policyPath, {
    method: "PATCH", body: { enabled: false, standardMaxDevices: 2, vipMaxDevices: 4 },
  });
  assert.equal(unlimited.status, 200);
  assert.equal((await api.login("vip@example.test", device("vip-7"))).status, 200);
});
