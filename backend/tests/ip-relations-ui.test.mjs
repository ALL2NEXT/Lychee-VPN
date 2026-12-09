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

test("用户总表仅加载轻量字段，按行加载设备会话和 IP 明细", () => {
  assert.match(usersPanel, /data-panel="users"/);
  assert.match(usersPanel, /id="userAdminPrevious"/);
  assert.match(usersPanel, /id="userAdminNext"/);
  assert.match(usersPanel, /id="userAdminIdentityFilter"/);
  assert.match(userManagement, /const ADMIN_USER_PAGE_SIZE = 50/);
  assert.match(userManagement, /\/users\/\$\{reference\}\/device-sessions/);
  assert.match(userManagement, /\/users\/\$\{reference\}\/ip-relations/);
  assert.doesNotMatch(userManagement, /user\.associatedIps|user\.associatedIpDetails/);
});

test("历史 IP 关联管理 API 保持兼容入口", () => {
  const adminSecurityRoute = read("../server/modules/security/routes/security.admin.routes.ts");
  const apiTests = read("./ip-relations.test.mjs");
  assert.match(adminSecurityRoute, /path === "\/api\/ip-relations"/);
  assert.match(apiTests, /api\/ip-relations/);
});
