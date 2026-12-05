import assert from "node:assert/strict";
import test from "node:test";
import { SYSTEM_LOG_SETTINGS_KEY, readSystemLogRecordingSettings } from "../server/modules/system-log/system-log-settings.repository.ts";

test("系统日志设置从旧 KV 键迁移且重复读取保持新值", async () => {
  const legacyKey = "chimera:system-log-settings:v1";
  const legacyValue = {
    categories: { request: false, outbound: true },
    details: { requestUrl: true },
  };
  const storage = new Map([[legacyKey, legacyValue]]);
  const env = { CONFIG: {
    get: async (key) => storage.get(key) ?? null,
    put: async (key, value) => storage.set(key, JSON.parse(value)),
  } };

  const migrated = await readSystemLogRecordingSettings(env);
  assert.equal(migrated.categories.request, false);
  assert.equal(migrated.details.requestUrl, true);
  assert.deepEqual(storage.get(SYSTEM_LOG_SETTINGS_KEY), migrated);
  assert.equal(storage.has(legacyKey), true);

  storage.set(legacyKey, { categories: { request: true } });
  assert.deepEqual(await readSystemLogRecordingSettings(env), migrated);
});
