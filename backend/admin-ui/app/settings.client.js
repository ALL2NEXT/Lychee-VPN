import { ADMIN_STATE_URL, adminJsonRequest, adminErrorMessage } from "../core/network/admin-api.client.js";
import { show } from "../shared/components/status.client.js";
import {
  fillAboutSettings, fillAppUpdateSettings, fillPublishedAppUpdateSummary, readAboutSettings,
  isManagedAppUpdatePanel, readAppUpdateSettings, refreshAppUpdateInventory, resetAppUpdateSettings,
  validateAppUpdateSettings,
} from "../modules/configuration/index.client.js";
import { fillRegistrationSettings, loadRegistrationCodes, readRegistrationSettings } from "../modules/registration/index.client.js";
import {
  loadSubscriptionTraffic, readSubscriptionGroups, renderSubscriptionGroups, setSavedSubscriptionGroups,
  updateSourceRowsMeta, validateSubscriptionGroupVersions,
} from "../modules/subscription/index.client.js";

const SETTINGS_AUTO_SAVE_KEY = 'admin.settingsAutoSave';
let currentState = null;

function setSavedState(state) {
  currentState = state;
  setSavedSubscriptionGroups(state?.subscriptionGroups);
}

export function clearSavedSettings() {
  setSavedState(null);
  resetSettingsDrafts();
  resetAppUpdateSettings();
}

export function isSettingsSaveInFlight() {
  return Boolean(settingsSaveInFlight);
}

export function isSettingsRefreshBlocked(section) {
  if (section === 'update-management') return settingsSaveInFlight === section && !isManagedAppUpdatePanel();
  return SETTINGS_SECTIONS.includes(section) && (settingsDirtySections.has(section) ||
    settingsSaveInFlight === section || settingsManualSaveRun);
}

export async function refreshAdminSettingsPanel(section) {
  if (section === 'update-management') {
    if (isManagedAppUpdatePanel()) return refreshAppUpdateInventory();
    if (appUpdateRefresh) return appUpdateRefresh.promise;
    const session = settingsSession;
    const controller = new AbortController();
    const promise = adminJsonRequest(ADMIN_STATE_URL + '?section=update-management', { signal: controller.signal }).then(function(data) {
      if (controller.signal.aborted || session !== settingsSession || isManagedAppUpdatePanel() || settingsSaveInFlight === section) return false;
      fillAppUpdateSettings(data.settings || {}, { preserveDraft: settingsDirtySections.has(section) });
      return true;
    });
    appUpdateRefresh = { controller, promise };
    try {
      return await promise;
    } finally {
      if (appUpdateRefresh?.promise === promise) appUpdateRefresh = null;
    }
  }
  const data = await adminJsonRequest(ADMIN_STATE_URL);
  fillState(data, section);
  return true;
}

function formState() {
  const subscriptionGroups = readSubscriptionGroups();
  const registration = readRegistrationSettings();
  return {
    subscriptionGroups,
    settings: {
      'about-page': readAboutSettings(),
      'update-management': readAppUpdateSettings(),
      'registration-control': registration,
    },
  };
}

const SETTINGS_SECTIONS = ['subscriptions', 'about-page', 'update-management', 'registration-control'];
const settingsDirtySections = new Set();
const settingsDraftVersions = new Map();
const settingsSaveMessages = new Map();
const settingsSaveTimers = new Map();
const SETTINGS_SAVE_DEBOUNCE_MS = 400;
let settingsSaveInFlight = '';
let settingsAutoSaveEnabled = true;
let settingsManualSaveRun = false;
let settingsFilling = false;
let settingsSession = 0;
let appUpdateRefresh = null;

function cancelAppUpdateRefresh() {
  appUpdateRefresh?.controller.abort();
  appUpdateRefresh = null;
}

function canSaveSection(section) {
  return section !== 'update-management' || !isManagedAppUpdatePanel();
}

function updateSettingsSaveControls() {
  const status = document.getElementById('settingsSaveStatus');
  const save = document.getElementById('settingsManualSave');
  const autoSave = document.getElementById('settingsAutoSaveToggle');
  const dirtyCount = settingsDirtySections.size;
  const failedMessage = SETTINGS_SECTIONS
    .map(function(section) { return settingsSaveMessages.get(section); })
    .find(function(message) { return message && message.error; });
  const isSaving = Boolean(settingsSaveInFlight || settingsManualSaveRun);

  if (status) {
    status.textContent = isSaving
      ? '正在保存配置…'
      : failedMessage
        ? failedMessage.text
        : dirtyCount
          ? settingsAutoSaveEnabled ? '有未保存修改，即将自动保存…' : '有未保存修改，请点击“保存配置”'
          : '所有修改已保存';
    status.classList.toggle('error', Boolean(failedMessage));
  }
  if (autoSave && autoSave.checked !== settingsAutoSaveEnabled) autoSave.checked = settingsAutoSaveEnabled;
  if (save) {
    save.disabled = isSaving || ![...settingsDirtySections].some(canSaveSection);
    save.textContent = isSaving ? '保存中…' : '保存配置';
  }

  SETTINGS_SECTIONS.forEach(function(section) {
    const panel = document.querySelector('[data-panel="' + section + '"]');
    if (!panel) return;
    const dirty = settingsDirtySections.has(section);
    const saving = settingsSaveInFlight === section;
    panel.dataset.settingsDirty = dirty ? 'true' : 'false';
    panel.setAttribute('aria-busy', saving ? 'true' : 'false');
  });
}

function readSettingsAutoSavePreference() {
  try {
    const stored = window.localStorage.getItem(SETTINGS_AUTO_SAVE_KEY);
    return stored == null ? true : stored === 'true';
  } catch (_) {
    return true;
  }
}

function setSettingsAutoSaveEnabled(enabled) {
  settingsAutoSaveEnabled = Boolean(enabled);
  try {
    window.localStorage.setItem(SETTINGS_AUTO_SAVE_KEY, String(settingsAutoSaveEnabled));
  } catch (_) {}

  if (settingsAutoSaveEnabled) {
    SETTINGS_SECTIONS.forEach(function(section) {
      if (settingsDirtySections.has(section)) scheduleSettingsSave(section, 0);
    });
  } else {
    settingsSaveTimers.forEach(function(timer) { clearTimeout(timer); });
    settingsSaveTimers.clear();
  }
  updateSettingsSaveControls();
}

function scheduleSettingsSave(section, delay) {
  if (!settingsAutoSaveEnabled || settingsManualSaveRun || !SETTINGS_SECTIONS.includes(section) ||
      !settingsDirtySections.has(section) || !canSaveSection(section)) return;
  // 输入暂停后再提交，合并连续键入产生的保存请求。
  const previousTimer = settingsSaveTimers.get(section);
  if (settingsSaveTimers.has(section)) clearTimeout(previousTimer);
  const timer = setTimeout(function() {
    settingsSaveTimers.delete(section);
    if (!settingsAutoSaveEnabled || settingsManualSaveRun || !settingsDirtySections.has(section) ||
        settingsSaveInFlight || !canSaveSection(section)) return;
    void pushSection(section);
  }, delay == null ? SETTINGS_SAVE_DEBOUNCE_MS : delay);
  settingsSaveTimers.set(section, timer);
}

function resumePendingSettingsSaves(completedSection, completedVersion, succeeded) {
  if (!settingsAutoSaveEnabled || settingsManualSaveRun || settingsSaveInFlight) return;
  // 串行保存期间变更的模块在当前请求完成后继续自动保存。
  SETTINGS_SECTIONS.forEach(function(section) {
    if (!settingsDirtySections.has(section) || settingsSaveTimers.has(section)) return;
    const version = settingsDraftVersions.get(section) || 0;
    if (section === completedSection && !succeeded && version === completedVersion) return;
    scheduleSettingsSave(section, 0);
  });
}

export function markSettingsDirty(section) {
  if (settingsFilling || !SETTINGS_SECTIONS.includes(section)) return;
  settingsDirtySections.add(section);
  settingsDraftVersions.set(section, (settingsDraftVersions.get(section) || 0) + 1);
  settingsSaveMessages.delete(section);
  updateSettingsSaveControls();
  scheduleSettingsSave(section);
}

function resetSettingsDrafts() {
  settingsSession += 1;
  cancelAppUpdateRefresh();
  settingsSaveTimers.forEach(function(timer) { clearTimeout(timer); });
  settingsSaveTimers.clear();
  settingsDirtySections.clear();
  settingsDraftVersions.clear();
  settingsSaveMessages.clear();
  settingsSaveInFlight = '';
  settingsManualSaveRun = false;
  updateSettingsSaveControls();
}

async function saveAllSettings() {
  if (!currentState || settingsSaveInFlight || settingsManualSaveRun) return false;
  const session = settingsSession;
  const attemptedVersions = new Map();
  settingsManualSaveRun = true;
  settingsSaveTimers.forEach(function(timer) { clearTimeout(timer); });
  settingsSaveTimers.clear();
  updateSettingsSaveControls();

  try {
    // 按模块串行保存，失败的草稿保留，避免覆盖尚未提交的修改。
    while (session === settingsSession) {
      const section = SETTINGS_SECTIONS.find(function(name) {
        return canSaveSection(name) && settingsDirtySections.has(name) &&
          attemptedVersions.get(name) !== (settingsDraftVersions.get(name) || 0);
      });
      if (!section) break;
      attemptedVersions.set(section, settingsDraftVersions.get(section) || 0);
      await pushSection(section);
    }
    return SETTINGS_SECTIONS.every(function(section) { return !settingsDirtySections.has(section); });
  } finally {
    if (session === settingsSession) {
      settingsManualSaveRun = false;
      updateSettingsSaveControls();
      if (settingsAutoSaveEnabled) {
        SETTINGS_SECTIONS.forEach(function(section) {
          const version = settingsDraftVersions.get(section) || 0;
          if (settingsDirtySections.has(section) && attemptedVersions.get(section) !== version) {
            scheduleSettingsSave(section, 0);
          }
        });
      }
    }
  }
}

export function hasUnsavedAdminChanges() {
  return settingsDirtySections.size > 0;
}

export function initializeSettingsDrafts() {
  settingsAutoSaveEnabled = readSettingsAutoSavePreference();
  const autoSaveToggle = document.getElementById('settingsAutoSaveToggle');
  const saveButton = document.getElementById('settingsManualSave');
  if (autoSaveToggle) {
    autoSaveToggle.checked = settingsAutoSaveEnabled;
    autoSaveToggle.addEventListener('change', function() {
      setSettingsAutoSaveEnabled(autoSaveToggle.checked);
    });
  }
  if (saveButton) saveButton.addEventListener('click', function() { void saveAllSettings(); });

  ['input', 'change'].forEach(function(type) {
    document.addEventListener(type, function(event) {
      if (!event.target.closest || event.target.id === 'registrationCodeCount' || event.target.id === 'registrationCodeMaxUses') return;
      if (event.target.closest('[data-managed-apk-controls]')) return;
      const panel = event.target.closest('.tab-panel[data-panel]');
      if (panel) {
        if (panel.dataset.panel === 'update-management') {
          if (isManagedAppUpdatePanel()) return;
          if (!['latestAppVersion', 'remoteSourceUrl', 'distributionStrategy'].includes(event.target.id)) return;
        }
        if (panel.dataset.panel === 'subscriptions' && !event.target.matches('[data-field], [data-editor-field]')) return;
        if (panel.dataset.panel === 'registration-control' && !event.target.matches('input[name="registrationMode"]')) return;
        markSettingsDirty(panel.dataset.panel);
        if (panel.dataset.panel === 'subscriptions') updateSourceRowsMeta();
      }
    });
  });
  document.addEventListener('lychee:app-update-panel-changed', function() {
    if (isManagedAppUpdatePanel()) cancelAppUpdateRefresh();
    updateSettingsSaveControls();
  });
  window.addEventListener('beforeunload', function(event) {
    if (!hasUnsavedAdminChanges()) return;
    event.preventDefault();
    event.returnValue = '';
  });
  updateSettingsSaveControls();
}

export function fillState(state, section) {
  setSavedState(state || {});
  settingsFilling = true;
  try {
    const settings = currentState.settings || {};
    if (!section || section === 'subscriptions') {
      renderSubscriptionGroups(Array.isArray(currentState.subscriptionGroups) ? currentState.subscriptionGroups : []);
    }
    if (!section || section === 'about-page') fillAboutSettings(settings);
    if (!section || section === 'update-management') fillAppUpdateSettings(settings);
    if (!section || section === 'registration-control') {
      fillRegistrationSettings(settings);
      loadRegistrationCodes();
    }
  } finally {
    settingsFilling = false;
  }
  if (!section) resetSettingsDrafts();
  updateSettingsSaveControls();
  if (!section || section === 'subscriptions') loadSubscriptionTraffic();
}

async function pushSection(section) {
  if (!currentState || settingsSaveInFlight || !SETTINGS_SECTIONS.includes(section) || !canSaveSection(section)) return false;
  const session = settingsSession;
  const version = settingsDraftVersions.get(section) || 0;
  if (section === 'update-management') cancelAppUpdateRefresh();
  let saveSucceeded = false;
  settingsSaveInFlight = section;
  settingsSaveMessages.delete(section);
  updateSettingsSaveControls();
  try {
    const form = formState();
    if (section === 'subscriptions') {
      const versionError = validateSubscriptionGroupVersions(form.subscriptionGroups);
      if (versionError) throw new Error(versionError);
    }
    const draft = form.settings[section];
    if (section === 'update-management') {
      const updateError = validateAppUpdateSettings(draft);
      if (updateError) throw new Error(adminErrorMessage(updateError, '版本更新配置无效'));
    }
    const state = section === 'subscriptions'
      ? {subscriptionGroups: form.subscriptionGroups}
      : {settings: draft};
    const data = await adminJsonRequest(ADMIN_STATE_URL, {
      method: 'PUT',
      body: JSON.stringify(state)
    });
    if (session !== settingsSession) return false;
    setSavedState(data.state);
    if ((settingsDraftVersions.get(section) || 0) === version) {
      fillState(data.state, section);
      settingsDirtySections.delete(section);
      settingsSaveMessages.set(section, {text: '已保存' + (data.state.updatedAt ? ' · ' + data.state.updatedAt.replace('T', ' ') : ''), error: false});
    } else {
      if (section === 'update-management') fillPublishedAppUpdateSummary(data.state.settings || {});
      settingsSaveMessages.set(section, {text: '正在保存最新修改…', error: false});
    }
    saveSucceeded = true;
    return true;
  } catch (error) {
    if (session !== settingsSession) return false;
    const message = error.message || '保存失败，请检查网络后重试';
    settingsSaveMessages.set(section, {text: message, error: true});
    show(message, true);
    return false;
  } finally {
    if (session === settingsSession) {
      settingsSaveInFlight = '';
      updateSettingsSaveControls();
      resumePendingSettingsSaves(section, version, saveSucceeded);
    }
  }
}

export function initializeSubscriptionTab() {
  const subscriptionTab = document.querySelector('[data-tab="subscriptions"]');
  if (subscriptionTab) subscriptionTab.addEventListener('click', loadSubscriptionTraffic);
}
