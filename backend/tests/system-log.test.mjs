import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { observeRequest } from "../server/middleware/observe-request.ts";
import { MAX_SYSTEM_LOG_BODY_BYTES, captureHttpRequest, captureHttpResponse } from "../server/infrastructure/runtime/http-capture.ts";
import { initializeUserSchemaDatabase, USER_SCHEMA_STATEMENTS, USER_SCHEMA_VERSION } from "../server/infrastructure/storage/user-schema.ts";
import { isSystemLogEntryRecordingEnabled, normalizeSystemLogRecordingSettings } from "../server/modules/system-log/system-log-settings.domain.ts";
import { readSystemLogPayload, readSystemLogs, deleteSystemLogs, deleteAllSystemLogs } from "../server/modules/system-log/system-log.repository.ts";
import { observedFetch } from "../server/modules/system-log/observed-fetch.ts";
import { writeSystemLogs } from "../server/modules/system-log/system-log.service.ts";
import { readSystemLogRecordingSettings, updateSystemLogSettings } from "../server/modules/system-log/system-log-settings.service.ts";

class SqliteStatement {
  constructor(database, sql, values = []) { this.database = database; this.sql = sql; this.values = values; }
  bind(...values) { return new SqliteStatement(this.database, this.sql, values); }
  async first(column) {
    const row = this.database.prepare(this.sql).get(...this.values) || null;
    return column && row ? row[column] : row;
  }
  async all() { return { results: this.database.prepare(this.sql).all(...this.values) }; }
  async run() {
    const result = this.database.prepare(this.sql).run(...this.values);
    return { results: [], meta: { changes: Number(result.changes) || 0 } };
  }
}

class SqliteDatabase {
  constructor(database) { this.database = database; }
  prepare(sql) { return new SqliteStatement(this.database, sql); }
  async batch(statements) {
    this.database.exec("BEGIN");
    try {
      const results = [];
      for (const statement of statements) results.push(await statement.run());
      this.database.exec("COMMIT");
      return results;
    } catch (error) {
      this.database.exec("ROLLBACK");
      throw error;
    }
  }
  async exec(sql) { this.database.exec(sql); return { count: 0, duration: 0 }; }
}

function memoryConfig(initial = new Map()) {
  return {
    values: initial,
    async get(key, type) {
      const value = initial.get(key);
      if (value == null) return null;
      return type === "json" ? JSON.parse(value) : value;
    },
    async put(key, value) { initial.set(key, value); },
    async delete(key) { initial.delete(key); },
    async listKeys(prefix) { return Array.from(initial.keys()).filter((key) => key.startsWith(prefix)).sort(); },
  };
}

function createDatabase() {
  const sqlite = new DatabaseSync(":memory:");
  sqlite.exec("PRAGMA foreign_keys = ON");
  for (const statement of USER_SCHEMA_STATEMENTS) sqlite.exec(statement);
  return { sqlite, adapter: new SqliteDatabase(sqlite) };
}

const details = {
  requestUrl: true, requestHeaders: true, requestBody: true,
  responseHeaders: true, responseBody: true,
};
const DETAIL_KEYS = Object.keys(details);

test("入站与出站网络日志共用配置、采集、详情存储和删除流程", async (t) => {
  const { sqlite, adapter } = createDatabase();
  const config = memoryConfig();
  const env = { CONFIG: config, USERS_DB: adapter };
  await initializeUserSchemaDatabase(adapter);
  t.after(() => sqlite.close());

  await t.test("旧扁平配置保留入站选项，出站详细内容默认关闭", async () => {
    const settings = normalizeSystemLogRecordingSettings({ details: { requestBody: true } });
    assert.equal(settings.details.request.requestBody, true);
    assert.deepEqual(settings.details.outbound, Object.fromEntries(DETAIL_KEYS.map((key) => [key, false])));
    for (const key of DETAIL_KEYS) {
      await updateSystemLogSettings(env, { category: "request", detail: key, enabled: true });
      const saved = await readSystemLogRecordingSettings(env);
      assert.equal(saved.details.request[key], true);
      assert.equal(DETAIL_KEYS.filter((item) => item !== key).some((item) => saved.details.request[item]), false);
      assert.deepEqual(saved.details.outbound, Object.fromEntries(DETAIL_KEYS.map((item) => [item, false])));
      await updateSystemLogSettings(env, { category: "request", detail: key, enabled: false });
    }
    const failingConfig = Object.assign({}, config, { async put() { throw new Error("settings_write_failed"); } });
    await assert.rejects(updateSystemLogSettings({ CONFIG: failingConfig }, { category: "outbound", enabled: false }), /settings_write_failed/);
  });

  await t.test("并发保存不同配置不会互相覆盖，重新读取与保存响应一致", async () => {
    await Promise.all([
      updateSystemLogSettings(env, { category: "request", enabled: false }),
      updateSystemLogSettings(env, { category: "outbound", enabled: true }),
      updateSystemLogSettings(env, { category: "request", detail: "requestBody", enabled: true }),
      updateSystemLogSettings(env, { category: "outbound", detail: "responseBody", enabled: true }),
      updateSystemLogSettings(env, { endpointRule: "request:/api/health", enabled: false }),
      updateSystemLogSettings(env, { endpointRule: "outbound:health.example/api/health", enabled: false }),
    ]);
    const saved = await readSystemLogRecordingSettings(env);
    assert.equal(saved.categories.request, false);
    assert.equal(saved.categories.outbound, true);
    assert.equal(saved.details.request.requestBody, true);
    assert.equal(saved.details.outbound.responseBody, true);
    assert.equal(saved.endpointRecording["request:/api/health"], false);
    assert.equal(saved.endpointRecording["outbound:health.example/api/health"], false);
    assert.equal(isSystemLogEntryRecordingEnabled(saved, { category: "request", path: "/api/health" }), false);
    assert.equal(isSystemLogEntryRecordingEnabled(saved, { category: "outbound", path: "health.example/api/health" }), false);
    assert.equal(isSystemLogEntryRecordingEnabled(saved, { category: "outbound", path: "other.example/api/health" }), true);
    assert.equal(isSystemLogEntryRecordingEnabled(saved, { category: "request", path: "/api/other" }), false);

    await updateSystemLogSettings(env, { category: "request", enabled: true });
    for (const category of ["request", "outbound"]) {
      for (const key of DETAIL_KEYS) {
        await updateSystemLogSettings(env, { category, detail: key, enabled: true });
      }
    }
    const allEnabled = await readSystemLogRecordingSettings(env);
    assert.deepEqual(allEnabled.details.request, details);
    assert.deepEqual(allEnabled.details.outbound, details);
  });

  await t.test("来源总开关、共享时间控制和方向独立端点规则在写库前生效", async () => {
    const entries = [
      { category: "request", logId: "matrix-request", path: "/api/matrix", method: "GET", message: "in" },
      { category: "outbound", logId: "matrix-outbound", path: "matrix.example/api", method: "GET", message: "out" },
    ];
    for (const [requestEnabled, outboundEnabled] of [[true, true], [true, false], [false, true], [false, false]]) {
      await updateSystemLogSettings(env, { category: "request", enabled: requestEnabled });
      await updateSystemLogSettings(env, { category: "outbound", enabled: outboundEnabled });
      await writeSystemLogs(env, entries.map((entry) => ({ ...entry, logId: crypto.randomUUID() })));
      const result = await readSystemLogs(env, { limit: 20 });
      assert.equal(result.records.some((record) => record.category === "request"), requestEnabled);
      assert.equal(result.records.some((record) => record.category === "outbound"), outboundEnabled);
      await deleteAllSystemLogs(env);
    }

    await updateSystemLogSettings(env, { category: "request", enabled: true });
    await updateSystemLogSettings(env, { category: "outbound", enabled: true });
    await updateSystemLogSettings(env, { schedule: { enabled: true, startTime: "10:00", endTime: "11:00" } });
    const settings = await readSystemLogRecordingSettings(env);
    const inside = "2026-12-08T10:30:00+08:00";
    const outside = "2026-12-08T11:00:00+08:00";
    for (const category of ["request", "outbound"]) {
      assert.equal(isSystemLogEntryRecordingEnabled(settings, { category, path: category === "request" ? "/api/time" : "time.example/api", occurredAt: inside }), true);
      assert.equal(isSystemLogEntryRecordingEnabled(settings, { category, path: category === "request" ? "/api/time" : "time.example/api", occurredAt: outside }), false);
    }
    await updateSystemLogSettings(env, { schedule: { enabled: false, startTime: "10:00", endTime: "11:00" } });
    for (const category of ["request", "outbound"]) {
      await updateSystemLogSettings(env, { detail: "requestBody", category, enabled: false });
    }
    const reread = await readSystemLogRecordingSettings(env);
    assert.equal(reread.details.request.requestBody, false);
    assert.equal(reread.details.outbound.requestBody, false);
  });

  await t.test("有界采集保留原请求和流式响应，敏感字段脱敏或显式标记不可用", async () => {
    const request = new Request("https://unit.example/api/echo", {
      method: "POST",
      headers: {
        "content-type": "application/json", authorization: "Bearer auth-secret",
        cookie: "sid=cookie-secret", "x-safe": "kept",
      },
      body: JSON.stringify({ apiKey: "api-secret", nested: { password: "password-secret" }, note: "safe" }),
    });
    const capturedRequest = await captureHttpRequest(request, undefined, details);
    assert.equal(capturedRequest.headers?.some(([name]) => name === "authorization" || name === "cookie"), false);
    assert.ok(capturedRequest.body?.data.includes("[REDACTED]"));
    assert.equal(JSON.stringify(capturedRequest).includes("api-secret"), false);
    assert.equal(JSON.stringify(capturedRequest).includes("password-secret"), false);
    assert.deepEqual(await request.json(), { apiKey: "api-secret", nested: { password: "password-secret" }, note: "safe" });

    const authenticatedUrlRequest = new Request("https://unit.example/api/echo?accessToken=query-secret", {
      method: "POST", headers: { "content-type": "application/json" }, body: "{\"safe\":true}",
    });
    const authenticatedCapture = await captureHttpRequest(authenticatedUrlRequest, undefined, details);
    assert.equal(authenticatedCapture.url?.includes("query-secret"), false);
    assert.equal(authenticatedCapture.body?.available, false);
    assert.equal(authenticatedCapture.body?.reason, "sensitive_endpoint");

    const largeBytes = new Uint8Array(MAX_SYSTEM_LOG_BODY_BYTES + 4096).fill(65);
    const binaryResponse = new Response(largeBytes, { headers: { "content-type": "application/octet-stream" } });
    const binaryCapture = await captureHttpResponse(binaryResponse, details);
    assert.equal(binaryCapture.body?.encoding, "base64");
    assert.equal(binaryCapture.body?.truncated, true);
    assert.equal((await binaryResponse.arrayBuffer()).byteLength, largeBytes.byteLength);

    const streamResponse = new Response(new ReadableStream({
      start(controller) { controller.enqueue(new TextEncoder().encode("first-chunk")); controller.close(); },
    }), { headers: { "content-type": "text/plain" } });
    const streamCapture = await captureHttpResponse(streamResponse, details);
    assert.equal(streamCapture.body?.data, "first-chunk");
    assert.equal(await streamResponse.text(), "first-chunk");

    const failedStream = new Response(new ReadableStream({ start(controller) { controller.error(new Error("upstream stream failed")); } }), {
      headers: { "content-type": "text/plain" },
    });
    const failedCapture = await captureHttpResponse(failedStream, details);
    assert.equal(failedCapture.body?.available, false);
    assert.equal(failedCapture.body?.reason, "capture_failed");

    let streamCanceled = false;
    let chunksProduced = 0;
    const largeStream = new Response(new ReadableStream({
      pull(controller) {
        chunksProduced += 1;
        if (chunksProduced > 24) controller.close();
        else controller.enqueue(new Uint8Array(4096).fill(66));
      },
      cancel() { streamCanceled = true; },
    }), { headers: { "content-type": "application/octet-stream" } });
    const largeStreamCapture = await captureHttpResponse(largeStream, details);
    assert.equal(largeStreamCapture.body?.truncated, true);
    assert.ok(chunksProduced <= 10);
    assert.equal((await largeStream.arrayBuffer()).byteLength, 24 * 4096);
    assert.equal(streamCanceled, false);
  });

  await t.test("两条出站详情按独立日志 ID 存储，同一入站请求保留关联 ID", async () => {
    await updateSystemLogSettings(env, { category: "request", enabled: true });
    await updateSystemLogSettings(env, { category: "outbound", enabled: true });
    for (const category of ["request", "outbound"]) {
      for (const key of DETAIL_KEYS) await updateSystemLogSettings(env, { detail: key, category, enabled: true });
    }

    const originalFetch = globalThis.fetch;
    const fetchCalls = [];
    const expectedCalls = [];
    globalThis.fetch = async (input, init) => {
      fetchCalls.push({ input, init });
      const url = new URL(input instanceof Request ? input.url : String(input));
      return new Response(JSON.stringify({ result: url.pathname, password: "response-secret" }), {
        status: 201,
        headers: { "content-type": "application/json", authorization: "response-auth-secret", "x-safe": "ok" },
      });
    };
    try {
      const incoming = new Request("https://unit.example/api/flow?keep=1", {
        method: "GET", headers: { "cf-ray": "trace-correlation-test", "x-incoming": "yes" },
      });
      const response = await observeRequest(incoming, env, async (_request, observedEnv) => {
        const firstInit = { method: "POST", headers: { "content-type": "application/json", authorization: "outbound-auth-secret" }, body: JSON.stringify({ apiKey: "request-secret", item: "first" }) };
        const secondInit = { method: "POST", headers: { "content-type": "application/json", cookie: "sid=outbound-cookie-secret" }, body: JSON.stringify({ apiKey: "request-secret", item: "second" }) };
        expectedCalls.push(["https://one.example/api/first", firstInit], ["https://two.example/api/second", secondInit]);
        const first = await observedFetch(observedEnv, "https://one.example/api/first", firstInit);
        const second = await observedFetch(observedEnv, "https://two.example/api/second", secondInit);
        assert.equal(JSON.parse(await first.text()).result, "/api/first");
        assert.equal(JSON.parse(await second.text()).result, "/api/second");
        return new Response("incoming-response", { headers: { "content-type": "text/plain" } });
      });
      assert.equal(await response.text(), "incoming-response");
      assert.equal(fetchCalls.length, 2);
      assert.ok(fetchCalls.every((call, index) => call.input === expectedCalls[index][0] && call.init === expectedCalls[index][1]));

      const logs = await readSystemLogs(env, { limit: 20 });
      const incomingLog = logs.records.find((record) => record.category === "request" && record.path === "/api/flow");
      const outgoingLogs = logs.records.filter((record) => record.category === "outbound");
      assert.ok(incomingLog);
      assert.equal(outgoingLogs.length, 2);
      assert.ok(outgoingLogs.every((record) => record.requestId === incomingLog.requestId));
      assert.equal(new Set([incomingLog.logId, ...outgoingLogs.map((record) => record.logId)]).size, 3);
      const captures = await Promise.all(outgoingLogs.map((record) => readSystemLogPayload(env, record.logId)));
      outgoingLogs.forEach((record, index) => {
        assert.equal(captures[index].payload.response.body.data.includes(record.path.slice(record.path.lastIndexOf("/"))), true);
      });
      assert.equal(JSON.stringify(captures).includes("response-secret"), false);
      assert.equal(JSON.stringify(captures).includes("request-secret"), false);
      assert.equal(JSON.stringify(captures).includes("outbound-auth-secret"), false);
      assert.equal(JSON.stringify(captures).includes("outbound-cookie-secret"), false);
      assert.equal(captures[0].payload.request.headers.some(([name]) => name === "authorization"), false);

      const removed = outgoingLogs[0];
      const preserved = outgoingLogs[1];
      await deleteSystemLogs(env, [removed.id]);
      assert.equal((await readSystemLogPayload(env, removed.logId)).payload, null);
      assert.ok((await readSystemLogPayload(env, preserved.logId)).payload);
    } finally {
      globalThis.fetch = originalFetch;
    }
  });

  await t.test("独立出站与失败请求可记录，日志关闭时请求仍执行", async () => {
    const originalFetch = globalThis.fetch;
    let calls = 0;
    globalThis.fetch = async () => {
      calls += 1;
      if (calls === 2) throw new TypeError("upstream failed https://fail.example/api?token=private-failure-token");
      return new Response("independent", { headers: { "content-type": "text/plain" } });
    };
    try {
      await updateSystemLogSettings(env, { category: "outbound", enabled: true });
      const response = await observedFetch(env, "https://independent.example/api/run");
      assert.equal(await response.text(), "independent");
      const independent = (await readSystemLogs(env, { category: "outbound", limit: 100 })).records
        .find((record) => record.path === "independent.example/api/run");
      assert.ok(independent);
      assert.notEqual(independent.requestId, "trace-correlation-test");
      assert.equal((await readSystemLogPayload(env, independent.logId)).payload.request.url, "https://independent.example/api/run");

      await assert.rejects(observedFetch(env, "https://fail.example/api/run?token=private-failure-token"), /upstream failed/);
      const failed = (await readSystemLogs(env, { category: "outbound", limit: 100 })).records
        .find((record) => record.path === "fail.example/api/run");
      assert.ok(failed);
      assert.equal(failed.status, null);
      assert.equal(failed.details.includes("private-failure-token"), false);
      const failedPayload = (await readSystemLogPayload(env, failed.logId)).payload;
      assert.equal(failedPayload.response.available, false);
      assert.equal(failedPayload.response.reason, "request_failed");

      await assert.rejects(observeRequest(new Request("https://unit.example/api/handler-failure"), env, async () => {
        throw new Error("inbound-handler-failed");
      }), /inbound-handler-failed/);
      const inboundFailure = (await readSystemLogs(env, { category: "request", limit: 100 })).records
        .find((record) => record.path === "/api/handler-failure");
      assert.ok(inboundFailure);
      assert.equal(inboundFailure.status, null);
      assert.match(inboundFailure.details, /inbound-handler-failed/);
      assert.equal((await readSystemLogPayload(env, inboundFailure.logId)).payload.response.available, false);

      await updateSystemLogSettings(env, { category: "outbound", enabled: false });
      const before = (await readSystemLogs(env, { category: "outbound", limit: 100 })).total;
      await observedFetch(env, "https://disabled.example/api/run");
      assert.equal(calls, 3);
      assert.equal((await readSystemLogs(env, { category: "outbound", limit: 100 })).total, before);
    } finally {
      globalThis.fetch = originalFetch;
    }
  });

  await t.test("删除全部只清理网络日志和对应详情，版本迁移保留账户并清除旧关联详情", async () => {
    const beforeLogs = await readSystemLogs(env, { limit: 1 });
    assert.ok(beforeLogs.records.length > 0);
    const unrelated = sqlite.prepare("SELECT COUNT(*) AS n FROM users_mb").get().n;
    await deleteAllSystemLogs(env);
    assert.equal((await readSystemLogs(env, { limit: 1 })).total, 0);
    assert.equal((await sqlite.prepare("SELECT COUNT(*) AS n FROM system_log_payload_parts_mb").get()).n, 0);
    assert.equal(sqlite.prepare("SELECT COUNT(*) AS n FROM users_mb").get().n, unrelated);

    const migration = createDatabase();
    try {
      const db = migration.sqlite;
      db.prepare("INSERT INTO users_mb (uid, nickname, email, password_hash, created_at) VALUES (?, ?, ?, ?, ?)")
        .run("kept-user", "Kept", "kept@example.test", "hash", "2026-12-08T00:00:00+08:00");
      db.exec("DROP INDEX idx_system_logs_mb_log_id; ALTER TABLE system_logs_mb DROP COLUMN log_id; ALTER TABLE system_logs_mb DROP COLUMN host; ALTER TABLE system_log_payload_parts_mb RENAME COLUMN log_id TO request_id;");
      db.prepare("INSERT INTO system_logs_mb (id, occurred_at, category, request_id, method, path, message) VALUES (1, ?, 'request', 'legacy-trace', 'GET', '/legacy', 'legacy')")
        .run("2026-12-08T00:00:00+08:00");
      db.prepare("INSERT INTO system_log_payload_parts_mb VALUES ('legacy-trace', ?, 0, 1, 'old capture')")
        .run("2026-12-08T00:00:00+08:00");
      db.prepare("UPDATE app_schema_mb SET version = ? WHERE component = 'users'").run(USER_SCHEMA_VERSION - 1);
      await initializeUserSchemaDatabase(migration.adapter);
      assert.equal(db.prepare("SELECT uid FROM users_mb WHERE uid = 'kept-user'").get().uid, "kept-user");
      assert.equal(db.prepare("SELECT log_id FROM system_logs_mb WHERE id = 1").get().log_id, "legacy-1");
      assert.equal(db.prepare("SELECT COUNT(*) AS n FROM system_log_payload_parts_mb").get().n, 0);
    } finally {
      migration.sqlite.close();
    }
  });
});
