import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import test from "node:test";

const read = path => readFileSync(new URL(path, import.meta.url), "utf8");

const adminUiSource = read("../admin-ui/app/render.ts");
const adminDocument = read("../admin-ui/layout/document.html");
const pages = "../admin-ui/modules/";
const adminPanels = readdirSync(new URL(pages, import.meta.url), { recursive: true })
  .filter(path => path.endsWith(".html"))
  .map(path => read(pages + path.replaceAll("\\", "/")));
const usersPanel = read(pages + "account/users.html");
const userManagement = read("../admin-ui/modules/account/user-management.client.js");

test("独立 IP 关联页面没有进入当前管理后台", () => {
  assert.doesNotMatch(adminUiSource, /ip-relations\.client\.js/);
  assert.doesNotMatch(adminDocument + adminPanels.join(""), /ipRelations|data-panel=["']ip-relations["']/);
});

test("用户总表继续展示后端提供的关联 IP", () => {
  assert.match(usersPanel, /data-panel="users"/);
  assert.match(userManagement, /function adminUserAssociatedIpCell\(user\)/);
  assert.match(userManagement, /user\.associatedIps/);
  assert.match(userManagement, /user\.associatedIpDetails/);
  assert.match(userManagement, /relation\.deviceCount/);
  assert.match(userManagement, /关联 IP \/ 设备/);
});

test("历史 IP 关联管理 API 保持兼容入口", () => {
  const adminSecurityRoute = read("../server/modules/security/routes/security.admin.routes.ts");
  const apiTests = read("./ip-relations.test.mjs");
  assert.match(adminSecurityRoute, /path === "\/api\/ip-relations"/);
  assert.match(apiTests, /api\/ip-relations/);
});
