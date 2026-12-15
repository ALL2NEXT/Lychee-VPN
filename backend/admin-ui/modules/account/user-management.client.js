import { bindActions } from "../../shared/util/actions.client.js";
import { ADMIN_API_BASE, headers, parseResponseJson, adminErrorMessage } from "../../core/network/admin-api.client.js";
import { el, value } from "../../shared/util/dom.client.js";
import { esc, formatMegabytes } from "../../shared/util/format.client.js";
import { show, showToolbarMessage } from "../../shared/components/status.client.js";

const ADMIN_USER_PAGE_SIZE = 50;
let adminUserData = null;
let adminUserLoading = false;
let adminUserBatchBusy = false;
let adminUserSearchTimer = null;
let adminUserCursorStack = [""];
let adminUserPageIndex = 0;
let adminUserDeviceSessionUid = "";
let adminUserDeviceSessionData = null;
let adminUserIpRelations = null;
const adminUserSelection = new Set();

export function resetAdminUsers() {
  adminUserData = null;
  adminUserLoading = false;
  adminUserBatchBusy = false;
  adminUserCursorStack = [""];
  adminUserPageIndex = 0;
  adminUserDeviceSessionUid = "";
  adminUserDeviceSessionData = null;
  adminUserIpRelations = null;
  adminUserSelection.clear();
  if (adminUserSearchTimer !== null) clearTimeout(adminUserSearchTimer);
  adminUserSearchTimer = null;
}

function currentFilters() {
  return {
    q: String(value("userAdminSearch") || "").trim(),
    status: String(value("userAdminStatusFilter") || ""),
    identityType: String(value("userAdminIdentityFilter") || ""),
  };
}

function currentPageUsers() {
  return adminUserData && Array.isArray(adminUserData.users) ? adminUserData.users : [];
}

function updateSummary() {
  const summary = el("userAdminSummary");
  if (!summary) return;
  const total = Number(adminUserData && adminUserData.totalCount) || 0;
  summary.textContent = `共 ${total} 个匹配用户 · 第 ${adminUserPageIndex + 1} 页 · 当前 ${currentPageUsers().length} 个 · 已选择 ${adminUserSelection.size} 个`;
  const previous = el("userAdminPrevious");
  const next = el("userAdminNext");
  if (previous) previous.disabled = adminUserLoading || adminUserPageIndex === 0;
  if (next) next.disabled = adminUserLoading || !adminUserData || !adminUserData.nextCursor;
  const page = el("userAdminPageLabel");
  if (page) page.textContent = `第 ${adminUserPageIndex + 1} 页`;
  const clear = el("userAdminClearSelection");
  if (clear) clear.disabled = adminUserSelection.size === 0 || adminUserBatchBusy;
  const ban = el("userAdminBatchBan");
  const unban = el("userAdminBatchUnban");
  const remove = el("userAdminBatchDelete");
  if (ban) ban.disabled = adminUserSelection.size === 0 || adminUserBatchBusy;
  if (unban) unban.disabled = adminUserSelection.size === 0 || adminUserBatchBusy;
  if (remove) remove.disabled = adminUserSelection.size === 0 || adminUserBatchBusy;
  document.querySelectorAll("[data-admin-user-select]").forEach((input) => {
    input.disabled = adminUserBatchBusy;
  });
  const selectAll = el("userAdminSelectAll");
  const pageUsers = currentPageUsers();
  if (selectAll) {
    const selected = pageUsers.filter((user) => adminUserSelection.has(String(user.uid))).length;
    selectAll.checked = pageUsers.length > 0 && selected === pageUsers.length;
    selectAll.indeterminate = selected > 0 && selected < pageUsers.length;
    selectAll.disabled = !pageUsers.length || adminUserBatchBusy;
  }
  const selectedCount = el("userAdminSelectionCount");
  if (selectedCount) selectedCount.textContent = `已选择 ${adminUserSelection.size} 个用户`;
}

function renderAdminUsers() {
  const host = el("userAdminTable");
  if (!host) return;
  const users = currentPageUsers();
  if (!users.length) {
    host.innerHTML = '<div class="user-table-empty">没有匹配的用户</div>';
    updateSummary();
    return;
  }
  const rows = users.map((user) => {
    const uid = String(user.uid || "");
    const nickname = String(user.nickname || "未命名用户");
    const createdAt = String(user.createdAt || "").replace("T", " ").replace(/(?:Z|[+-]\d{2}:\d{2})$/, "");
    const banned = user.status === "banned" || user.accountType === "banned";
    const deviceLimit = user.deviceLimit == null ? "不限制" : `${Number(user.deviceLimit)} 台`;
    return `<tr class="${banned ? "banned" : ""}" data-admin-user-row="${esc(uid)}" data-account-action="open-user-details" data-user-uid="${esc(uid)}" title="点击查看设备会话与 IP 关联">
      <td><input class="user-admin-checkbox" type="checkbox" data-admin-user-select="${esc(uid)}"${adminUserSelection.has(uid) ? " checked" : ""} aria-label="选择用户 ${esc(nickname)}"></td>
      <td class="user-admin-nickname">${esc(nickname)}</td>
      <td><span class="user-admin-cell-ellipsis">${esc(user.email || "—")}</span></td>
      <td><span class="user-admin-cell-ellipsis user-admin-uid-value">${esc(uid)}</span></td>
      <td><span class="user-admin-registration-time">${esc(createdAt || "—")}</span></td>
      <td data-user-status>${banned ? "封禁" : "正常"}</td>
      <td>${user.identityType === "bot" ? "机器人" : "真人"}</td>
      <td>${Number(user.activeSessionCount) || 0}</td>
      <td>${esc(deviceLimit)}</td>
      <td>${formatMegabytes(user.totalMb)}</td>
    </tr>`;
  }).join("");
  host.innerHTML = `<table class="traffic-detail-table user-admin-table" aria-label="用户总表">
    <thead><tr><th><input class="user-admin-checkbox" id="userAdminSelectAll" type="checkbox" aria-label="全选当前页"></th><th>昵称</th><th>邮箱</th><th>UID</th><th>注册时间</th><th>封禁状态</th><th>风控状态</th><th>活跃会话</th><th>设备上限</th><th>累计流量</th></tr></thead>
    <tbody>${rows}</tbody></table>`;
  document.dispatchEvent(new Event("admin-user-table-rendered"));
  host.querySelectorAll("[data-admin-user-select]").forEach((input) => {
    input.addEventListener("change", () => {
      const uid = String(input.dataset.adminUserSelect || "");
      if (!uid) return;
      if (input.checked) adminUserSelection.add(uid);
      else adminUserSelection.delete(uid);
      updateSummary();
    });
  });
  const selectAll = el("userAdminSelectAll");
  if (selectAll) selectAll.addEventListener("change", () => toggleAllAdminUsers(selectAll.checked));
  updateSummary();
}

function buildUserListUrl() {
  const params = new URLSearchParams();
  const filters = currentFilters();
  params.set("limit", String(ADMIN_USER_PAGE_SIZE));
  if (filters.q) params.set("q", filters.q);
  if (filters.status) params.set("status", filters.status);
  if (filters.identityType) params.set("identityType", filters.identityType);
  const cursor = adminUserCursorStack[adminUserPageIndex] || "";
  if (cursor) params.set("cursor", cursor);
  return `${ADMIN_API_BASE}/users?${params.toString()}`;
}

export async function loadAdminUsers(force = false) {
  if (adminUserLoading) return false;
  if (adminUserData && !force) {
    renderAdminUsers();
    return true;
  }
  const host = el("userAdminTable");
  adminUserLoading = true;
  updateSummary();
  if (host) host.innerHTML = '<div class="loading-state">正在读取用户数据…</div>';
  try {
    const response = await fetch(buildUserListUrl(), {headers: headers()});
    const data = parseResponseJson(await response.text());
    if (!response.ok) {
      throw new Error(adminErrorMessage(data.error, `用户数据读取失败（HTTP ${response.status}）`));
    }
    adminUserData = {
      users: Array.isArray(data.users) ? data.users : [],
      totalCount: Number(data.totalCount) || 0,
      nextCursor: typeof data.nextCursor === "string" ? data.nextCursor : null,
    };
    renderAdminUsers();
    return true;
  } catch (error) {
    if (host) host.innerHTML = '<div class="error-state">用户列表读取失败</div>';
    show((error && error.message) || "用户列表读取失败，请检查网络", true);
    return false;
  } finally {
    adminUserLoading = false;
    updateSummary();
  }
}

function applyServerFilters() {
  adminUserCursorStack = [""];
  adminUserPageIndex = 0;
  adminUserData = null;
  adminUserSelection.clear();
  void loadAdminUsers(true);
}

function scheduleSearch() {
  if (adminUserSearchTimer !== null) clearTimeout(adminUserSearchTimer);
  adminUserSearchTimer = setTimeout(() => {
    adminUserSearchTimer = null;
    applyServerFilters();
  }, 250);
}

async function changeUserPage(direction) {
  if (adminUserLoading || !adminUserData) return;
  if (direction < 0) {
    if (adminUserPageIndex === 0) return;
    adminUserPageIndex -= 1;
    await loadAdminUsers(true);
    return;
  }
  if (!adminUserData.nextCursor) return;
  adminUserCursorStack[adminUserPageIndex + 1] = adminUserData.nextCursor;
  adminUserPageIndex += 1;
  await loadAdminUsers(true);
}

function toggleAllAdminUsers(checked) {
  currentPageUsers().forEach((user) => {
    const uid = String(user.uid || "");
    if (!uid) return;
    if (checked) adminUserSelection.add(uid);
    else adminUserSelection.delete(uid);
  });
  document.querySelectorAll("[data-admin-user-select]").forEach((input) => {
    input.checked = checked;
  });
  updateSummary();
}

function clearAdminUserSelection() {
  if (adminUserBatchBusy) return;
  adminUserSelection.clear();
  document.querySelectorAll("[data-admin-user-select]").forEach((input) => { input.checked = false; });
  updateSummary();
}

async function readAdminApi(path, options) {
  const response = await fetch(ADMIN_API_BASE + path, Object.assign({headers: headers()}, options || {}));
  const data = parseResponseJson(await response.text());
  if (!response.ok) throw new Error(adminErrorMessage(data.error, `操作失败（HTTP ${response.status}）`));
  return data;
}

function formatSessionDate(date) {
  return String(date || "").replace("T", " ").replace(/(?:Z|[+-]\d{2}:\d{2})$/, "").slice(0, 19) || "暂无";
}

function renderAdminUserDeviceSessions(data) {
  const host = el("userAdminDeviceSessionContent");
  if (!host) return;
  if (!data) {
    host.innerHTML = '<p class="user-admin-session-summary">正在读取设备会话和 IP 关联…</p>';
    return;
  }
  const quota = data.quota || {};
  const maxDevices = quota.maxDevices == null ? "不限制" : `${Number(quota.maxDevices)} 台`;
  const devices = Array.isArray(data.devices) ? data.devices : [];
  const override = data.userMaxDevices == null ? "" : String(data.userMaxDevices);
  const sessions = devices.map((device) => {
    const name = [device.brand, device.model].filter(Boolean).join(" ") || "未知设备";
    const version = [device.androidVersion ? `Android ${device.androidVersion}` : "", device.appVersion ? `App ${device.appVersion}` : ""]
      .filter(Boolean).join(" · ") || "暂无版本信息";
    return `<tr><td>${esc(name)}<br><span>${esc(version)}</span><br><code>${esc(device.deviceId || "")}</code></td>
      <td>${esc(formatSessionDate(device.loginAt))}</td><td>${esc(formatSessionDate(device.lastActiveAt))}</td>
      <td><button class="danger" type="button" data-account-action="revoke-user-device" data-device-row="${Number(device.id)}">撤销会话</button></td></tr>`;
  }).join("");
  const relations = Array.isArray(adminUserIpRelations) ? adminUserIpRelations : [];
  const ipRows = relations.map((relation) => `<tr><td><code>${esc(relation.ip)}</code></td><td><code>${esc(relation.deviceId)}</code></td>
    <td>${Number(relation.requestCount) || 0}</td><td>${Number(relation.subscriptionCount) || 0}</td><td>${Number(relation.loginCount) || 0}</td>
    <td>${esc(formatSessionDate(relation.firstSeenAt))}</td><td>${esc(formatSessionDate(relation.lastSeenAt))}</td></tr>`).join("");
  host.innerHTML = `<p class="user-admin-session-summary">当前活跃设备：${Number(quota.currentDevices) || 0} / ${esc(maxDevices)}${quota.enabled ? "" : "（全局已关闭限制）"}。专属额度：${esc(override || "跟随全局默认")}</p>
    <div class="user-admin-session-limit"><label>用户专属上限（1–1000）<input id="userDeviceLimitInput" type="number" min="1" max="1000" value="${esc(override)}" placeholder="全局默认"></label>
      <button type="button" data-account-action="save-user-device-limit">保存额度</button><button class="secondary" type="button" data-account-action="reset-user-device-limit">恢复全局默认</button></div>
    <div class="user-admin-session-actions"><button class="danger" type="button" data-account-action="revoke-user-all-devices">撤销全部设备会话</button></div>
    ${sessions ? `<h4>当前设备会话</h4><div class="traffic-detail-wrap"><table class="user-admin-session-table"><thead><tr><th>设备</th><th>登录时间</th><th>最近活跃</th><th>操作</th></tr></thead><tbody>${sessions}</tbody></table></div>` : '<p class="user-admin-session-summary">当前没有有效登录设备。</p>'}
    <h4>IP 关联</h4>${ipRows ? `<div class="traffic-detail-wrap"><table class="user-admin-session-table"><thead><tr><th>IP</th><th>设备 ID</th><th>请求</th><th>订阅</th><th>登录</th><th>首次</th><th>最近</th></tr></thead><tbody>${ipRows}</tbody></table></div>` : '<p class="user-admin-session-summary">暂无 IP 关联记录。</p>'}`;
}

async function refreshAdminUserDeviceSessions() {
  if (!adminUserDeviceSessionUid) return;
  const data = await readAdminApi(`/users/${encodeURIComponent(adminUserDeviceSessionUid)}/device-sessions`);
  adminUserDeviceSessionData = data;
  renderAdminUserDeviceSessions(data);
}

async function openAdminUserDeviceSessions(uid) {
  adminUserDeviceSessionUid = String(uid || "");
  adminUserDeviceSessionData = null;
  adminUserIpRelations = null;
  const dialog = el("userAdminDeviceSessionDialog");
  renderAdminUserDeviceSessions(null);
  if (dialog && typeof dialog.showModal === "function" && !dialog.open) dialog.showModal();
  try {
    const reference = encodeURIComponent(adminUserDeviceSessionUid);
    const [sessions, relations] = await Promise.all([
      readAdminApi(`/users/${reference}/device-sessions`),
      readAdminApi(`/users/${reference}/ip-relations`),
    ]);
    if (adminUserDeviceSessionUid !== String(uid || "")) return;
    adminUserDeviceSessionData = sessions;
    adminUserIpRelations = Array.isArray(relations.relations) ? relations.relations : [];
    renderAdminUserDeviceSessions(sessions);
  } catch (error) {
    const host = el("userAdminDeviceSessionContent");
    if (host) host.textContent = error.message || "账户详情读取失败";
  }
}

async function saveAdminUserDeviceLimit(reset) {
  if (!adminUserDeviceSessionUid) return;
  const maxDevices = Number(value("userDeviceLimitInput"));
  if (!reset && (!Number.isSafeInteger(maxDevices) || maxDevices < 1 || maxDevices > 1000)) {
    show("用户专属上限必须是 1 至 1000 的整数", true);
    return;
  }
  try {
    const suffix = `/users/${encodeURIComponent(adminUserDeviceSessionUid)}/device-limit`;
    adminUserDeviceSessionData = await readAdminApi(suffix, reset
      ? {method: "DELETE"}
      : {method: "PATCH", body: JSON.stringify({maxDevices})});
    renderAdminUserDeviceSessions(adminUserDeviceSessionData);
    const current = currentPageUsers().find((user) => user.uid === adminUserDeviceSessionUid);
    if (current) current.deviceLimit = adminUserDeviceSessionData.quota && adminUserDeviceSessionData.quota.maxDevices;
    show(reset ? "已恢复全局默认额度" : "用户专属额度已保存");
  } catch (error) {
    show(error.message || "用户专属额度保存失败", true);
  }
}

async function revokeAdminUserDevice(deviceRowId) {
  if (!adminUserDeviceSessionUid || !confirm("撤销该设备的登录会话？该设备下一次访问时需要重新登录。")) return;
  try {
    await readAdminApi(`/users/${encodeURIComponent(adminUserDeviceSessionUid)}/device-sessions/${Number(deviceRowId)}`, {method: "DELETE"});
    await refreshAdminUserDeviceSessions();
    show("设备会话已撤销");
  } catch (error) {
    show(error.message || "设备会话撤销失败", true);
  }
}

async function revokeAdminUserAllDevices() {
  if (!adminUserDeviceSessionUid || !confirm("撤销该账户的全部有效设备会话？所有设备都需要重新登录。")) return;
  try {
    await readAdminApi(`/users/${encodeURIComponent(adminUserDeviceSessionUid)}/device-sessions`, {method: "DELETE"});
    await refreshAdminUserDeviceSessions();
    show("该账户的设备会话已全部撤销");
  } catch (error) {
    show(error.message || "设备会话撤销失败", true);
  }
}

function closeAdminUserDeviceSessions() {
  const dialog = el("userAdminDeviceSessionDialog");
  if (dialog && dialog.open) dialog.close();
  adminUserDeviceSessionUid = "";
  adminUserDeviceSessionData = null;
  adminUserIpRelations = null;
}

function patchVisibleUserStatus(uid, status) {
  const user = currentPageUsers().find((candidate) => String(candidate.uid) === uid);
  if (user) {
    user.status = status;
    user.accountType = status === "banned" ? "banned" : "formal";
  }
  const row = Array.from(document.querySelectorAll("[data-admin-user-row]")).find((candidate) => candidate.dataset.adminUserRow === uid);
  if (!row) return;
  row.classList.toggle("banned", status === "banned");
  const cell = row.querySelector("[data-user-status]");
  if (cell) cell.textContent = status === "banned" ? "封禁" : "正常";
}

function removeVisibleUser(uid) {
  adminUserSelection.delete(uid);
  if (adminUserData) adminUserData.users = adminUserData.users.filter((user) => String(user.uid) !== uid);
  const rows = Array.from(document.querySelectorAll("[data-admin-user-row]"));
  rows.filter((row) => row.dataset.adminUserRow === uid).forEach((row) => row.remove());
}

async function batchSetAdminUserBan(banned) {
  if (adminUserBatchBusy) return false;
  const uids = Array.from(adminUserSelection);
  if (!uids.length) return show("请先选择用户", true), false;
  if (uids.length > 100) return show("单次最多选择 100 个用户", true), false;
  const action = banned ? "封禁" : "解封";
  if (!confirm(`确定要${action}选中的 ${uids.length} 个账户吗？选择范围包括其他分页中已选的账户。`)) return false;
  adminUserBatchBusy = true;
  updateSummary();
  try {
    const response = await fetch(`${ADMIN_API_BASE}/users/batch`, {
      method: "PATCH", headers: headers(),
      body: JSON.stringify({uids, accountType: banned ? "banned" : "active"}),
    });
    const data = parseResponseJson(await response.text());
    if (!response.ok) throw new Error(adminErrorMessage(data.error, `${action}失败（HTTP ${response.status}）`));
    const newStatus = banned ? "banned" : "active";
    const oldStatusFilter = currentFilters().status;
    uids.forEach((uid) => patchVisibleUserStatus(uid, newStatus));
    if (adminUserData && ((oldStatusFilter === "active" && banned) || (oldStatusFilter === "banned" && !banned))) {
      adminUserData.users = adminUserData.users.filter((user) => user.status === oldStatusFilter);
      adminUserData.totalCount = Math.max(0, adminUserData.totalCount - (Number(data.changed) || 0));
      uids.forEach((uid) => {
        const row = Array.from(document.querySelectorAll("[data-admin-user-row]")).find((item) => item.dataset.adminUserRow === uid);
        if (row && !adminUserData.users.some((user) => String(user.uid) === uid)) row.remove();
      });
    }
    adminUserSelection.clear();
    updateSummary();
    show(`已${action} ${Number(data.changed) || uids.length} 个账户`);
    return true;
  } catch (error) {
    show(error.message || `${action}失败，请检查网络`, true);
    return false;
  } finally {
    adminUserBatchBusy = false;
    updateSummary();
  }
}

async function batchDeleteAdminUsers() {
  if (adminUserBatchBusy) return false;
  const uids = Array.from(adminUserSelection);
  if (!uids.length) return show("请先选择用户", true), false;
  if (uids.length > 100) return show("单次最多选择 100 个用户", true), false;
  if (!confirm(`确定永久删除选中的 ${uids.length} 个账户及其流量统计吗？此操作不可恢复。`)) return false;
  adminUserBatchBusy = true;
  updateSummary();
  try {
    const response = await fetch(`${ADMIN_API_BASE}/users/batch`, {
      method: "DELETE", headers: headers(), body: JSON.stringify({uids}),
    });
    const data = parseResponseJson(await response.text());
    if (!response.ok) throw new Error(adminErrorMessage(data.error, `删除用户失败（HTTP ${response.status}）`));
    uids.forEach(removeVisibleUser);
    if (adminUserData) adminUserData.totalCount = Math.max(0, adminUserData.totalCount - (Number(data.changed) || 0));
    if (uids.includes(adminUserDeviceSessionUid)) closeAdminUserDeviceSessions();
    updateSummary();
    show(`已删除 ${Number(data.changed) || 0} 个账户及其流量统计`);
    if (!currentPageUsers().length && adminUserData && adminUserData.totalCount > 0) await loadAdminUsers(true);
    return true;
  } catch (error) {
    show(error.message || "删除用户失败，请检查网络", true);
    return false;
  } finally {
    adminUserBatchBusy = false;
    updateSummary();
  }
}

function csvCell(value) {
  return `"${String(value == null ? "" : value).split('"').join('""')}"`;
}

function exportAdminUsersCsv() {
  const users = currentPageUsers();
  if (!users.length) return showToolbarMessage("当前页没有可导出的用户", true);
  const lines = [["UID", "昵称", "邮箱", "注册时间", "封禁状态", "风控状态", "活跃会话", "设备上限", "累计流量 MB"]];
  users.forEach((user) => lines.push([
    user.uid, user.nickname, user.email, user.createdAt,
    user.status === "banned" ? "封禁" : "正常", user.identityType === "bot" ? "机器人" : "真人",
    user.activeSessionCount, user.deviceLimit == null ? "不限制" : user.deviceLimit, user.totalMb,
  ]));
  const blob = new Blob(["\ufeff" + lines.map((line) => line.map(csvCell).join(",")).join("\n")], {type: "text/csv;charset=utf-8"});
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = `users-page-${adminUserPageIndex + 1}-${new Date().toISOString().slice(0, 10)}.csv`;
  link.click();
  URL.revokeObjectURL(url);
  showToolbarMessage(`已导出当前页 ${users.length} 个用户`);
}

export function isAdminUserBatchBusy() {
  return adminUserBatchBusy;
}

export function openAdminUsers() {
  if (!adminUserData && !adminUserLoading) void loadAdminUsers();
}

export function initializeAdminUsers() {
  bindActions("input", "data-account-action", {
    search: scheduleSearch,
  });
  bindActions("change", "data-account-action", {
    "server-filter": applyServerFilters,
  });
  bindActions("click", "data-account-action", {
    "open-user-details": function(row, event) {
      if (event.target?.closest?.("input,button,a")) return;
      void openAdminUserDeviceSessions(row.dataset.userUid);
    },
    "previous-page": function() { void changeUserPage(-1); },
    "next-page": function() { void changeUserPage(1); },
    "clear-selection": clearAdminUserSelection,
    "export-page": exportAdminUsersCsv,
    ban: function() { void batchSetAdminUserBan(true); },
    unban: function() { void batchSetAdminUserBan(false); },
    delete: batchDeleteAdminUsers,
    "close-device-sessions": closeAdminUserDeviceSessions,
    "save-user-device-limit": function() { void saveAdminUserDeviceLimit(false); },
    "reset-user-device-limit": function() { void saveAdminUserDeviceLimit(true); },
    "revoke-user-device": function(button) { void revokeAdminUserDevice(Number(button.dataset.deviceRow)); },
    "revoke-user-all-devices": function() { void revokeAdminUserAllDevices(); },
  });
}
