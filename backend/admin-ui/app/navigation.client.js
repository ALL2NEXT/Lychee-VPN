import { show } from "../shared/components/status.client.js";
import { openAdminDeviceLoginPolicy, openAdminUsers } from "../modules/account/index.client.js";
import { loadAdminDevices } from "../modules/device/index.client.js";
import { setAppUpdatePageActive } from "../modules/configuration/index.client.js";
import { openVipCodes } from "../modules/membership/index.client.js";
import { loadClientSecurityReports } from "../modules/security/index.client.js";
import { loadSystemLogRecordingSettings, openSystemLogs } from "../modules/system-log/index.client.js";
import { refreshCurrentAdminPanel, setAdminPanelAutoRefresh, syncAdminPanelAutoRefresh } from "./panel-refresh.client.js";

const ADMIN_NAV_EXPANDED_KEY = 'admin.navigation-expanded.v1';
let expandedAdminNavGroups = new Set(['dashboard']);

function navigationGroups() {
  return Array.from(document.querySelectorAll('.nav-group'));
}

function setNavigationGroupExpanded(group, expanded) {
  const parent = group.querySelector('.nav-parent');
  const submenu = group.querySelector('.nav-submenu');
  if (parent) parent.setAttribute('aria-expanded', expanded ? 'true' : 'false');
  if (submenu) submenu.hidden = !expanded;
}

function applyNavigationExpandedGroups() {
  navigationGroups().forEach(function(group) {
    setNavigationGroupExpanded(group, expandedAdminNavGroups.has(group.dataset.navGroup));
  });
}

function persistNavigationExpandedGroups() {
  try {
    window.localStorage.setItem(ADMIN_NAV_EXPANDED_KEY, JSON.stringify(Array.from(expandedAdminNavGroups)));
  } catch (_) {}
}

function readNavigationExpandedGroups() {
  try {
    const stored = window.localStorage.getItem(ADMIN_NAV_EXPANDED_KEY);
    if (stored == null) return new Set(['dashboard']);
    const values = JSON.parse(stored);
    const validNames = new Set(navigationGroups().map(function(group) { return group.dataset.navGroup; }));
    return new Set(Array.isArray(values) ? values.filter(function(name) { return validNames.has(name); }) : []);
  } catch (_) {
    return new Set(['dashboard']);
  }
}

export function activateTab(name) {
  const tab = document.querySelector('.tab-button[data-tab="' + name + '"]');
  const title = document.getElementById('dashboardTitle');
  if (title) title.textContent = tab ? tab.textContent.trim() : '';
  show('');
  document.body.classList.toggle('subscriptions-fullscreen', name === 'subscriptions');
  document.querySelectorAll('.tab-button[data-tab]').forEach(function(button) {
    const active = button.dataset.tab === name;
    button.classList.toggle('active', active);
    button.setAttribute('aria-selected', active ? 'true' : 'false');
  });

  let activeGroupFound = false;
  navigationGroups().forEach(function(group) {
    const containsActiveTab = Array.from(group.querySelectorAll('.tab-button[data-tab]')).some(function(button) {
      return button.dataset.tab === name;
    });
    if (containsActiveTab) {
      expandedAdminNavGroups.add(group.dataset.navGroup);
      activeGroupFound = true;
    }
  });
  if (activeGroupFound) persistNavigationExpandedGroups();
  applyNavigationExpandedGroups();

  document.querySelectorAll('.tab-panel').forEach(function(panel) {
    panel.classList.toggle('active', panel.dataset.panel === name);
  });
  setAppUpdatePageActive(name === 'update-management');
  syncAdminPanelAutoRefresh(name);
  if (name === 'users') {
    openAdminUsers();
    void loadAdminDevices();
  }
  if (name === 'login-policy') openAdminDeviceLoginPolicy();
  if (name === 'vip-codes') openVipCodes();
  if (name === 'system-logs') openSystemLogs();
  if (name === 'environment-anomalies') void loadClientSecurityReports();
  if (name === 'system-log-settings') void loadSystemLogRecordingSettings();
}

export function initializeNavigation() {
  expandedAdminNavGroups = readNavigationExpandedGroups();
  applyNavigationExpandedGroups();
  document.getElementById('dashboardRefreshButton').addEventListener('click', function() {
    void refreshCurrentAdminPanel(false);
  });
  document.getElementById('dashboardAutoRefreshToggle').addEventListener('change', function(event) {
    setAdminPanelAutoRefresh(event.target.checked);
  });
  document.querySelectorAll('.tab-button[data-tab]').forEach(function(button) {
    button.onclick = function() {
      activateTab(button.dataset.tab);
      window.scrollTo({top: 0, behavior: 'auto'});
    };
  });
  navigationGroups().forEach(function(group) {
    const button = group.querySelector('.nav-parent');
    if (!button) return;
    button.onclick = function() {
      const expanded = button.getAttribute('aria-expanded') === 'true';
      if (expanded) expandedAdminNavGroups.delete(group.dataset.navGroup);
      else expandedAdminNavGroups.add(group.dataset.navGroup);
      setNavigationGroupExpanded(group, !expanded);
      persistNavigationExpandedGroups();
    };
  });
}
