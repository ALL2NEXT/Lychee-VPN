import assert from "node:assert/strict";
import test from "node:test";
import {
  accountTypeForUser,
  normalizeAccountType,
} from "../server/modules/account/domain/account.domain.ts";
import { newPasswordError, readPassword } from "../server/modules/account/application/password.service.ts";
import { normalizeRegistrationCode } from "../server/modules/registration/domain/registration.domain.ts";
import { normalizeDeviceId } from "../server/modules/device/device.domain.ts";
import { normalizeReportTimestamp, reportBytes } from "../server/modules/traffic/traffic.domain.ts";
import {
  buildUserActivityPoints, buildUserGrowthPoints, buildUserTrafficPoints,
  normalizeGrowthDateKey,
} from "../server/modules/analytics/analytics.domain.ts";
import { beijingTimestamp, usagePeriodKeys } from "../server/shared/time.ts";
import { readJsonObject } from "../server/infrastructure/http/request.ts";
import { DEFAULT_SUBSCRIPTION_CACHE_MINUTES, MAX_MANAGED_SUBSCRIPTION_BYTES } from "../server/modules/subscription/domain/subscription.constants.ts";
import { autoRenameSubscriptionContent, decodeExternalSubscriptionContent } from "../server/modules/subscription/format/content.ts";
import { isAppVersionAtLeast } from "../server/shared/app-version.ts";
import { normalizeSubscriptionCacheMinutes } from "../server/modules/subscription/domain/subscription.domain.ts";
import { readState, writeState } from "../server/modules/subscription/repository/state.repository.ts";
import { normalizeState } from "../server/modules/subscription/domain/state-normalization.ts";

const now = new Date("2026-10-07T02:00:00Z");
const node = "vless://id@example.com:443#日本";

test("账号输入限制及封禁优先级", () => {
  assert.equal(normalizeDeviceId(" A" + "a".repeat(63) + " "), "a".repeat(64));
  assert.equal(normalizeDeviceId({ deviceId: "a".repeat(64) }), "");
  assert.equal(newPasswordError("short", ""), "password_length");
  assert.equal(newPasswordError("passwordpassword", ""), "password_blocked");
  assert.equal(readPassword("  password  "), "  password  ");
  assert.equal(newPasswordError("😀".repeat(127) + "🛟", ""), null);
  assert.equal(normalizeRegistrationCode("reg-abcd-efgh-jkmn"), "REGABCDEFGHJKMN");
  assert.equal(accountTypeForUser({ email: "user@example.com", deviceBlocked: true }), "banned");
  assert.equal(accountTypeForUser({ email: "user@example.com" }), "formal");
  assert.equal(accountTypeForUser({ email: "" }), "banned");
  assert.equal(accountTypeForUser(null), "banned");
  assert.equal(normalizeAccountType("guest"), "formal");
});

test("流量兼容旧 MB 字段，字节字段优先且有上限", () => {
  assert.equal(reportBytes(undefined, 2), 2 * 1024 * 1024);
  assert.equal(reportBytes(0, 2), 0);
  assert.equal(reportBytes(-1, 2), 0);
  assert.equal(reportBytes(2e15, 2), 1e15);
});

test("北京时间跨日、跨月和非法上报时间", () => {
  const boundary = new Date("2026-09-30T16:00:00Z");
  assert.deepEqual(usagePeriodKeys(boundary), {
    day: "2026-10-01", hour: "2026-10-01T00", month: "2026-10",
  });
  assert.equal(beijingTimestamp(boundary), "2026-10-01T00:00:00+08:00");
  assert.equal(normalizeReportTimestamp("bad-date"), null);
  assert.equal(normalizeReportTimestamp(null, "fallback"), "fallback");
  assert.equal(normalizeGrowthDateKey("2026-02-30"), null);
  assert.equal(normalizeGrowthDateKey("2024-02-29"), "2024-02-29");
});

test("增长补齐无新增日期并保留查询范围之前的累计人数", () => {
  assert.deepEqual(buildUserGrowthPoints([
    { dateKey: "2026-10-01", newUsers: 5 },
    { dateKey: "2026-10-03", newUsers: 2 },
    { dateKey: "2026-10-05", newUsers: 1 },
  ], "day", now, "2026-10-03", "2026-10-05"), [
    { key: "2026-10-03", newUsers: 2, totalUsers: 7 },
    { key: "2026-10-04", newUsers: 0, totalUsers: 7 },
    { key: "2026-10-05", newUsers: 1, totalUsers: 8 },
  ]);
});

test("同一用户一周内的活跃记录去重，流量按周累计", () => {
  assert.deepEqual(buildUserActivityPoints([
    { dateKey: "2026-10-05", userId: 1 },
    { dateKey: "2026-10-06", userId: 1 },
    { dateKey: "2026-10-06", userId: 2 },
    { dateKey: "2026-10-07", userId: null },
  ], "week", now), [{ key: "2026-10-05", activeUsers: 2 }]);
  assert.deepEqual(buildUserTrafficPoints([
    { dateKey: "2026-10-05", uploadBytes: 1048576, downloadBytes: 2097152 },
    { dateKey: "2026-10-06", uploadBytes: 1048576, downloadBytes: 0 },
  ], "week", now), [{ key: "2026-10-05", uploadMb: 2, downloadMb: 2, totalMb: 4 }]);
});

test("订阅解码支持明文、UTF-8 Base64 和 URL-safe Base64", () => {
  const encoded = Buffer.from(node).toString("base64");
  assert.equal(decodeExternalSubscriptionContent(node), node);
  assert.equal(decodeExternalSubscriptionContent(encoded), node);
  assert.equal(decodeExternalSubscriptionContent(encoded.replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "")), node);
  assert.throws(() => decodeExternalSubscriptionContent("garbage"), /subscription_must_be_plaintext_nodes/);
  assert.throws(() => decodeExternalSubscriptionContent("x".repeat(MAX_MANAGED_SUBSCRIPTION_BYTES + 1)), /managed_subscription_too_large/);
});

test("节点国家重命名兼容 VMess，并保留非节点行", () => {
  const vmess = "vmess://" + Buffer.from(JSON.stringify({ ps: "US west", add: "example.com" })).toString("base64");
  const renamed = autoRenameSubscriptionContent(node + "\n" + node + "\n# comment\n" + vmess).split("\n");
  assert.equal(decodeURIComponent(renamed[0].split("#")[1]), "日本1");
  assert.equal(decodeURIComponent(renamed[1].split("#")[1]), "日本2");
  assert.equal(renamed[2], "# comment");
  assert.equal(JSON.parse(Buffer.from(renamed[3].slice(8), "base64").toString()).ps, "美国1");
});

test("version comparison and cache bounds", () => {
  assert.equal(isAppVersionAtLeast("v1.10", "1.2.0"), true);
  assert.equal(isAppVersionAtLeast("1.2", "1.2.1"), false);
  assert.equal(isAppVersionAtLeast("bad", "1"), false);
  assert.equal(normalizeSubscriptionCacheMinutes(""), DEFAULT_SUBSCRIPTION_CACHE_MINUTES);
  assert.equal(normalizeSubscriptionCacheMinutes(-1), 0);
  assert.equal(normalizeSubscriptionCacheMinutes(1e8), 10080);
});

test("旧 KV 字段可迁移，内联订阅不会自动重命名", () => {
  const state = normalizeState({
    sources: [null, { title: "line", nodesText: node, autoRename: true, minimumAccountType: "formal" }],
  });
  assert.equal(state.subscriptionGroups[0].enabled, true);
  assert.equal(Object.hasOwn(state.subscriptionGroups[0], "allowedAccountTypes"), false);
  assert.equal(state.subscriptionGroups[0].subscriptions[0].autoRename, false);
  assert.equal(state.settings.registrationEnabled, true);
  assert.equal(normalizeState(null).subscriptionGroups.length, 0);
});

test("旧分组的账户类型限制移除时不会扩大访问权限", () => {
  const groups = normalizeState({ subscriptionGroups: [
    { id: "mixed", allowedAccountTypes: ["guest", "formal"], subscriptions: [{ content: node }] },
    { id: "guest-only", allowedAccountTypes: ["guest"], subscriptions: [{ content: node }] },
    { id: "none", allowedAccountTypes: [], subscriptions: [{ content: node }] },
    { id: "new", subscriptions: [{ content: node }] },
  ] }).subscriptionGroups;
  assert.deepEqual(groups.map((group) => group.enabled), [true, false, false, true]);
  assert.ok(groups.every((group) => !Object.hasOwn(group, "allowedAccountTypes")));
});

test("旧公告和客户端更新字段不会进入归一化状态", () => {
  const state = normalizeState({
    notice: { hasNotice: true, title: "旧公告" },
    appUpdate: { version: "9.9.9" },
  });
  assert.equal(Object.hasOwn(state, "notice"), false);
  assert.equal(Object.hasOwn(state, "appUpdate"), false);
});

test("KV 状态按写入顺序保存，同一秒的更新递增毫秒并拒绝过期写入", async () => {
  const storage = new Map();
  const env = { CONFIG: {
    get: async (key) => storage.get(key) ?? null,
    put: async (key, value) => storage.set(key, JSON.parse(value)),
  } };
  const updatedAt = "2026-10-03T00:00:00.000Z";
  const first = normalizeState({ updatedAt, settings: { websiteUrl: "https://first.example" } });
  const second = normalizeState({ updatedAt, settings: { websiteUrl: "https://second.example" } });
  await Promise.all([writeState(env, first), writeState(env, second)]);
  await writeState(env, { ...first, updatedAt: "2026-10-01T00:00:00.000Z" });

  assert.deepEqual([...storage.keys()], ["state:v1"]);
  const state = await readState(env);
  assert.equal(state.settings.websiteUrl, "https://second.example");
  assert.equal(state.updatedAt, "2026-10-03T00:00:00.001Z");
});

test("JSON 请求字段保持 unknown 边界，非对象输入采用空对象，坏 JSON 抛错", async () => {
  const request = (body) => new Request("https://worker.test", { method: "POST", body });
  assert.deepEqual(await readJsonObject(request('{"deviceId":123}')), { deviceId: 123 });
  assert.deepEqual(await readJsonObject(request("null")), {});
  assert.deepEqual(await readJsonObject(request("[]")), {});
  await assert.rejects(readJsonObject(request("{")), SyntaxError);
});
