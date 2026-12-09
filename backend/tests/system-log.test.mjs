import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { openSqliteDatabase } from "../server/entry/linux/storage.ts";
import test from "node:test";
import { observeRequest } from "../server/middleware/observe-request.ts";
import { MAX_SYSTEM_LOG_BODY_BYTES, captureHttpRequest, captureHttpResponse, outboundTargetPath } from "../server/infrastructure/runtime/http-capture.ts";
import { initializeUserSchemaDatabase, USER_SCHEMA_MIGRATIONS, USER_SCHEMA_STATEMENTS } from "../server/infrastructure/storage/user-schema.ts";
import { isSystemLogEntryRecordingEnabled, normalizeSystemLogRecordingSettings } from "../server/modules/system-log/system-log-settings.domain.ts";
import { readSystemLogPayload, readSystemLogs, deleteSystemLogs, deleteAllSystemLogs } from "../server/modules/system-log/system-log.repository.ts";
import { observedFetch } from "../server/modules/system-log/observed-fetch.ts";
import { writeSystemLogs } from "../server/modules/system-log/system-log.service.ts";
import { readSystemLogRecordingSettings, updateSystemLogSettings } from "../server/modules/system-log/system-log-settings.service.ts";

function createUserDatabase() {
  const adapter = openSqliteDatabase(":memory:");
  for (const sql of USER_SCHEMA_STATEMENTS) adapter.database.exec(sql);
  return adapter;
}

const details = {
  requestUrl: true, requestHeaders: true, requestBody: true,
  responseHeaders: true, responseBody: true,
};
const DETAIL_KEYS = Object.keys(details);

test("Request-scoped policy is reused for inbound and outbound logging and isolates database failures", async (t) => {
  const LOGS_DB = openSqliteDatabase(":memory:");
  t.after(() => LOGS_DB.close());
  LOGS_DB.database.exec(readFileSync(new URL("../migrations/logs/0001_system_logs.sql", import.meta.url), "utf8"));
  const env = { LOGS_DB };
  await updateSystemLogSettings(env, { category: "outbound", detail: "responseBody", enabled: true });
  await updateSystemLogSettings(env, { category: "request", detail: "responseBody", enabled: true });
  const upstream = t.mock.method(globalThis, "fetch", async () => new Response("upstream"));
  let reads = 0;
  let failRead = false;
  let stallRead = false;
  const db = {
    prepare(sql) {
      if (sql.includes("SELECT recording_enabled")) {
        reads++;
        if (failRead) throw new Error("settings unavailable");
      }
      return LOGS_DB.prepare(sql);
    },
    batch(statements) {
      return stallRead ? new Promise(() => {}) : LOGS_DB.batch(statements);
    },
  };
  const dispatch = async (_request, observed) => {
    assert.equal(await (await observedFetch(observed, "https://fixture.example/")).text(), "upstream");
    return new Response("business response");
  };
  const request = () => new Request("https://fixture.example/api");
  const run = () => observeRequest(request(), { LOGS_DB: db }, dispatch);
  assert.equal(await (await run()).text(), "business response");
  assert.equal(reads, 1);
  assert.equal((await readSystemLogs(env)).total, 2);
  failRead = true;
  assert.equal(await (await run()).text(), "business response");
  assert.equal(reads, 2);
  assert.equal((await readSystemLogs(env)).total, 2);
  failRead = false;
  stallRead = true;
  assert.equal(await (await run()).text(), "business response");
  assert.equal(reads, 3);
  stallRead = false;
  LOGS_DB.database.exec("DROP TABLE system_log_payload_parts_mb");
  t.mock.method(console, "error", () => undefined);
  assert.equal(await (await run()).text(), "business response");
  assert.equal(reads, 4);
  assert.equal(upstream.mock.callCount(), 4);
  assert.equal((await readSystemLogs(env)).total, 2);
});

test("入站与出站网络日志共用配置、采集、详情存储和删除流程", async (t) => {
  const users = createUserDatabase();
  const LOGS_DB = openSqliteDatabase(":memory:");
  const sqlite = LOGS_DB.database;
  sqlite.exec(readFileSync(new URL("../migrations/logs/0001_system_logs.sql", import.meta.url), "utf8"));
  const env = { USERS_DB: users, LOGS_DB };
  t.after(() => { users.close(); LOGS_DB.close(); });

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
    const failingDb = { prepare() { throw new Error("settings_write_failed"); } };
    await assert.rejects(updateSystemLogSettings({ LOGS_DB: failingDb }, { category: "outbound", enabled: false }), /settings_write_failed/);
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
      await writeSystemLogs(env, entries.map((entry) => ({ ...entry, logId: crypto.randomUUID() })), await readSystemLogRecordingSettings(env));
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

  await t.test("有界采集原样保留 URL、头部及 JSON、表单、文本和二进制内容", async () => {
    const loginBody = {
      apiKey: "fixture-api-key", nested: { password: "fixture-password", token: "fixture-nested-token" }, note: "safe",
    };
    const request = new Request("https://unit.example/api/account/login?accessToken=fixture-query-token&trace=fixture", {
      method: "POST",
      headers: {
        "content-type": "application/json", authorization: "Bearer fixture-auth-token",
        cookie: "sid=fixture-cookie", "x-safe": "kept",
      },
      body: JSON.stringify(loginBody),
    });
    const capturedRequest = await captureHttpRequest(request, undefined, details);
    assert.equal(capturedRequest.url, request.url);
    assert.ok(capturedRequest.url.includes("accessToken=fixture-query-token"));
    const requestHeaders = Object.fromEntries(capturedRequest.headers || []);
    assert.equal(requestHeaders.authorization, "Bearer fixture-auth-token");
    assert.equal(requestHeaders.cookie, "sid=fixture-cookie");
    assert.deepEqual(JSON.parse(capturedRequest.body.data), loginBody);
    assert.deepEqual(await request.json(), loginBody);

    const subscriptionRequest = new Request("https://unit.example/api/subscription/fixture-subscription-key?token=fixture-subscription-token", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ subscriptionKey: "fixture-subscription-key", password: "fixture-subscription-password" }),
    });
    const subscriptionCapture = await captureHttpRequest(subscriptionRequest, undefined, details);
    assert.equal(subscriptionCapture.url, subscriptionRequest.url);
    assert.equal(subscriptionCapture.body?.available, true);
    assert.deepEqual(JSON.parse(subscriptionCapture.body.data), {
      subscriptionKey: "fixture-subscription-key", password: "fixture-subscription-password",
    });

    const formBody = "password=fixture-form-password&token=fixture-form-token";
    const formCapture = await captureHttpRequest("https://unit.example/api/form", {
      method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" }, body: formBody,
    }, details);
    assert.equal(formCapture.body?.data, formBody);

    const urlWithCredentials = "https://fixture-user:fixture-url-password@unit.example/api/fixture-path?token=fixture-url-token";
    const urlCapture = await captureHttpRequest(urlWithCredentials, undefined, details);
    assert.equal(urlCapture.url, urlWithCredentials);
    assert.equal(outboundTargetPath("https://unit.example/subscribe/fixture-subscription-key"),
      "unit.example/subscribe/fixture-subscription-key");

    const formData = new FormData();
    formData.set("password", "fixture-multipart-password");
    formData.set("token", "fixture-multipart-token");
    const multipartCapture = await captureHttpRequest("https://unit.example/api/multipart", {
      method: "POST", body: formData,
    }, details);
    assert.deepEqual(JSON.parse(multipartCapture.body.data), {
      password: "fixture-multipart-password", token: "fixture-multipart-token",
    });

    const textBody = "password=fixture-text-password token=fixture-text-token vless://fixture-user:fixture-pass@node.example:443#fixture";
    const textCapture = await captureHttpRequest("https://unit.example/api/text", {
      method: "POST", headers: { "content-type": "text/plain" }, body: textBody,
    }, details);
    assert.equal(textCapture.body?.data, textBody);

    const xmlBody = "<login><password>fixture-xml-password</password><token>fixture-xml-token</token></login>";
    const xmlCapture = await captureHttpRequest("https://unit.example/api/xml", {
      method: "POST", headers: { "content-type": "application/xml" }, body: xmlBody,
    }, details);
    assert.equal(xmlCapture.body?.data, xmlBody);

    const partialDetails = { ...details, requestHeaders: false, requestBody: false };
    const partialRequest = await captureHttpRequest(request, undefined, partialDetails);
    assert.equal(partialRequest.url, request.url);
    assert.equal(partialRequest.headers, undefined);
    assert.equal(partialRequest.body, undefined);
    const partialResponse = await captureHttpResponse(new Response("fixture-response-body", {
      headers: { "content-type": "text/plain", "set-cookie": "fixture-response-cookie" },
    }), { ...details, responseBody: false });
    assert.ok(partialResponse.headers.some(([name, value]) => name === "set-cookie" && value === "fixture-response-cookie"));
    assert.equal(partialResponse.body, undefined);

    const largeBytes = new Uint8Array(MAX_SYSTEM_LOG_BODY_BYTES + 4096).fill(65);
    const binaryResponse = new Response(largeBytes, { headers: { "content-type": "application/octet-stream" } });
    const binaryCapture = await captureHttpResponse(binaryResponse, details);
    assert.equal(binaryCapture.body?.encoding, "base64");
    assert.equal(binaryCapture.body?.truncated, true);
    assert.equal((await binaryResponse.arrayBuffer()).byteLength, largeBytes.byteLength);

    const binaryRequestBytes = new Uint8Array([0, 1, 2, 254, 255]);
    const binaryRequest = await captureHttpRequest("https://unit.example/api/binary", {
      method: "POST", headers: { "content-type": "application/octet-stream" }, body: binaryRequestBytes,
    }, details);
    assert.equal(binaryRequest.body.encoding, "base64");
    assert.deepEqual(Buffer.from(binaryRequest.body.data, "base64"), Buffer.from(binaryRequestBytes));

    const oversizedText = "x".repeat(MAX_SYSTEM_LOG_BODY_BYTES + 4096);
    const oversizedCapture = await captureHttpRequest("https://unit.example/api/large", {
      method: "POST", headers: { "content-type": "text/plain" }, body: oversizedText,
    }, details);
    assert.equal(oversizedCapture.body.data.length, MAX_SYSTEM_LOG_BODY_BYTES);
    assert.equal(oversizedCapture.body.truncated, true);

    const streamResponse = new Response(new ReadableStream({
      start(controller) { controller.enqueue(new TextEncoder().encode("first-chunk")); controller.close(); },
    }), { headers: { "content-type": "text/plain" } });
    const streamCapture = await captureHttpResponse(streamResponse, details);
    assert.equal(streamCapture.body?.data, "first-chunk");
    assert.equal(await streamResponse.text(), "first-chunk");

    const timeoutResponse = new Response(new ReadableStream({
      start(controller) {
        controller.enqueue(new TextEncoder().encode("available-before-timeout"));
        setTimeout(() => controller.close(), 500);
      },
    }), { headers: { "content-type": "text/plain" } });
    const timeoutCapture = await captureHttpResponse(timeoutResponse, details);
    assert.equal(timeoutCapture.body?.available, false);
    assert.equal(timeoutCapture.body?.reason, "capture_timeout");
    assert.equal(await timeoutResponse.text(), "available-before-timeout");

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

  await t.test("三条出站详情按独立日志 ID 存储，同一入站请求保留关联 ID", async () => {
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
      if (url.hostname === "subscription.example") {
        return new Response("vless://fixture-user:fixture-node-password@node.example:443?security=tls#fixture-node", {
          status: 200, headers: { "content-type": "text/plain", "set-cookie": "fixture=subscription-cookie" },
        });
      }
      return new Response(JSON.stringify({ result: url.pathname, password: "response-secret" }), {
        status: 201,
        headers: { "content-type": "application/json", authorization: "fixture-response-auth", "x-safe": "ok" },
      });
    };
    try {
      const incoming = new Request("https://unit.example/api/flow?keep=1", {
        method: "GET", headers: { "cf-ray": "trace-correlation-test", "x-incoming": "yes" },
      });
      const response = await observeRequest(incoming, env, async (_request, observedEnv) => {
        const firstInit = { method: "POST", headers: { "content-type": "application/json", authorization: "Bearer fixture-outbound-auth" }, body: JSON.stringify({ apiKey: "fixture-outbound-key", item: "first" }) };
        const secondInit = { method: "POST", headers: { "content-type": "application/json", cookie: "sid=fixture-outbound-cookie" }, body: JSON.stringify({ apiKey: "fixture-outbound-key", item: "second" }) };
        const firstUrl = "https://one.example/api/first?token=fixture-outbound-query";
        const subscriptionUrl = "https://subscription.example/subscribe/fixture-subscription-key?token=fixture-third-party-query";
        expectedCalls.push([firstUrl, firstInit], ["https://two.example/api/second", secondInit], [subscriptionUrl, undefined]);
        const first = await observedFetch(observedEnv, firstUrl, firstInit);
        const second = await observedFetch(observedEnv, "https://two.example/api/second", secondInit);
        const subscription = await observedFetch(observedEnv, subscriptionUrl);
        assert.equal(JSON.parse(await first.text()).result, "/api/first");
        assert.equal(JSON.parse(await second.text()).result, "/api/second");
        assert.equal(await subscription.text(), "vless://fixture-user:fixture-node-password@node.example:443?security=tls#fixture-node");
        return new Response("incoming-response", { headers: { "content-type": "text/plain" } });
      });
      assert.equal(await response.text(), "incoming-response");
      assert.equal(fetchCalls.length, 3);
      assert.ok(fetchCalls.every((call, index) => call.input === expectedCalls[index][0] && call.init === expectedCalls[index][1]));

      const logs = await readSystemLogs(env, { limit: 20 });
      const incomingLog = logs.records.find((record) => record.category === "request" && record.path === "/api/flow");
      const outgoingLogs = logs.records.filter((record) => record.category === "outbound");
      assert.ok(incomingLog);
      assert.equal(outgoingLogs.length, 3);
      assert.ok(outgoingLogs.every((record) => record.requestId === incomingLog.requestId));
      assert.equal(outgoingLogs.find((record) => record.host === "subscription.example").path,
        "subscription.example/subscribe/fixture-subscription-key");
      assert.equal(new Set([incomingLog.logId, ...outgoingLogs.map((record) => record.logId)]).size, 4);
      const captures = await Promise.all(outgoingLogs.map((record) => readSystemLogPayload(env, record.logId)));
      outgoingLogs.forEach((record, index) => {
        if (record.host !== "subscription.example") {
          assert.equal(captures[index].payload.response.body.data.includes(record.path.slice(record.path.lastIndexOf("/"))), true);
        }
      });
      const serializedCaptures = JSON.stringify(captures);
      for (const fixture of ["fixture-outbound-query", "fixture-outbound-auth", "fixture-outbound-key",
        "fixture-outbound-cookie", "fixture-response-auth", "response-secret", "fixture-third-party-query",
        "fixture-subscription-key", "fixture-node-password", "fixture=subscription-cookie"]) {
        assert.ok(serializedCaptures.includes(fixture), fixture);
      }
      const subscriptionCapture = captures.find(({ payload }) => payload.request.url.startsWith("https://subscription.example/"));
      const firstCapture = captures.find(({ payload }) => payload.request.url.startsWith("https://one.example/"));
      const secondCapture = captures.find(({ payload }) => payload.request.url.startsWith("https://two.example/"));
      assert.equal(subscriptionCapture.payload.response.body.data,
        "vless://fixture-user:fixture-node-password@node.example:443?security=tls#fixture-node");
      assert.equal(firstCapture.payload.request.url, "https://one.example/api/first?token=fixture-outbound-query");
      assert.ok(firstCapture.payload.request.headers.some(([name, value]) => name === "authorization" && value === "Bearer fixture-outbound-auth"));
      assert.ok(secondCapture.payload.request.headers.some(([name, value]) => name === "cookie" && value === "sid=fixture-outbound-cookie"));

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
      assert.ok(failed.details.includes("private-failure-token"));
      const failedPayload = (await readSystemLogPayload(env, failed.logId)).payload;
      assert.equal(failedPayload.request.url, "https://fail.example/api/run?token=private-failure-token");
      assert.equal(failedPayload.response.available, false);
      assert.equal(failedPayload.response.reason, "request_failed");

      await assert.rejects(observeRequest(new Request("https://unit.example/api/handler-failure"), env, async () => {
        throw new Error("inbound-handler-failed token=fixture-inbound-error-token");
      }), /inbound-handler-failed token=fixture-inbound-error-token/);
      const inboundFailure = (await readSystemLogs(env, { category: "request", limit: 100 })).records
        .find((record) => record.path === "/api/handler-failure");
      assert.ok(inboundFailure);
      assert.equal(inboundFailure.status, null);
      assert.match(inboundFailure.details, /inbound-handler-failed token=fixture-inbound-error-token/);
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

  await t.test("删除全部只清理日志库，用户库迁移保留账户和旧日志详情", async () => {
    const beforeLogs = await readSystemLogs(env, { limit: 1 });
    assert.ok(beforeLogs.records.length > 0);
    const unrelated = users.database.prepare("SELECT COUNT(*) AS n FROM users_mb").get().n;
    await deleteAllSystemLogs(env);
    assert.equal((await readSystemLogs(env, { limit: 1 })).total, 0);
    assert.equal((await sqlite.prepare("SELECT COUNT(*) AS n FROM system_log_payload_parts_mb").get()).n, 0);
    assert.equal(users.database.prepare("SELECT COUNT(*) AS n FROM users_mb").get().n, unrelated);

    const migration = createUserDatabase();
    try {
      const db = migration.database;
      db.prepare("INSERT INTO users_mb (uid, nickname, email, password_hash, created_at) VALUES (?, ?, ?, ?, ?)")
        .run("kept-user", "Kept", "kept@example.test", "hash", "2026-12-08T00:00:00+08:00");
      for (const version of [14, 16, 20, 21, 22, 24]) {
        for (const sql of USER_SCHEMA_MIGRATIONS[version]) db.exec(sql);
      }
      db.exec(`DROP INDEX idx_client_security_reports_device_status_mb;
        DROP INDEX idx_client_security_reports_finding_device_mb;
        ALTER TABLE client_security_reports_mb DROP COLUMN user_uid`);
      db.exec("ALTER TABLE user_devices_mb ADD COLUMN created_at TEXT NOT NULL DEFAULT ''; UPDATE user_devices_mb SET created_at = first_seen_at");
      db.prepare("INSERT INTO system_logs_mb (id, occurred_at, category, request_id, method, path, message) VALUES (1, ?, 'request', 'legacy-trace', 'GET', '/legacy', 'legacy')")
        .run("2026-12-08T00:00:00+08:00");
      db.prepare("INSERT INTO system_log_payload_parts_mb VALUES ('legacy-trace', ?, 0, 1, 'old capture')")
        .run("2026-12-08T00:00:00+08:00");
      db.prepare("UPDATE app_schema_mb SET version = ? WHERE component = 'users'").run(34);
      await initializeUserSchemaDatabase(migration);
      assert.equal(db.prepare("SELECT uid FROM users_mb WHERE uid = 'kept-user'").get().uid, "kept-user");
      assert.equal(db.prepare("SELECT log_id FROM system_logs_mb WHERE id = 1").get().log_id, "legacy-1");
      assert.equal(db.prepare("SELECT COUNT(*) AS n FROM system_log_payload_parts_mb").get().n, 1);
    } finally {
      migration.close();
    }
  });
});
