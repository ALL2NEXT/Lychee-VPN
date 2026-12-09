import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { initializeWorkerDatabases, workerDatabases } from "./support/storage.mjs";
import { readClientReports, writeClientReport } from "../server/modules/security/repository/security.repository.ts";

const deviceA = "a".repeat(64);
const deviceB = "b".repeat(64);
const password = "security-test-password-123";

test("USERS_DB v39 to v40 migration attributes existing reports and cascades account deletion", () => {
  const schema = readFileSync(new URL("../schema.sql", import.meta.url), "utf8");
  const migration = readFileSync(new URL("../migrations/users/0030_client_security_report_user_uid.sql", import.meta.url), "utf8");
  let v39Schema = schema.replace(/  user_uid TEXT REFERENCES users_mb\(uid\) ON DELETE CASCADE,\r?\n/, "");
  v39Schema = v39Schema.replace(/CREATE INDEX idx_client_security_reports_device_status_mb[\s\S]*?;\r?\n\r?\n/, "");
  v39Schema = v39Schema.replace(/CREATE INDEX idx_client_security_reports_finding_device_mb[\s\S]*?;\r?\n\r?\n/, "");
  assert.notEqual(v39Schema, schema);

  const db = new DatabaseSync(":memory:");
  try {
    db.exec("PRAGMA foreign_keys = ON");
    db.exec(v39Schema);
    db.prepare("UPDATE app_schema_mb SET version = 39 WHERE component = 'users'").run();
    const now = "2026-10-01T00:00:00Z";
    const user = db.prepare(`INSERT INTO users_mb (uid, nickname, email, created_at)
      VALUES ('migration-security-user', 'Security User', 'security-migration@example.test', ?)`)
      .run(now).lastInsertRowid;
    const device = db.prepare(`INSERT INTO user_devices_mb (device_id, first_seen_at, last_seen_at)
      VALUES (?, ?, ?)`).run(deviceA, now, now).lastInsertRowid;
    db.prepare(`INSERT INTO device_account_links_mb
      (device_row_id, user_id, user_uid, first_bound_at, last_bound_at) VALUES (?, ?, ?, ?, ?)`)
      .run(device, user, "migration-security-user", now, now);
    db.prepare(`INSERT INTO user_sessions_mb
      (id, user_id, device_row_id, access_token_hash, refresh_token_hash, created_at,
       access_expires_at, refresh_expires_at, absolute_expires_at, last_used_at)
      VALUES ('security-migration-session', ?, ?, 'security-access-hash', 'security-refresh-hash', ?, ?, ?, ?, ?)`)
      .run(user, device, now, now, now, now, now);
    db.prepare(`INSERT INTO client_security_reports_mb
      (device_id, finding_code, first_reported_at, last_reported_at, report_count, status)
      VALUES (?, 'frida_maps', ?, ?, 3, 'pending')`).run(deviceA, now, now);

    db.exec("BEGIN IMMEDIATE");
    try {
      db.exec(migration);
      db.exec("COMMIT");
    } catch (error) {
      db.exec("ROLLBACK");
      throw error;
    }

    assert.equal(db.prepare("SELECT version FROM app_schema_mb WHERE component = 'users'").get().version, 40);
    assert.equal(db.prepare("SELECT user_uid FROM client_security_reports_mb WHERE device_id = ?")
      .get(deviceA).user_uid, "migration-security-user");
    assert.ok(db.prepare("PRAGMA index_list(client_security_reports_mb)").all()
      .some(row => row.name === "idx_client_security_reports_device_status_mb"));
    assert.ok(db.prepare("PRAGMA foreign_key_list(client_security_reports_mb)").all()
      .some(row => row.from === "user_uid" && row.table === "users_mb" && row.on_delete === "CASCADE"));
    db.prepare("DELETE FROM users_mb WHERE uid = 'migration-security-user'").run();
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM client_security_reports_mb WHERE device_id = ?")
      .get(deviceA).count, 0);
  } finally {
    db.close();
  }
});

test("security reports aggregate all device findings with manual device review", async (t) => {
  const buildDir = fileURLToPath(new URL("../.wrangler/build/", import.meta.url));
  const assets = readdirSync(buildDir).filter((name) => /\.(html|css|client\.js)$/.test(name));
  const worker = new Miniflare(convertV4MiniflareOptions({
    cf: false,
    modulesRoot: buildDir,
    modules: [
      { type: "ESModule", path: join(buildDir, "serverless.js") },
      ...assets.map((name) => ({ type: "Text", path: join(buildDir, name) })),
    ],
    compatibilityDate: "2026-08-14",
    compatibilityFlags: ["nodejs_compat"],
    d1Databases: workerDatabases,
    bindings: { ADMIN_PATH: "local-admin", ADMIN_TOKEN: "security-test-admin" },
  }));
  t.after(() => worker.dispose());
  await initializeWorkerDatabases(worker);
  const db = await worker.getD1Database("USERS_DB");

  async function call(path, { method = "GET", body, token, admin = false, status = 200 } = {}) {
    const response = await worker.dispatchFetch("https://worker.test" + path, {
      method,
      headers: {
        "CF-Connecting-IP": "192.0.2.82",
        ...(body === undefined ? {} : { "content-type": "application/json" }),
        ...(token ? { authorization: `Bearer ${token}` } : {}),
        ...(admin ? { authorization: "Bearer security-test-admin" } : {}),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    const text = await response.text();
    assert.equal(response.status, status, `${method} ${path}: ${text}`);
    return response.headers.get("content-type")?.includes("application/json") ? JSON.parse(text) : text;
  }

  const alice = await call("/api/account/register", { method: "POST", body: {
    deviceId: deviceA, email: "security-alice@example.test", password,
  } });
  const bob = await call("/api/account/register", { method: "POST", body: {
    deviceId: deviceB, email: "security-bob@example.test", password,
  } });
  const aliceUid = alice.account.uid;
  const bobUid = bob.account.uid;

  const firstReport = await call("/api/account/security-report", {
    method: "POST", token: alice.session.accessToken,
    body: { codes: ["frida_maps", "http_proxy_configured", "blacklisted_package:com.example.bad"] },
  });
  assert.equal(firstReport.identityType, undefined);
  await call("/api/account/security-report", {
    method: "POST", token: alice.session.accessToken,
    body: { codes: ["frida_maps", "root_uid"] },
  });
  assert.equal((await db.prepare("SELECT identity_type FROM users_mb WHERE uid = ?").bind(aliceUid).first()).identity_type, "human");
  assert.equal((await db.prepare("SELECT user_uid FROM client_security_reports_mb WHERE device_id = ? AND finding_code = 'frida_maps'")
    .bind(deviceA).first()).user_uid, aliceUid);

  const bobOnDeviceA = await call("/api/account/login", { method: "POST", body: {
    deviceId: deviceA, email: "security-bob@example.test", password,
  } });
  await call("/api/account/security-report", {
    method: "POST", token: bobOnDeviceA.session.accessToken, body: { codes: ["frida_maps"] },
  });
  await call("/api/account/security-report", {
    method: "POST", token: bob.session.accessToken, body: { codes: ["developer_options_enabled"] },
  });

  const firstPage = await call("/local-admin/api/security/client-reports?limit=1&offset=0", { admin: true });
  assert.equal(firstPage.totalCount, 2);
  assert.equal(firstPage.devices.length, 1);
  assert.equal(firstPage.hasNext, true);
  const secondPage = await call("/local-admin/api/security/client-reports?limit=1&offset=1", { admin: true });
  assert.equal(secondPage.devices.length, 1);
  assert.equal(secondPage.hasPrevious, true);

  const filtered = await call(`/local-admin/api/security/client-reports?findingCode=frida_maps&q=${aliceUid}`, { admin: true });
  assert.equal(filtered.totalCount, 1);
  const device = filtered.devices[0];
  assert.equal(device.deviceId, deviceA);
  assert.ok(device.reportUserUids.includes(device.userUid));
  assert.deepEqual(new Set(device.reportUserUids), new Set([aliceUid, bobUid]));
  assert.deepEqual(new Set(device.accounts.map(account => account.uid)), new Set([aliceUid, bobUid]));
  assert.equal(device.totalReportCount, 6);
  assert.equal(device.findings.length, 4);
  assert.equal(device.findings.find(finding => finding.findingCode === "frida_maps").reportCount, 3);
  assert.equal(device.findings.find(finding => finding.findingCode === "frida_maps").userUid, bobUid);
  assert.ok(device.findings.every(finding => finding.reportId && finding.status === "pending"));
  await call("/local-admin/api/security/client-reports?status=invalid", { admin: true, status: 400 });
  await call("/local-admin/api/security/client-reports?limit=0", { admin: true, status: 400 });

  const blacklisted = device.findings.find(finding => finding.findingCode === "blacklisted_package:com.example.bad");
  await call(`/local-admin/api/security/client-reports/${blacklisted.reportId}/review`, {
    method: "POST", admin: true, body: { action: "dismiss" },
  });
  assert.equal((await readClientReports(db, {
    limit: 25, offset: 0, status: "", findingCode: "", q: deviceA,
  })).totalCount, 1);
  const afterSingleDismiss = await call(`/local-admin/api/security/client-reports?q=${deviceA}`, { admin: true });
  const afterSingleDevice = afterSingleDismiss.devices[0];
  assert.equal(afterSingleDevice.findings.find(finding => finding.reportId === blacklisted.reportId).status, "dismissed");
  assert.equal(afterSingleDevice.findings.filter(finding => finding.status === "pending").length, 3);

  const deviceReviewPath = `/local-admin/api/security/devices/${deviceA}/review`;
  await call(deviceReviewPath, { method: "POST", admin: true, body: { action: "ban" } });
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM device_bans_mb b JOIN user_devices_mb d ON d.id = b.device_row_id WHERE d.device_id = ? AND b.lifted_at IS NULL")
    .bind(deviceA).first()).count, 1);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM client_security_reports_mb WHERE device_id = ? AND status = 'banned'")
    .bind(deviceA).first()).count, 3);
  await writeClientReport(db, bobUid, deviceA, ["frida_maps"], "2026-10-01T12:00:00+08:00");
  assert.equal((await db.prepare("SELECT status, report_count FROM client_security_reports_mb WHERE device_id = ? AND finding_code = 'frida_maps'")
    .bind(deviceA).first()).status, "banned");

  await call(deviceReviewPath, { method: "POST", admin: true, body: { action: "unban" } });
  const deviceAAfterUnban = (await call(`/local-admin/api/security/client-reports?q=${deviceA}`, { admin: true })).devices[0];
  assert.equal(deviceAAfterUnban.blocked, false);
  assert.equal(deviceAAfterUnban.findings.every(finding => finding.status === "dismissed"), true);
  const deviceBReview = await call(`/local-admin/api/security/devices/${deviceB}/review`, {
    method: "POST", admin: true, body: { action: "dismiss" },
  });
  assert.equal(deviceBReview.status, "dismissed");
  const dismissedDevices = await call("/local-admin/api/security/client-reports?status=dismissed", { admin: true });
  assert.equal(dismissedDevices.totalCount, 2);
  assert.equal((await db.prepare("SELECT identity_type FROM users_mb WHERE uid = ?").bind(bobUid).first()).identity_type, "human");
});
