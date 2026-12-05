import assert from "node:assert/strict";
import test from "node:test";
import {
  readBrandedLocalStorage,
  writeBrandedLocalStorage,
} from "../admin-ui/core/storage/brand-migration.client.js";

test("管理后台旧浏览器设置迁移到 Lychee 键且新写入不改旧值", () => {
  const previousWindow = globalThis.window;
  const values = new Map([["chimera.admin.settingsAutoSave", "false"]]);
  globalThis.window = { localStorage: {
    getItem: (key) => values.has(key) ? values.get(key) : null,
    setItem: (key, value) => values.set(key, String(value)),
    removeItem: (key) => values.delete(key),
  } };

  assert.equal(readBrandedLocalStorage("settingsAutoSave"), "false");
  assert.equal(values.get("lychee.admin.settingsAutoSave"), "false");
  writeBrandedLocalStorage("settingsAutoSave", "true");
  assert.equal(values.get("lychee.admin.settingsAutoSave"), "true");
  assert.equal(values.get("chimera.admin.settingsAutoSave"), "false");
  values.delete("lychee.admin.settingsAutoSave");
  assert.equal(readBrandedLocalStorage("settingsAutoSave"), null);
  if (previousWindow === undefined) delete globalThis.window;
  else globalThis.window = previousWindow;
});
