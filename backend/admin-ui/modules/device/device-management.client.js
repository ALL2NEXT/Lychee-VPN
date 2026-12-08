import { bindActions } from "../../shared/util/actions.client.js";
import { ADMIN_API_BASE, headers, parseResponseJson, adminErrorMessage } from "../../core/network/admin-api.client.js";
import { el, value } from "../../shared/util/dom.client.js";
import { esc } from "../../shared/util/format.client.js";
import { show } from "../../shared/components/status.client.js";

let adminDeviceData = null;
let adminDeviceLoading = false;
let adminDeviceBatchBusy = false;
let refreshAdminAccountsAfterDeviceChange = function() { return Promise.resolve(true); };
const adminDeviceSelection = new Set();

function unlinkedAdminDevices() {
  const allDevices = adminDeviceData && Array.isArray(adminDeviceData.devices)
    ? adminDeviceData.devices : [];
  const search = String(value('adminDeviceSearch') || '').trim().toLowerCase();
  return allDevices.filter(function(device) {
    if (device.currentUid) return false;
    if (!search) return true;
    const searchable = [
      device.deviceId,
      device.historicalAccountCount,
      Array.isArray(device.linkedUids) ? device.linkedUids.join(' ') : '',
      device.brand,
      device.model,
      device.androidVersion,
      device.androidSdk,
      device.appVersion,
      device.activeBans,
    ].join(' ').toLowerCase();
    return searchable.indexOf(search) >= 0;
  });
}

function adminDeviceBanLabels(device) {
  const activeBans = Array.isArray(device.activeBans) ? device.activeBans : [];
  return activeBans.map(function(value) {
    const parts = String(value || '').split(':');
    const reason = parts.slice(1).join(':');
    if (reason === 'admin_device_ban') return '设备管理封禁';
    if (reason === 'client_security_report') return '安全上报封禁';
    return reason || parts[0] || '未知来源';
  });
}

function updateAdminDeviceSelectionControls() {
  const count = el('adminDeviceSelectionCount');
  if (count) count.textContent = '已选择 ' + adminDeviceSelection.size + ' 台设备';
  const selectVisibleButton = el('adminDeviceSelectVisible');
  const clearButton = el('adminDeviceClearSelection');
  const banButton = el('adminDeviceBatchBan');
  const unbanButton = el('adminDeviceBatchUnban');
  const actionsDisabled = adminDeviceSelection.size === 0 || adminDeviceBatchBusy || adminDeviceLoading || !adminDeviceData;
  if (selectVisibleButton) {
    selectVisibleButton.disabled = adminDeviceBatchBusy || adminDeviceLoading || !adminDeviceData ||
      document.querySelectorAll('[data-device-action="select-device"]').length === 0;
  }
  if (clearButton) clearButton.disabled = actionsDisabled;
  if (banButton) banButton.disabled = actionsDisabled;
  if (unbanButton) unbanButton.disabled = actionsDisabled;
  document.querySelectorAll('[data-device-action="select-device"]').forEach(function(input) {
    const deviceId = String(input.dataset.deviceId || '');
    input.checked = adminDeviceSelection.has(deviceId);
    input.disabled = adminDeviceBatchBusy;
  });
}

function renderUnlinkedAdminDevices() {
  const host = el('adminUnlinkedDevices');
  if (!host) return;
  const devices = unlinkedAdminDevices();
  const count = el('adminUnlinkedDeviceCount');
  if (count) count.textContent = String(devices.length);
  if (!devices.length) {
    host.innerHTML = '<div class="user-table-empty">当前没有匹配的设备</div>';
    updateAdminDeviceSelectionControls();
    return;
  }

  host.innerHTML = devices.map(function(device) {
    const deviceId = String(device.deviceId || '');
    const name = [device.brand, device.model].filter(Boolean).join(' ') || '未登记设备';
    const linkedUids = Array.isArray(device.linkedUids) ? device.linkedUids : [];
    const banLabels = adminDeviceBanLabels(device);
    const blocked = Boolean(device.blocked) || Number(device.activeBanCount) > 0;
    const platform = [
      device.androidVersion ? 'Android ' + device.androidVersion : '',
      Number(device.androidSdk) > 0 ? 'SDK ' + device.androidSdk : '',
      device.appVersion ? 'App ' + device.appVersion : '',
    ].filter(Boolean).join(' · ') || '暂无版本信息';
    return '<label class="user-admin-unlinked-device"><input class="user-admin-checkbox" type="checkbox" data-device-action="select-device" data-device-id="' +
      esc(deviceId) + '" aria-label="选择设备 ' + esc(name) + '"><span><strong>' + esc(name) + '</strong> · ' +
      (blocked ? '设备封禁' : '正常') + '<br><code>' + esc(deviceId) + '</code><br><span>' + esc(platform) +
      '</span><br><span>历史账户：' + esc(linkedUids.join('、') || '无') +
      (banLabels.length ? ' · ' + esc(banLabels.join('、')) : '') + '</span></span></label>';
  }).join('');
  updateAdminDeviceSelectionControls();
}

function toggleAdminDeviceSelection(input) {
  const deviceId = String(input.dataset.deviceId || '');
  if (!deviceId) return;
  if (input.checked) adminDeviceSelection.add(deviceId);
  else adminDeviceSelection.delete(deviceId);
  updateAdminDeviceSelectionControls();
}

function clearAdminDeviceSelection() {
  if (adminDeviceBatchBusy) return;
  adminDeviceSelection.clear();
  updateAdminDeviceSelectionControls();
}

function selectVisibleAdminDevices() {
  if (adminDeviceBatchBusy) return;
  document.querySelectorAll('[data-device-action="select-device"]').forEach(function(input) {
    const deviceId = String(input.dataset.deviceId || '');
    if (deviceId) adminDeviceSelection.add(deviceId);
  });
  updateAdminDeviceSelectionControls();
}

async function batchSetAdminDeviceBan(action) {
  if (adminDeviceBatchBusy) return false;
  const deviceIds = Array.from(adminDeviceSelection);
  if (!deviceIds.length) {
    show('请先在设备信息中选择设备', true);
    return false;
  }
  if (deviceIds.length > 100) {
    show('单次最多选择 100 台设备', true);
    return false;
  }
  const banning = action === 'ban';
  const confirmMessage = banning
    ? '确定封禁所选 ' + deviceIds.length + ' 台设备吗？这些设备将无法登录、注册或注销账户。'
    : '确定解除所选设备的设备管理封禁吗？安全审核产生的其他封禁仍会生效。';
  if (!confirm(confirmMessage)) return false;

  adminDeviceBatchBusy = true;
  updateAdminDeviceSelectionControls();
  try {
    const response = await fetch(ADMIN_API_BASE + '/devices/batch', {
      method: 'PATCH',
      headers: headers(),
      body: JSON.stringify({deviceIds: deviceIds, action: action}),
    });
    const data = parseResponseJson(await response.text());
    if (!response.ok) {
      show(adminErrorMessage(data.error, '设备封禁操作失败（HTTP ' + response.status + '）'), true);
      return false;
    }
    adminDeviceSelection.clear();
    const refreshed = await loadAdminDevices(true);
    const accountsRefreshed = await refreshAdminAccountsAfterDeviceChange();
    const changed = Number(data.changedDeviceCount) || 0;
    if (changed === 0 && !banning) {
      show('未发现可解除的设备管理封禁；其他来源的封禁仍保持有效', false);
    } else {
      show((banning ? '设备封禁完成：' : '设备解封完成：') + changed + ' 台' +
        (refreshed && accountsRefreshed ? '' : '；设备状态刷新失败'), !(refreshed && accountsRefreshed));
    }
    return true;
  } catch (error) {
    show('设备封禁操作失败：' + ((error && error.message) || '请检查网络'), true);
    return false;
  } finally {
    adminDeviceBatchBusy = false;
    updateAdminDeviceSelectionControls();
  }
}

export async function loadAdminDevices(force) {
  if (adminDeviceLoading) return false;
  if (adminDeviceData && !force) {
    renderUnlinkedAdminDevices();
    return true;
  }
  const host = el('adminUnlinkedDevices');
  adminDeviceLoading = true;
  if (host) host.innerHTML = '<div class="loading-state">读取设备数据中…</div>';
  try {
    const response = await fetch(ADMIN_API_BASE + '/devices?limit=1000', {headers: headers()});
    const data = parseResponseJson(await response.text());
    if (!response.ok) throw new Error(data.error || ('HTTP ' + response.status));
    adminDeviceData = data;
    const knownIds = new Set((Array.isArray(data.devices) ? data.devices : []).map(function(device) {
      return String(device.deviceId || '');
    }));
    adminDeviceSelection.forEach(function(deviceId) {
      if (!knownIds.has(deviceId)) adminDeviceSelection.delete(deviceId);
    });
    renderUnlinkedAdminDevices();
    return true;
  } catch (error) {
    if (host) host.innerHTML = '<div class="error-state">设备数据读取失败</div>';
    show('设备数据读取失败：' + ((error && error.message) || '请检查网络'), true);
    return false;
  } finally {
    adminDeviceLoading = false;
    updateAdminDeviceSelectionControls();
  }
}

export function isAdminDeviceBatchBusy() {
  return adminDeviceBatchBusy;
}

export function resetAdminDevices() {
  adminDeviceData = null;
  adminDeviceLoading = false;
  adminDeviceBatchBusy = false;
  adminDeviceSelection.clear();
  const search = el('adminDeviceSearch');
  if (search) search.value = '';
  const host = el('adminUnlinkedDevices');
  if (host) host.innerHTML = '<div class="loading-state">读取设备数据中</div>';
  updateAdminDeviceSelectionControls();
}

export function initializeAdminDevices(options) {
  const config = options || {};
  if (typeof config.refreshAccounts === 'function') refreshAdminAccountsAfterDeviceChange = config.refreshAccounts;
  bindActions('input', 'data-device-action', {'render-unlinked': renderUnlinkedAdminDevices});
  bindActions('change', 'data-device-action', {'select-device': toggleAdminDeviceSelection});
  bindActions('click', 'data-device-action', {
    'select-visible': selectVisibleAdminDevices,
    'clear-selection': clearAdminDeviceSelection,
    ban: function() { void batchSetAdminDeviceBan('ban'); },
    unban: function() { void batchSetAdminDeviceBan('unban'); },
  });
  document.addEventListener('admin-user-table-rendered', updateAdminDeviceSelectionControls);
}
