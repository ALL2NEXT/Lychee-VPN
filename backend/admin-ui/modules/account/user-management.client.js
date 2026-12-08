import { bindActions } from "../../shared/util/actions.client.js";
import { ADMIN_API_BASE, headers, parseResponseJson, adminErrorMessage } from "../../core/network/admin-api.client.js";
import { el, value } from "../../shared/util/dom.client.js";
import { esc, formatMegabytes } from "../../shared/util/format.client.js";
import { show } from "../../shared/components/status.client.js";

const ADMIN_USER_COLUMN_VISIBILITY_KEY = 'admin.user-table-column-visibility.v1';
let adminUserData = null;
let adminUserLoading = false;
let adminUserBatchBusy = false;
let adminUserSecuritySource = null;
let adminUserSecurityIndex = new Map();
let adminUserDeviceSessionUid = '';
let adminUserDeviceSessionData = null;
let adminDeviceLoginPolicyLoading = false;
const adminUserSelection = new Set();
const adminUserZeroFilters = {today: false, month: false, total: false};
const ADMIN_USER_COLUMN_GROUPS = [
  {key: 'account', label: '账户信息', columns: [
    {key: 'nickname', label: '昵称'},
    {key: 'email', label: '邮箱'},
    {key: 'uid', label: 'UID'},
    {key: 'registrationTime', label: '注册时间'},
    {key: 'registrationIp', label: '注册 IP'},
  ]},
  {key: 'status', label: '状态信息', columns: [
    {key: 'accountStatus', label: '封禁状态'},
    {key: 'riskStatus', label: '风控状态'},
    {key: 'membershipStatus', label: '会员状态'},
    {key: 'vipExpiresAt', label: 'VIP 到期时间'},
  ]},
  {key: 'device', label: '设备信息', columns: [
    {key: 'devices', label: '设备信息'},
    {key: 'restrictedDevices', label: '受限设备数'},
  ]},
  {key: 'traffic', label: '流量与活跃', columns: [
    {key: 'todayTraffic', label: '今日流量'},
    {key: 'monthTraffic', label: '本月流量'},
    {key: 'totalTraffic', label: '累计流量'},
    {key: 'lastReport', label: '最后上报'},
  ]},
  {key: 'network', label: '网络信息', columns: [
    {key: 'associatedIps', label: '关联 IP'},
  ]},
];

function loadAdminUserColumnVisibility() {
  try {
    const stored = window.localStorage.getItem(ADMIN_USER_COLUMN_VISIBILITY_KEY);
    if (stored === null) return {};
    const parsed = JSON.parse(stored);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
    const visibility = {};
    ADMIN_USER_COLUMN_GROUPS.forEach(function(group) {
      group.columns.forEach(function(column) {
        if (typeof parsed[column.key] === 'boolean') visibility[column.key] = parsed[column.key];
      });
    });
    return visibility;
  } catch (_) {
    return {};
  }
}

let adminUserColumnVisibility = loadAdminUserColumnVisibility();
let adminUserColumnControlsInitialized = false;

const ADMIN_USER_SORTS = {
  created_desc: {valueKey: 'createdAt', direction: -1, label: '注册时间（新到旧）'},
  created_asc: {valueKey: 'createdAt', direction: 1, label: '注册时间（旧到新）'},
  today_desc: {valueKey: 'todayMb', direction: -1, label: '今日流量（高到低）'},
  today_asc: {valueKey: 'todayMb', direction: 1, label: '今日流量（低到高）'},
  month_desc: {valueKey: 'monthMb', direction: -1, label: '本月流量（高到低）'},
  month_asc: {valueKey: 'monthMb', direction: 1, label: '本月流量（低到高）'},
  total_desc: {valueKey: 'totalMb', direction: -1, label: '累计流量（高到低）'},
  total_asc: {valueKey: 'totalMb', direction: 1, label: '累计流量（低到高）'},
  last_report_desc: {valueKey: 'lastReportAt', direction: -1, label: '最后上报（新到旧）'},
  last_report_asc: {valueKey: 'lastReportAt', direction: 1, label: '最后上报（旧到新）'},
  nickname_asc: {valueKey: 'nickname', direction: 1, label: '昵称（A-Z）'},
};

export function resetAdminUsers() {
  adminUserData = null;
  adminUserLoading = false;
  adminUserBatchBusy = false;
  adminUserSecuritySource = null;
  adminUserSecurityIndex.clear();
  adminUserSelection.clear();
  adminUserZeroFilters.today = false;
  adminUserZeroFilters.month = false;
  adminUserZeroFilters.total = false;
}

function saveAdminUserColumnVisibility() {
  try {
    window.localStorage.setItem(ADMIN_USER_COLUMN_VISIBILITY_KEY, JSON.stringify(adminUserColumnVisibility));
  } catch (_) {
    // Keep the current view working when browser storage is unavailable.
  }
}

function adminUserColumnIsVisible(key) {
  return adminUserColumnVisibility[key] !== false;
}

function applyAdminUserColumnVisibility() {
  const host = el('userAdminTable');
  if (!host) return;
  const columnKeys = [];
  ADMIN_USER_COLUMN_GROUPS.forEach(function(group) {
    group.columns.forEach(function(column) { columnKeys.push(column.key); });
  });
  host.querySelectorAll('.user-admin-table tr').forEach(function(row) {
    Array.prototype.forEach.call(row.cells, function(cell, index) {
      const key = index > 0 ? columnKeys[index - 1] : null;
      if (!key) return;
      cell.dataset.adminUserColumn = key;
      cell.hidden = !adminUserColumnIsVisible(key);
    });
  });
}

function initializeAdminUserColumnControls() {
  if (adminUserColumnControlsInitialized) return;
  const host = el('userAdminColumnOptions');
  if (!host || typeof host.replaceChildren !== 'function') return;
  host.replaceChildren();

  ADMIN_USER_COLUMN_GROUPS.forEach(function(group) {
    const fieldset = document.createElement('fieldset');
    fieldset.className = 'user-admin-column-group';
    const legend = document.createElement('legend');
    legend.textContent = group.label;

    const masterLabel = document.createElement('label');
    masterLabel.className = 'user-admin-column-master-option';
    const masterText = document.createElement('span');
    masterText.textContent = '全部显示';
    const masterInput = document.createElement('input');
    masterInput.type = 'checkbox';
    masterInput.setAttribute('aria-label', '显示全部' + group.label + '列');
    masterLabel.append(masterText, masterInput);

    const options = document.createElement('div');
    options.className = 'user-admin-column-options';
    const optionInputs = group.columns.map(function(column) {
      const label = document.createElement('label');
      label.className = 'user-admin-column-option';
      const input = document.createElement('input');
      input.type = 'checkbox';
      input.checked = adminUserColumnIsVisible(column.key);
      input.dataset.adminUserColumn = column.key;
      const name = document.createElement('span');
      name.textContent = column.label;
      label.append(input, name);
      options.append(label);
      input.addEventListener('change', function() {
        adminUserColumnVisibility[column.key] = input.checked;
        syncMaster();
        saveAdminUserColumnVisibility();
        applyAdminUserColumnVisibility();
      });
      return input;
    });

    function syncMaster() {
      const visibleCount = optionInputs.filter(function(input) { return input.checked; }).length;
      masterInput.checked = visibleCount === optionInputs.length;
      masterInput.indeterminate = visibleCount > 0 && visibleCount < optionInputs.length;
    }

    masterInput.addEventListener('change', function() {
      optionInputs.forEach(function(input, index) {
        input.checked = masterInput.checked;
        adminUserColumnVisibility[group.columns[index].key] = input.checked;
      });
      masterInput.indeterminate = false;
      saveAdminUserColumnVisibility();
      applyAdminUserColumnVisibility();
    });
    syncMaster();
    fieldset.append(legend, masterLabel, options);
    host.append(fieldset);
  });

  adminUserColumnControlsInitialized = true;
}

function openAdminUserColumnDialog() {
  const dialog = el('userAdminColumnDialog');
  if (!dialog) return;
  initializeAdminUserColumnControls();
  if (typeof dialog.showModal === 'function') dialog.showModal();
  else dialog.setAttribute('open', '');
}

function closeAdminUserColumnDialog() {
  const dialog = el('userAdminColumnDialog');
  if (!dialog) return;
  if (typeof dialog.close === 'function') dialog.close();
  else dialog.removeAttribute('open');
}

function resetAdminUserColumnVisibility() {
  adminUserColumnVisibility = {};
  saveAdminUserColumnVisibility();
  adminUserColumnControlsInitialized = false;
  initializeAdminUserColumnControls();
  applyAdminUserColumnVisibility();
}

function adminUserIdentityLabel(identityType) {
  return identityType === 'bot' ? '机器人' : '真人';
}

function adminUserSecurity(user) {
  const accounts = adminUserData && Array.isArray(adminUserData.securityAccounts)
    ? adminUserData.securityAccounts : [];
  if (adminUserSecuritySource !== accounts) {
    adminUserSecuritySource = accounts;
    adminUserSecurityIndex = new Map(accounts.map(function(account) {
      return [String(account.uid || ''), account];
    }));
  }
  return adminUserSecurityIndex.get(String(user.uid || '')) ||
    {devices: [], historicalDeviceCount: 0, bannedDeviceCount: 0};
}

function adminUserDevices(user) {
  const security = adminUserSecurity(user);
  return Array.isArray(security.devices) ? security.devices : [];
}

function adminUserSortValue(user, key) {
  switch (key) {
    case 'todayMb': return Number(user.today && user.today.totalMb || 0);
    case 'monthMb': return Number(user.month && user.month.totalMb || 0);
    case 'totalMb': return Number(user.totalMb || 0);
    case 'nickname': return String(user.nickname || '').toLowerCase();
    case 'lastReportAt': return String(user.lastReportAt || '');
    case 'createdAt': return String(user.createdAt || '');
    default: return '';
  }
}

function compareAdminUserSortValues(left, right) {
  if (typeof left === 'number' && typeof right === 'number') {
    return left === right ? 0 : (left < right ? -1 : 1);
  }
  return String(left).localeCompare(String(right));
}

function selectedAdminUserFilters(category) {
  return new Set(Array.from(document.querySelectorAll('[data-admin-user-filter="' + category + '"]:checked'))
    .map(function(control) { return control.value; }));
}

function adminUserFilterEnabled(category) {
  const toggle = document.querySelector('[data-admin-user-filter-toggle="' + category + '"]');
  return Boolean(toggle && toggle.checked);
}

function syncAdminUserFilterControls() {
  document.querySelectorAll('[data-admin-user-filter-toggle]').forEach(function(toggle) {
    const category = toggle.dataset.adminUserFilterToggle;
    document.querySelectorAll('[data-admin-user-filter="' + category + '"]').forEach(function(option) {
      option.disabled = !toggle.checked;
    });
  });
}

function adminUserList() {
  const users = adminUserData && Array.isArray(adminUserData.users)
    ? adminUserData.users : [];
  const search = String(value('userAdminSearch') || '').trim().toLowerCase();
  const statusFilters = selectedAdminUserFilters('status');
  const identityFilters = selectedAdminUserFilters('identity');
  const membershipFilters = selectedAdminUserFilters('membership');
  const filterStatus = adminUserFilterEnabled('status');
  const filterIdentity = adminUserFilterEnabled('identity');
  const filterMembership = adminUserFilterEnabled('membership');
  const filtered = users.filter(function(user) {
    const identityType = user.identityType === 'bot' ? 'bot' : 'human';
    const deviceSearch = adminUserDevices(user).map(function(device) {
      return [device.deviceId, device.brand, device.model, device.androidVersion, device.androidSdk,
        device.appVersion, device.current ? '当前设备 current' : '历史设备 historical',
        device.blocked ? '设备封禁 blocked' : '设备正常', device.firstBoundAt, device.lastBoundAt, device.lastSeenAt].join(' ');
    }).join(' ');
    const searchable = [user.uid, user.nickname, user.email, user.brand, user.model,
      user.androidVersion, user.appVersion, user.registrationIp, user.accountType, identityType, deviceSearch,
      Array.isArray(user.associatedIps) ? user.associatedIps.join(' ') : ''].join(' ').toLowerCase();
    const todayTotal = Number(user.today && user.today.totalMb || 0);
    const monthTotal = Number(user.month && user.month.totalMb || 0);
    const total = Number(user.totalMb || 0);
    const accountStatus = user.accountType === 'banned' ? 'banned' : 'active';
    const membership = user.vipActive === true ? 'member' : 'non_member';
    if (search && searchable.indexOf(search) < 0) return false;
    if (filterStatus && !statusFilters.has(accountStatus)) return false;
    if (filterIdentity && !identityFilters.has(identityType)) return false;
    if (filterMembership && !membershipFilters.has(membership)) return false;
    if (adminUserZeroFilters.today && todayTotal === 0) return false;
    if (adminUserZeroFilters.month && monthTotal === 0) return false;
    if (adminUserZeroFilters.total && total === 0) return false;
    return true;
  });
  const sort = ADMIN_USER_SORTS[value('userAdminSort')] || ADMIN_USER_SORTS.created_desc;
  return filtered.map(function(user, index) {
    return {user: user, index: index};
  }).sort(function(left, right) {
    const result = compareAdminUserSortValues(
      adminUserSortValue(left.user, sort.valueKey),
      adminUserSortValue(right.user, sort.valueKey),
    );
    return (result * sort.direction) || left.index - right.index;
  }).map(function(item) {
    return item.user;
  });
}

function adminUserDeviceCell(user) {
  const security = adminUserSecurity(user);
  const devices = adminUserDevices(user);
  const deviceCount = Number(security.historicalDeviceCount) || devices.length;
  const bannedCount = Number(security.bannedDeviceCount) || 0;
  if (devices.length === 0) {
    const latestName = [user.brand, user.model].filter(Boolean).join(' ');
    const latestSoftware = [
      user.androidVersion ? 'Android ' + user.androidVersion : '',
      Number(user.androidSdk) > 0 ? 'SDK ' + user.androidSdk : '',
      user.appVersion ? 'App ' + user.appVersion : '',
    ].filter(Boolean).join(' · ');
    const latestInfo = [latestName, latestSoftware].filter(Boolean).join(' · ');
    return latestInfo
      ? '<span class="user-admin-device-empty">' + esc(latestInfo) + ' · 暂无设备历史</span>'
      : '<span class="user-admin-device-empty">暂无历史设备关系</span>';
  }
  const displayDevices = devices.slice().sort(function(left, right) {
    return Number(Boolean(right.current)) - Number(Boolean(left.current));
  });
  const detailRows = displayDevices.map(function(device) {
    const name = [device.brand, device.model].filter(Boolean).join(' ') || '未登记设备';
    const relation = device.current ? '当前设备' : '历史设备';
    const blocked = device.blocked ? ' · 设备封禁' : '';
    const software = [
      device.androidVersion ? 'Android ' + device.androidVersion : '',
      Number(device.androidSdk) > 0 ? 'SDK ' + device.androidSdk : '',
      device.appVersion ? 'App ' + device.appVersion : '',
    ].filter(Boolean).join(' · ') || '暂无软件版本信息';
    return '<div class="user-admin-device-detail"><strong>' + esc(name) + '</strong> · ' + esc(relation + blocked) +
      '<br><span>设备 ID：' + esc(device.deviceId || '暂无') + ' · ' + esc(software) + '</span></div>';
  }).join('');
  const summaryDevice = displayDevices.find(function(device) { return device.current; }) || displayDevices[0];
  const summaryName = [summaryDevice.brand, summaryDevice.model].filter(Boolean).join(' ') || '未登记设备';
  const summarySoftware = [
    summaryDevice.androidVersion ? 'Android ' + summaryDevice.androidVersion : '',
    Number(summaryDevice.androidSdk) > 0 ? 'SDK ' + summaryDevice.androidSdk : '',
    summaryDevice.appVersion ? 'App ' + summaryDevice.appVersion : '',
  ].filter(Boolean).join(' · ');
  const summaryDeviceInfo = ' · ' + (summaryDevice.current ? '当前：' : '最近：') + esc(summaryName) +
    (summarySoftware ? ' · ' + esc(summarySoftware) : '');
  return '<details><summary>' + deviceCount + ' 台设备' + summaryDeviceInfo +
    (bannedCount ? ' · ' + bannedCount + ' 台受限' : '') + '</summary>' + detailRows + '</details>';
}

function adminUserAssociatedIpCell(user) {
  const ips = Array.isArray(user.associatedIps)
    ? user.associatedIps.filter(function(ip) { return typeof ip === 'string' && ip; }) : [];
  if (ips.length === 0) return '<span class="user-admin-ip-empty">暂无</span>';
  if (ips.length === 1) return '<code class="user-admin-ip-single">' + esc(ips[0]) + '</code>';
  return '<details class="user-admin-ip-details"><summary><code>' + esc(ips[0]) +
    '</code><span> +' + (ips.length - 1) + '</span></summary><div class="user-admin-ip-list">' +
    ips.map(function(ip) { return '<code>' + esc(ip) + '</code>'; }).join('') + '</div></details>';
}

function adminUserRegistrationIpCell(user) {
  const ip = String(user.registrationIp || '').trim();
  return ip
    ? '<code class="user-admin-ip-single">' + esc(ip) + '</code>'
    : '<span class="user-admin-ip-empty">未记录</span>';
}

function updateAdminUserSelectionControls(filtered) {
  const allUsers = adminUserData && Array.isArray(adminUserData.users) ? adminUserData.users : [];
  const knownUids = new Set(allUsers.map(function(user) { return String(user.uid || ''); }));
  adminUserSelection.forEach(function(uid) {
    if (!knownUids.has(uid)) adminUserSelection.delete(uid);
  });
  const selectedVisible = filtered.filter(function(user) {
    return adminUserSelection.has(String(user.uid || ''));
  }).length;
  const selectAll = el('userAdminSelectAll');
  const count = el('userAdminSelectionCount');
  const selectedTotal = adminUserSelection.size;
  const hiddenSelected = selectedTotal - selectedVisible;
  if (count) count.textContent = '已选择 ' + selectedTotal + ' 个用户' +
    (hiddenSelected ? '，其中 ' + hiddenSelected + ' 个不在当前结果中' : '');
  const clearButton = el('userAdminClearSelection');
  if (clearButton) clearButton.disabled = selectedTotal === 0 || adminUserBatchBusy;
  if (selectAll) {
    selectAll.disabled = filtered.length === 0 || adminUserBatchBusy;
    selectAll.checked = filtered.length > 0 && selectedVisible === filtered.length;
    selectAll.indeterminate = selectedVisible > 0 && selectedVisible < filtered.length;
  }
  const banButton = el('userAdminBatchBan');
  const unbanButton = el('userAdminBatchUnban');
  const deleteButton = el('userAdminBatchDelete');
  if (banButton) banButton.disabled = selectedTotal === 0 || adminUserBatchBusy;
  if (unbanButton) unbanButton.disabled = selectedTotal === 0 || adminUserBatchBusy;
  if (deleteButton) deleteButton.disabled = selectedTotal === 0 || adminUserBatchBusy;
  document.querySelectorAll('[data-admin-user-select]').forEach(function(input) { input.disabled = adminUserBatchBusy; });
  document.querySelectorAll('[data-admin-zero-filter]').forEach(function(button) {
    const active = adminUserZeroFilters[button.dataset.adminZeroFilter] === true;
    button.classList.toggle('active', active);
    button.setAttribute('aria-pressed', active ? 'true' : 'false');
  });
}

function renderAdminUsers() {
  const host = el('userAdminTable');
  const summary = el('userAdminSummary');
  if (!host || !summary) return;
  syncAdminUserFilterControls();
  const users = adminUserData && Array.isArray(adminUserData.users)
    ? adminUserData.users : [];
  const filtered = adminUserList();
  updateAdminUserSelectionControls(filtered);
  const sort = ADMIN_USER_SORTS[value('userAdminSort')] || ADMIN_USER_SORTS.created_desc;
  summary.textContent = '共 ' + users.length + ' 个用户 · 当前显示 ' + filtered.length + ' 个 · 已选择 ' + adminUserSelection.size + ' 个 · ' + sort.label;
  if (filtered.length === 0) {
    host.innerHTML = '<div class="user-table-empty">没有匹配的用户</div>';
    return;
  }
  const rows = filtered.map(function(user) {
    const uid = String(user.uid || '');
    const banned = user.accountType === 'banned';
    const today = user.today || {};
    const month = user.month || {};
    const bannedDeviceCount = Number(adminUserSecurity(user).bannedDeviceCount) || 0;
    const nickname = user.nickname || '未命名用户';
    const identityType = user.identityType === 'bot' ? 'bot' : 'human';
    const membershipStatus = user.vipActive === true ? '会员' : '非会员';
    const vipExpiresAt = String(user.vipExpiresAt || '')
      .replace('T', ' ')
      .replace(/(?:Z|[+-]\d{2}:\d{2})$/, '')
      .slice(0, 16);
    const registrationTime = String(user.createdAt || '')
      .replace('T', ' ')
      .replace(/(?:Z|[+-]\d{2}:\d{2})$/, '');
    return '<tr class="' + (banned ? 'banned' : '') + '" data-admin-user-row="' + esc(uid) + '">' +
      '<td><input class="user-admin-checkbox" type="checkbox" data-admin-user-select="' + esc(uid) + '"' + (adminUserSelection.has(uid) ? ' checked' : '') + ' aria-label="选择用户 ' + esc(nickname) + '"></td>' +
      '<td class="user-admin-nickname">' + esc(nickname) + '</td>' +
      '<td><span class="user-admin-cell-ellipsis">' + esc(user.email || '—') + '</span></td>' +
      '<td><span class="user-admin-cell-ellipsis user-admin-uid-value">' + esc(uid) + '</span></td>' +
      '<td><span class="user-admin-cell-ellipsis user-admin-registration-time" title="' + esc(registrationTime) + '">' + esc(registrationTime || '—') + '</span></td>' +
      '<td class="user-admin-registration-ip">' + adminUserRegistrationIpCell(user) + '</td>' +
      '<td>' + (banned ? '封禁' : '正常') + '</td>' +
      '<td>' + esc(adminUserIdentityLabel(identityType)) + '</td>' +
      '<td>' + esc(membershipStatus) + '</td>' +
      '<td>' + esc(vipExpiresAt || '—') + '</td>' +
      '<td class="user-admin-device-cell">' + adminUserDeviceCell(user) + '</td>' +
      '<td>' + bannedDeviceCount + '</td>' +
      '<td>' + formatMegabytes(today.totalMb) + '</td>' +
      '<td>' + formatMegabytes(month.totalMb) + '</td>' +
      '<td>' + formatMegabytes(user.totalMb) + '</td>' +
      '<td>' + esc(user.lastReportAt || '暂无') + '</td>' +
      '<td class="user-admin-ip-cell">' + adminUserAssociatedIpCell(user) + '</td>' +
      '<td><button class="secondary" type="button" data-account-action="open-device-sessions" data-user-uid="' + esc(uid) + '">登录设备</button></td>' +
      '</tr>';
  }).join('');
  host.innerHTML = '<table class="traffic-detail-table user-admin-table" aria-label="用户总表">' +
    '<thead><tr><th><input class="user-admin-checkbox" id="userAdminSelectAll" type="checkbox" aria-label="全选当前结果" title="全选当前结果" data-account-action="select-all"></th><th>昵称</th><th>邮箱</th><th>UID</th><th>注册时间</th><th>注册 IP</th><th>封禁状态</th><th>风控状态</th><th>会员状态</th><th>VIP 到期时间</th><th>设备信息</th><th>受限设备数</th><th>今日流量</th><th>本月流量</th><th>累计流量</th><th>最后上报</th><th>关联 IP</th><th>登录会话</th></tr></thead>' +
    '<tbody>' + rows + '</tbody></table>';
  applyAdminUserColumnVisibility();
  host.querySelectorAll('[data-admin-user-select]').forEach(function(input) {
    input.addEventListener('change', function() {
      const uid = input.dataset.adminUserSelect;
      if (input.checked) adminUserSelection.add(uid);
      else adminUserSelection.delete(uid);
      updateAdminUserSelectionControls(adminUserList());
    });
  });
  updateAdminUserSelectionControls(filtered);
}

function clearAdminUserSelection() {
  if (adminUserBatchBusy) return;
  adminUserSelection.clear();
  renderAdminUsers();
}

function toggleAllAdminUsers(checked) {
  if (adminUserBatchBusy) return;
  adminUserList().forEach(function(user) {
    const uid = String(user.uid || '');
    if (checked) adminUserSelection.add(uid);
    else adminUserSelection.delete(uid);
  });
  renderAdminUsers();
}

function toggleAdminUserZeroFilter(key) {
  if (!Object.prototype.hasOwnProperty.call(adminUserZeroFilters, key)) return;
  adminUserZeroFilters[key] = !adminUserZeroFilters[key];
  renderAdminUsers();
}

async function readAdminApi(path, options) {
  const response = await fetch(ADMIN_API_BASE + path, Object.assign({headers: headers()}, options || {}));
  const data = parseResponseJson(await response.text());
  if (!response.ok) throw new Error(adminErrorMessage(data.error, '操作失败（HTTP ' + response.status + '）'));
  return data;
}

async function loadAdminDeviceLoginPolicy() {
  if (adminDeviceLoginPolicyLoading) return;
  adminDeviceLoginPolicyLoading = true;
  try {
    const data = await readAdminApi('/device-login-policy');
    const policy = data.policy || {};
    const enabled = el('deviceLoginLimitEnabled');
    const standard = el('deviceLoginStandardLimit');
    const vip = el('deviceLoginVipLimit');
    if (enabled) enabled.checked = policy.enabled === true;
    if (standard) standard.value = String(policy.standardMaxDevices || 3);
    if (vip) vip.value = String(policy.vipMaxDevices || 5);
  } catch (error) {
    show(error.message || '设备登录策略读取失败', true);
  } finally {
    adminDeviceLoginPolicyLoading = false;
  }
}

async function saveAdminDeviceLoginPolicy() {
  const standardMaxDevices = Number(value('deviceLoginStandardLimit'));
  const vipMaxDevices = Number(value('deviceLoginVipLimit'));
  if (![standardMaxDevices, vipMaxDevices].every(function(count) {
    return Number.isSafeInteger(count) && count >= 1 && count <= 1000;
  })) {
    show('普通用户和 VIP 用户上限都必须是 1 至 1000 的整数', true);
    return;
  }
  try {
    await readAdminApi('/device-login-policy', {
      method: 'PATCH',
      body: JSON.stringify({
        enabled: Boolean(el('deviceLoginLimitEnabled') && el('deviceLoginLimitEnabled').checked),
        standardMaxDevices: standardMaxDevices,
        vipMaxDevices: vipMaxDevices,
      }),
    });
    show('设备登录策略已保存');
  } catch (error) {
    show(error.message || '设备登录策略保存失败', true);
  }
}

function formatSessionDate(value) {
  return String(value || '').replace('T', ' ').replace(/(?:Z|[+-]\d{2}:\d{2})$/, '').slice(0, 19) || '暂无';
}

function renderAdminUserDeviceSessions(data) {
  const host = el('userAdminDeviceSessionContent');
  if (!host) return;
  if (!data) {
    host.innerHTML = '<p class="user-admin-session-summary">正在读取有效登录会话…</p>';
    return;
  }
  const quota = data.quota || {};
  const maxDevices = quota.maxDevices == null ? '不限制' : String(quota.maxDevices) + ' 台';
  const devices = Array.isArray(data.devices) ? data.devices : [];
  const overrideValue = data.userMaxDevices == null ? '' : String(data.userMaxDevices);
  const rows = devices.map(function(device) {
    const name = [device.brand, device.model].filter(Boolean).join(' ') || '未知设备';
    const version = [device.androidVersion ? 'Android ' + device.androidVersion : '', device.appVersion ? 'App ' + device.appVersion : '']
      .filter(Boolean).join(' · ') || '暂无版本信息';
    return '<tr><td>' + esc(name) + '<br><span>' + esc(version) + '</span></td>' +
      '<td>' + esc(formatSessionDate(device.loginAt)) + '</td>' +
      '<td>' + esc(formatSessionDate(device.lastActiveAt)) + '</td>' +
      '<td><button class="danger" type="button" data-account-action="revoke-user-device" data-device-row="' + Number(device.id) + '">撤销会话</button></td></tr>';
  }).join('');
  host.innerHTML = '<p class="user-admin-session-summary">当前有效登录设备：' + Number(quota.currentDevices || 0) + ' / ' + maxDevices +
    (quota.enabled ? '' : '（全局已关闭限制）') + '。覆盖额度：' + (overrideValue || '跟随全局默认') + '</p>' +
    '<div class="user-admin-session-limit"><label>用户专属上限（1–1000）<input id="userDeviceLimitInput" type="number" min="1" max="1000" value="' + esc(overrideValue) + '" placeholder="全局默认"></label>' +
    '<button type="button" data-account-action="save-user-device-limit">保存额度</button>' +
    '<button class="secondary" type="button" data-account-action="reset-user-device-limit">恢复全局默认</button></div>' +
    '<div class="user-admin-session-actions"><button class="danger" type="button" data-account-action="revoke-user-all-devices">撤销全部设备会话</button></div>' +
    (rows ? '<div class="traffic-detail-wrap"><table class="user-admin-session-table"><thead><tr><th>设备</th><th>登录时间</th><th>最近活跃</th><th>操作</th></tr></thead><tbody>' + rows + '</tbody></table></div>' : '<p class="user-admin-session-summary">当前没有有效登录设备。</p>');
}

async function refreshAdminUserDeviceSessions() {
  if (!adminUserDeviceSessionUid) return;
  const data = await readAdminApi('/users/' + encodeURIComponent(adminUserDeviceSessionUid) + '/device-sessions');
  adminUserDeviceSessionData = data;
  renderAdminUserDeviceSessions(data);
}

async function openAdminUserDeviceSessions(uid) {
  adminUserDeviceSessionUid = String(uid || '');
  adminUserDeviceSessionData = null;
  const dialog = el('userAdminDeviceSessionDialog');
  renderAdminUserDeviceSessions(null);
  if (dialog && typeof dialog.showModal === 'function' && !dialog.open) dialog.showModal();
  try {
    await refreshAdminUserDeviceSessions();
  } catch (error) {
    const host = el('userAdminDeviceSessionContent');
    if (host) host.textContent = error.message || '登录设备读取失败';
  }
}

async function saveAdminUserDeviceLimit(reset) {
  if (!adminUserDeviceSessionUid) return;
  const maxDevices = Number(value('userDeviceLimitInput'));
  if (!reset && (!Number.isSafeInteger(maxDevices) || maxDevices < 1 || maxDevices > 1000)) {
    show('用户专属上限必须是 1 至 1000 的整数', true);
    return;
  }
  try {
    const suffix = '/users/' + encodeURIComponent(adminUserDeviceSessionUid) + '/device-limit';
    const data = await readAdminApi(suffix, reset
      ? {method: 'DELETE'}
      : {method: 'PATCH', body: JSON.stringify({maxDevices: maxDevices})});
    adminUserDeviceSessionData = data;
    renderAdminUserDeviceSessions(data);
    show(reset ? '已恢复全局默认额度' : '用户专属额度已保存');
  } catch (error) {
    show(error.message || '用户专属额度保存失败', true);
  }
}

async function revokeAdminUserDevice(deviceRowId) {
  if (!adminUserDeviceSessionUid || !confirm('撤销该设备的登录会话？该设备下一次访问时需要重新登录。')) return;
  try {
    await readAdminApi('/users/' + encodeURIComponent(adminUserDeviceSessionUid) + '/device-sessions/' + Number(deviceRowId), {method: 'DELETE'});
    await refreshAdminUserDeviceSessions();
    show('设备会话已撤销');
  } catch (error) {
    show(error.message || '设备会话撤销失败', true);
  }
}

async function revokeAdminUserAllDevices() {
  if (!adminUserDeviceSessionUid || !confirm('撤销该账户的全部有效设备会话？所有设备都需要重新登录。')) return;
  try {
    await readAdminApi('/users/' + encodeURIComponent(adminUserDeviceSessionUid) + '/device-sessions', {method: 'DELETE'});
    await refreshAdminUserDeviceSessions();
    show('该账户的设备会话已全部撤销');
  } catch (error) {
    show(error.message || '设备会话撤销失败', true);
  }
}

function closeAdminUserDeviceSessions() {
  const dialog = el('userAdminDeviceSessionDialog');
  if (dialog && dialog.open) dialog.close();
  adminUserDeviceSessionUid = '';
  adminUserDeviceSessionData = null;
}

export async function loadAdminUsers(force) {
  if (adminUserLoading) return false;
  if (adminUserData && !force) {
    renderAdminUsers();
    return true;
  }
  const host = el('userAdminTable');
  adminUserLoading = true;
  if (host) host.innerHTML = '<div class="loading-state">正在读取用户、安全和设备数据…</div>';
  try {
    const responses = await Promise.all([
      fetch(ADMIN_API_BASE + '/users', {headers: headers()}),
      fetch(ADMIN_API_BASE + '/security/accounts', {headers: headers()}),
    ]);
    const userData = parseResponseJson(await responses[0].text());
    const securityData = parseResponseJson(await responses[1].text());
    if (!responses[0].ok) {
      throw new Error(adminErrorMessage(userData.error, '用户数据读取失败（HTTP ' + responses[0].status + '）'));
    }
    if (!responses[1].ok) {
      throw new Error(adminErrorMessage(securityData.error, '安全数据读取失败（HTTP ' + responses[1].status + '）'));
    }
    adminUserData = Object.assign({}, userData, {securityAccounts: securityData.accounts || []});
    renderAdminUsers();
    return true;
  } catch (error) {
    if (host) host.innerHTML = '<div class="error-state">用户总表读取失败</div>';
    show((error && error.message) || '用户总表读取失败，请检查网络', true);
    return false;
  } finally {
    adminUserLoading = false;
  }
}

async function batchSetAdminUserBan(banned) {
  if (adminUserBatchBusy) return false;
  const uids = Array.from(adminUserSelection);
  if (uids.length === 0) {
    show('请先选择用户', true);
    return false;
  }
  if (uids.length > 100) {
    show('单次最多选择 100 个用户', true);
    return false;
  }
  const action = banned ? '封禁' : '解封';
  if (!confirm('确定要' + action + '选中的 ' + uids.length + ' 个账户吗？选择范围包括当前筛选隐藏的账户。')) return false;
  adminUserBatchBusy = true;
  updateAdminUserSelectionControls(adminUserList());
  try {
    const response = await fetch(ADMIN_API_BASE + '/users/batch', {
      method: 'PATCH',
      headers: headers(),
      body: JSON.stringify({uids: uids, accountType: banned ? 'banned' : 'active'}),
    });
    const data = parseResponseJson(await response.text());
    if (!response.ok) {
      show(adminErrorMessage(data.error, action + '失败（HTTP ' + response.status + '）'), true);
      return false;
    }
    adminUserSelection.clear();
    show('已' + action + ' ' + (Number(data.changed) || uids.length) + ' 个账户');
    await loadAdminUsers(true);
    return true;
  } catch (_) {
    show(action + '失败，请检查网络', true);
    return false;
  } finally {
    adminUserBatchBusy = false;
    updateAdminUserSelectionControls(adminUserList());
  }
}

async function batchDeleteAdminUsers() {
  if (adminUserBatchBusy) return false;
  const uids = Array.from(adminUserSelection);
  if (uids.length === 0) {
    show('请先选择用户', true);
    return false;
  }
  if (uids.length > 100) {
    show('单次最多选择 100 个用户', true);
    return false;
  }
  if (!confirm('确定永久删除选中的 ' + uids.length + ' 个账户及其全部流量统计吗？包括当前筛选隐藏的已选账户，此操作不可恢复。')) {
    return false;
  }
  adminUserBatchBusy = true;
  updateAdminUserSelectionControls(adminUserList());
  try {
    const response = await fetch(ADMIN_API_BASE + '/users/batch', {
      method: 'DELETE',
      headers: headers(),
      body: JSON.stringify({uids: uids}),
    });
    const data = parseResponseJson(await response.text());
    if (!response.ok) {
      show(adminErrorMessage(data.error, '删除用户失败（HTTP ' + response.status + '）'), true);
      return false;
    }
    uids.forEach(function(uid) {
      adminUserSelection.delete(uid);
    });
    const refreshed = await loadAdminUsers(true);
    show(refreshed
      ? '已删除 ' + (Number(data.changed) || 0) + ' 个账户及其流量统计'
      : '账户删除成功，但用户列表刷新失败', !refreshed);
    return true;
  } catch (_) {
    show('删除用户失败，请检查网络', true);
    return false;
  } finally {
    adminUserBatchBusy = false;
    updateAdminUserSelectionControls(adminUserList());
  }
}

function csvAdminCell(value) {
  return '"' + String(value == null ? '' : value).split('"').join('""') + '"';
}

function exportAdminUsersCsv() {
  const users = adminUserList();
  if (users.length === 0) {
    show('当前没有可导出的用户', true);
    return;
  }
  const lines = [['UID', '昵称', '邮箱', '注册时间', '注册IP', '封禁状态', '风控状态', '历史设备数', '封禁设备数', '品牌', '型号', 'Android', 'App版本', '今日流量MB', '本月流量MB', '累计流量MB', '最后上报', '关联IP']];
  users.forEach(function(user) {
    const security = adminUserSecurity(user);
    lines.push([user.uid, user.nickname, user.email, user.createdAt, user.registrationIp,
      user.accountType === 'banned' ? '封禁' : '正常',
      adminUserIdentityLabel(user.identityType),
      security.historicalDeviceCount, security.bannedDeviceCount,
      user.brand, user.model, user.androidVersion, user.appVersion,
      user.today && user.today.totalMb, user.month && user.month.totalMb, user.totalMb, user.lastReportAt,
      Array.isArray(user.associatedIps) ? user.associatedIps.join('；') : '']);
  });
  const blob = new Blob(['\ufeff' + lines.map(function(line) { return line.map(csvAdminCell).join(','); }).join('\n')], {type: 'text/csv;charset=utf-8'});
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = 'users-' + new Date().toISOString().slice(0, 10) + '.csv';
  link.click();
  URL.revokeObjectURL(url);
  show('已导出 ' + users.length + ' 个用户');
}

export function isAdminUserBatchBusy() {
  return adminUserBatchBusy;
}

export function openAdminUsers() {
  void loadAdminDeviceLoginPolicy();
  if (!adminUserData && !adminUserLoading) void loadAdminUsers();
}

export function initializeAdminUsers() {
  bindActions('input', 'data-account-action', { render: renderAdminUsers });
  bindActions('change', 'data-account-action', {
    render: renderAdminUsers,
    'select-all': function(input) { toggleAllAdminUsers(input.checked); },
  });
  bindActions('click', 'data-account-action', {
    'save-device-policy': saveAdminDeviceLoginPolicy,
    'open-device-sessions': function(button) { void openAdminUserDeviceSessions(button.dataset.userUid); },
    'close-device-sessions': closeAdminUserDeviceSessions,
    'save-user-device-limit': function() { void saveAdminUserDeviceLimit(false); },
    'reset-user-device-limit': function() { void saveAdminUserDeviceLimit(true); },
    'revoke-user-device': function(button) { void revokeAdminUserDevice(Number(button.dataset.deviceRow)); },
    'revoke-user-all-devices': function() { void revokeAdminUserAllDevices(); },
    'zero-today': function() { toggleAdminUserZeroFilter('today'); },
    'zero-month': function() { toggleAdminUserZeroFilter('month'); },
    'zero-total': function() { toggleAdminUserZeroFilter('total'); },
    'show-columns': openAdminUserColumnDialog,
    'close-columns': closeAdminUserColumnDialog,
    'reset-columns': resetAdminUserColumnVisibility,
    export: exportAdminUsersCsv,
    'clear-selection': clearAdminUserSelection,
    ban: function() { void batchSetAdminUserBan(true); },
    unban: function() { void batchSetAdminUserBan(false); },
    delete: batchDeleteAdminUsers,
  });
}
