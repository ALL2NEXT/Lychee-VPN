import { getAdminSession, hasAdminSession } from "../core/session/admin-session.client.js";
import { show } from "../shared/components/status.client.js";
import { isAdminUserBatchBusy, loadAdminDeviceLoginPolicy, loadAdminUsers } from "../modules/account/index.client.js";
import { isAdminDeviceBatchBusy, loadAdminDevices } from "../modules/device/index.client.js";
import { loadDashboard, refreshTrafficChart } from "../modules/dashboard/index.client.js";
import { loadVipCodes } from "../modules/membership/index.client.js";
import { loadAdminNotifications } from "../modules/notification/index.client.js";
import { loadClientSecurityReports } from "../modules/security/index.client.js";
import { isSubscriptionRefreshInFlight } from "../modules/subscription/index.client.js";
import { loadSystemLogs, loadSystemLogRecordingSettings } from "../modules/system-log/index.client.js";
import { isSettingsRefreshBlocked, refreshAdminSettingsPanel } from "./settings.client.js";

const ADMIN_PANEL_AUTO_REFRESH_INTERVAL_MS = 30000;
const ADMIN_PANEL_AUTO_REFRESH_KEY = 'admin.panel-auto-refresh.v1';
const adminPanelAutoRefreshPreferences = readAdminPanelAutoRefreshPreferences();
let adminPanelAutoRefreshTimer = null;
let adminPanelRefreshInFlight = null;

function readAdminPanelAutoRefreshPreferences() {
  try {
    const saved = JSON.parse(window.localStorage.getItem(ADMIN_PANEL_AUTO_REFRESH_KEY) || '{}');
    return saved && typeof saved === 'object' && !Array.isArray(saved) ? saved : {};
  } catch (_) {
    return {};
  }
}
function currentAdminPanelName() {
  const panel = document.querySelector('.tab-panel.active[data-panel]');
  return panel ? panel.dataset.panel : '';
}
async function refreshAdminUsersPanel() {
  const refreshed = await Promise.all([loadAdminUsers(true), loadAdminDevices(true)]);
  return refreshed.every(Boolean);
}
function adminPanelRefreshBlockReason(panelName) {
  if (isSettingsRefreshBlocked(panelName)) {
    return '当前模块有未保存修改或正在保存，请稍后刷新';
  }
  if (panelName === 'users' && isAdminUserBatchBusy()) {
    return '账户批量操作进行中，请稍后再刷新';
  }
  if (panelName === 'users' && isAdminDeviceBatchBusy()) {
    return '设备批量操作进行中，请稍后再刷新';
  }
  const notificationEditor = document.getElementById('notificationEditor');
  if (panelName === 'notifications' && notificationEditor && !notificationEditor.hidden) {
    return '通知编辑窗口打开时暂停刷新';
  }
  if (panelName === 'subscriptions' && isSubscriptionRefreshInFlight()) {
    return '订阅更新进行中，请稍后再刷新';
  }
  return '';
}
export async function refreshCurrentAdminPanel(automatic) {
  const panelName = currentAdminPanelName();
  const button = document.getElementById('dashboardRefreshButton');
  const refreshLabel = button && button.querySelector('[data-dashboard-refresh-label]');
  const refreshers = {
    'user-trends': function() { return loadDashboard(); },
    'traffic-trends': function() { return refreshTrafficChart(); },
    'profile-ratio': function() { return loadDashboard(); },
    'users': refreshAdminUsersPanel,
    'registration-control': function() { return refreshAdminSettingsPanel('registration-control'); },
    'login-policy': function() { return loadAdminDeviceLoginPolicy(); },
    'vip-codes': function() { return loadVipCodes(); },
    'subscriptions': function() { return refreshAdminSettingsPanel('subscriptions'); },
    'about-page': function() { return refreshAdminSettingsPanel('about-page'); },
    'update-management': function() { return refreshAdminSettingsPanel('update-management'); },
    'notifications': function() { return loadAdminNotifications(); },
    'environment-anomalies': function() { return loadClientSecurityReports(true); },
    'system-logs': function() { return loadSystemLogs(true); },
    'system-log-settings': function() { return loadSystemLogRecordingSettings(true); }
  };
  if (!hasAdminSession() || adminPanelRefreshInFlight) return false;
  const refresh = refreshers[panelName];
  if (!refresh) {
    if (!automatic) show('当前页面没有可刷新的数据');
    return false;
  }
  const blockReason = adminPanelRefreshBlockReason(panelName);
  if (blockReason) {
    if (!automatic) show(blockReason, true);
    return false;
  }

  const session = getAdminSession();
  adminPanelRefreshInFlight = session;
  if (button) {
    button.disabled = true;
    button.setAttribute('aria-busy', 'true');
    if (refreshLabel) refreshLabel.textContent = '刷新中…';
  }
  try {
    const refreshed = await refresh();
    if (refreshed === false) return false;
    return true;
  } catch (error) {
    if (!automatic && error?.name !== 'AbortError' && getAdminSession() === session && currentAdminPanelName() === panelName) {
      show('当前页面刷新失败：' + ((error && error.message) || '请检查网络'), true);
    }
    return false;
  } finally {
    if (adminPanelRefreshInFlight === session) resetPanelRefreshButton();
  }
}
export function syncAdminPanelAutoRefresh(panelName) {
  if (adminPanelAutoRefreshTimer) clearInterval(adminPanelAutoRefreshTimer);
  adminPanelAutoRefreshTimer = null;
  const activePanel = panelName || currentAdminPanelName();
  const toggle = document.getElementById('dashboardAutoRefreshToggle');
  const enabled = adminPanelAutoRefreshPreferences[activePanel] === true;
  if (toggle) toggle.checked = enabled;
  if (!enabled || !activePanel) return;
  adminPanelAutoRefreshTimer = setInterval(function() {
    if (!hasAdminSession() || document.hidden || currentAdminPanelName() !== activePanel) return;
    void refreshCurrentAdminPanel(true);
  }, ADMIN_PANEL_AUTO_REFRESH_INTERVAL_MS);
}
export function setAdminPanelAutoRefresh(enabled) {
  const panelName = currentAdminPanelName();
  if (!panelName) return;
  adminPanelAutoRefreshPreferences[panelName] = Boolean(enabled);
  try {
    window.localStorage.setItem(ADMIN_PANEL_AUTO_REFRESH_KEY, JSON.stringify(adminPanelAutoRefreshPreferences));
  } catch (_) {}
  syncAdminPanelAutoRefresh(panelName);
}
export function stopAdminPanelAutoRefresh() {
  if (adminPanelAutoRefreshTimer) clearInterval(adminPanelAutoRefreshTimer);
  adminPanelAutoRefreshTimer = null;
  resetPanelRefreshButton();
}

function resetPanelRefreshButton() {
  adminPanelRefreshInFlight = null;
  const button = document.getElementById('dashboardRefreshButton');
  if (!button) return;
  button.disabled = false;
  button.removeAttribute('aria-busy');
  const label = button.querySelector('[data-dashboard-refresh-label]');
  if (label) label.textContent = '刷新';
}
