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
const securityPanel = read(pages + "security/environment-anomalies.html");
const securityClient = read(pages + "security/security.client.js");
const securityCss = read(pages + "security/security.css");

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

test("环境异常按设备分页展示全部异常并提供设备级审批", () => {
  assert.match(securityPanel, /id="subscriptionSecurityMode"/);
  assert.match(securityPanel, /id="saveSubscriptionSecurityPolicy"/);
  assert.match(securityPanel, /id="clientSecurityReportStatus"/);
  assert.match(securityPanel, /id="clientSecurityReportFindingCode"/);
  assert.match(securityPanel, /id="clientSecurityReportQuery"/);
  assert.match(securityPanel, /id="clientSecurityReportPrevious"/);
  assert.match(securityPanel, /id="clientSecurityReportNext"/);
  assert.match(securityPanel, /<dialog id="clientSecurityReportDialog"/);
  assert.match(securityPanel, /id="clientSecurityReportDialogContent"/);
  assert.match(securityPanel, /data-security-dialog-close/);
  assert.match(securityClient, /CLIENT_SECURITY_REPORT_PAGE_SIZE/);
  assert.match(securityClient, /<table class="security-report-table"/);
  assert.match(securityClient, /data-security-report-row/);
  assert.match(securityClient, /findingCode: filters\.findingCode/);
  assert.match(securityClient, /findings\.map/);
  assert.match(securityClient, /lastSecurityCheckAt/);
  assert.match(securityClient, /security\/policy/);
  assert.match(securityClient, /data-device-review-action/);
  assert.match(securityClient, /忽略此异常/);
  assert.match(securityClient, /全部忽略/);
  assert.match(securityClient, /解除拉黑/);
  assert.doesNotMatch(securityClient, /groupClientSecurityReports|blacklistedPackages/);
  assert.doesNotMatch(securityClient, /security-device-card/);
  assert.match(securityCss, /\.security-report-table[^\n]*table-layout: fixed/);
  assert.match(securityCss, /height: 58px; max-height: 58px/);
  assert.match(securityCss, /white-space: nowrap; text-overflow: ellipsis/);
  assert.match(securityCss, /\.security-report-dialog::backdrop/);
});
