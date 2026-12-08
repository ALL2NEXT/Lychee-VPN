import { bindActions } from "../../shared/util/actions.client.js";
import { ADMIN_API_BASE, headers, parseResponseJson, adminErrorMessage } from "../../core/network/admin-api.client.js";
import { el } from "../../shared/util/dom.client.js";
import { esc } from "../../shared/util/format.client.js";
import { show } from "../../shared/components/status.client.js";

let statistics;
let systemLogsData = null;
let systemLogsLoading = false;
let systemLogsOffset = 0;
let systemLogsCategory = '';

let systemLogsReloadQueued = false;
let systemLogsSearchTimer = null;
let systemLogsRangeTimer = null;
let systemLogsFilterRevision = 0;
let systemLogsEndpointPath = '';
let systemLogsEndpointMethod = '';
let systemLogDetailRecord = null;
let systemLogDetailTab = 'basic';
let systemLogSelectedIds = new Set();
let systemLogsDeleting = false;
let systemLogRecordingSettings = null;
let systemLogRecordingSettingsLoading = false;
let systemLogPayload = null;
let systemLogPayloadLoading = false;
let systemLogPayloadError = '';

function systemLogCategoryName(category) {
  return ({request: '入站网络', outbound: '出站网络'})[category] || '系统';
}

function systemLogDateTime(value) {
  const text = String(value || '-');
  if (text.indexOf('T') < 0) return text;
  const parts = text.split('T');
  return parts[0] + ' ' + parts[1].replace(/(?:Z|[+-]\d{2}:\d{2})$/, '');
}

function systemLogStatusClass(status) {
  const code = Number(status);
  if (code >= 500) return 'error';
  if (code >= 400) return 'warning';
  if (code >= 200 && code < 400) return 'success';
  return 'neutral';
}

function updateSystemLogSelectionControls(records) {
  const rows = Array.isArray(records) ? records : [];
  const rowIds = new Set(rows.map(function(record) { return Number(record.id); }));
  systemLogSelectedIds.forEach(function(id) {
    if (!rowIds.has(id)) systemLogSelectedIds.delete(id);
  });
  const selectedCount = systemLogSelectedIds.size;
  const selectedOnPage = rows.reduce(function(count, record) {
    return count + (systemLogSelectedIds.has(Number(record.id)) ? 1 : 0);
  }, 0);
  const allSelected = rows.length > 0 && selectedOnPage === rows.length;
  const busy = systemLogsLoading || systemLogsDeleting;
  const selectionSummary = el('systemLogsSelectionSummary');
  const selectPageButton = el('systemLogsSelectPageButton');
  const deleteButton = el('systemLogsDeleteSelectedButton');
  const deleteAllButton = el('systemLogsDeleteAllButton');
  const pageCheckbox = document.querySelector('[data-system-log-select-page]');

  if (selectionSummary) selectionSummary.textContent = selectedCount ? '已选 ' + selectedCount + ' 条' : '未选择日志';
  if (selectPageButton) {
    selectPageButton.disabled = busy || rows.length === 0;
    selectPageButton.textContent = allSelected ? '取消本页全选' : '全选当前页';
  }
  if (deleteButton) {
    deleteButton.disabled = busy || selectedCount === 0;
    deleteButton.textContent = selectedCount ? '删除所选（' + selectedCount + '）' : '删除所选';
  }
  if (deleteAllButton) {
    deleteAllButton.disabled = busy;
    deleteAllButton.textContent = systemLogsDeleting ? '正在删除…' : '删除所有日志';
  }
  if (pageCheckbox) {
    pageCheckbox.checked = allSelected;
    pageCheckbox.indeterminate = selectedOnPage > 0 && !allSelected;
    pageCheckbox.disabled = busy || rows.length === 0;
  }
  document.querySelectorAll('[data-system-log-select-id]').forEach(function(checkbox) {
    checkbox.checked = systemLogSelectedIds.has(Number(checkbox.dataset.systemLogSelectId));
    checkbox.disabled = busy;
  });
}

function clearSystemLogSelection() {
  systemLogSelectedIds.clear();
  updateSystemLogSelectionControls(systemLogsData && systemLogsData.records || []);
}

function renderSystemLogsPager(page, pageCount, total) {
  const pager = el('systemLogsPager');
  if (!pager) return;
  const buttons = [];
  buttons.push('<button type="button" class="secondary" data-system-log-page="' + (page - 1) + '" aria-label="上一页" ' + (page <= 1 ? 'disabled' : '') + '>‹</button>');
  let pages;
  if (pageCount <= 7) {
    pages = Array.from({length: pageCount}, function(_, index) { return index + 1; });
  } else {
    const start = Math.max(2, page - 1);
    const end = Math.min(pageCount - 1, page + 1);
    pages = [1];
    if (start > 2) pages.push('…');
    for (let item = start; item <= end; item += 1) pages.push(item);
    if (end < pageCount - 1) pages.push('…');
    pages.push(pageCount);
  }
  pages.forEach(function(item) {
    if (item === '…') buttons.push('<span class="system-logs-page-ellipsis">…</span>');
    else buttons.push('<button type="button" class="secondary ' + (item === page ? 'active' : '') + '" data-system-log-page="' + item + '" aria-current="' + (item === page ? 'page' : 'false') + '">' + item + '</button>');
  });
  buttons.push('<button type="button" class="secondary" data-system-log-page="' + (page + 1) + '" aria-label="下一页" ' + (page >= pageCount || !total ? 'disabled' : '') + '>›</button>');
  pager.innerHTML = buttons.join('');
}

function renderSystemLogs() {
  const host = el('systemLogsTable');
  const summary = el('systemLogsSummary');
  const pageStatus = el('systemLogsPageStatus');
  if (!host) return;

  const payload = systemLogsData || {records: [], total: 0, limit: 20, offset: systemLogsOffset};
  const records = Array.isArray(payload.records) ? payload.records : [];
  const total = Number(payload.total) || 0;
  const limit = Number(payload.limit) || 20;
  const offset = Number(payload.offset) || 0;
  const page = Math.floor(offset / limit) + 1;
  const pageCount = Math.max(1, Math.ceil(total / limit));
  if (summary) summary.textContent = '共 ' + total.toLocaleString() + ' 条日志';
  if (pageStatus) pageStatus.textContent = total
    ? '显示 ' + (offset + 1) + '–' + Math.min(offset + records.length, total) + ' 条，共 ' + total.toLocaleString() + ' 条'
    : '暂无日志';
  renderSystemLogsPager(page, pageCount, total);

  if (!records.length) {
    host.innerHTML = '<div class="system-logs-empty">' + (total ? '当前筛选条件没有日志' : '暂无网络日志') + '</div>';
    updateSystemLogSelectionControls(records);
    return;
  }

  host.innerHTML = '<table class="system-logs-table"><thead><tr>' +
    '<th class="system-log-select-cell"><input type="checkbox" class="system-logs-select-checkbox" data-system-log-select-page aria-label="&#x5168;&#x9009;&#x5f53;&#x524d;&#x9875;&#x7f51;&#x7edc;&#x65e5;&#x5fd7;"></th>' +
    '<th>&#x65f6;&#x95f4;</th><th>&#x65b9;&#x5411;</th><th>&#x65b9;&#x6cd5;</th><th>&#x8def;&#x5f84;</th><th>&#x72b6;&#x6001;</th><th>&#x8017;&#x65f6;</th><th>IP</th><th>&#x66f4;&#x591a;</th>' +
    '</tr></thead><tbody>' + records.map(function(record) {
      const status = record.status == null ? '-' : String(record.status);
      const duration = record.durationMs == null ? '-' : Number(record.durationMs).toLocaleString() + ' ms';
      const method = String(record.method || '-').toUpperCase();
      const path = record.category === 'request' && record.host
        ? String(record.host) + String(record.path || '')
        : String(record.path || record.message || '-');
      const selected = systemLogDetailRecord && systemLogDetailRecord.id === record.id;
      return '<tr class="' + (selected ? 'selected' : '') + '">' +
        '<td class="system-log-select-cell"><input type="checkbox" class="system-logs-select-checkbox" data-system-log-select-id="' + Number(record.id) + '" aria-label="选择网络日志 ' + Number(record.id) + '"></td>' +
        '<td class="system-logs-time">' + esc(systemLogDateTime(record.occurredAt)) + '</td>' +
        '<td><span class="system-log-direction ' + (record.category === 'outbound' ? 'outbound' : 'request') + '">' + (record.category === 'outbound' ? '&#x51fa;&#x7ad9;' : '&#x5165;&#x7ad9;') + '</span></td>' +
        '<td><span class="system-log-method">' + esc(method) + '</span></td>' +
        '<td class="system-logs-path-cell"><span class="system-log-path-text" title="' + esc(path) + '">' + esc(path) + '</span></td>' +
        '<td><span class="system-log-status ' + systemLogStatusClass(record.status) + '">' + esc(status) + '</span></td>' +
        '<td class="system-logs-duration ' + (Number(record.durationMs) >= 500 ? 'slow' : '') + '">' + esc(duration) + '</td>' +
        '<td><span class="system-log-ip" title="' + esc(record.ip || '-') + '">' + esc(record.ip || '-') + '</span></td>' +
        '<td><button type="button" class="system-log-view-button" data-system-log-record-id="' + Number(record.id) + '">更多 <span aria-hidden="true">›</span></button></td>' +
      '</tr>';
    }).join('') + '</tbody></table>';

  host.querySelectorAll('[data-system-log-record-id]').forEach(function(button) {
    button.addEventListener('click', function() {
      openSystemLogDetailsById(button.dataset.systemLogRecordId);
    });
  });
  host.querySelectorAll('[data-system-log-select-id]').forEach(function(checkbox) {
    checkbox.addEventListener('change', function() {
      const id = Number(checkbox.dataset.systemLogSelectId);
      if (checkbox.checked) systemLogSelectedIds.add(id);
      else systemLogSelectedIds.delete(id);
      updateSystemLogSelectionControls(records);
    });
  });
  const pageCheckbox = host.querySelector('[data-system-log-select-page]');
  if (pageCheckbox) {
    pageCheckbox.addEventListener('change', function() {
      records.forEach(function(record) {
        const id = Number(record.id);
        if (pageCheckbox.checked) systemLogSelectedIds.add(id);
        else systemLogSelectedIds.delete(id);
      });
      updateSystemLogSelectionControls(records);
    });
  }
  updateSystemLogSelectionControls(records);
}

export async function loadSystemLogs(force) {
  if (systemLogsDeleting) return;
  if (systemLogsLoading) {
    if (force) systemLogsReloadQueued = true;
    return;
  }
  if (systemLogsData && !force) {
    renderSystemLogs();
    return;
  }

  const host = el('systemLogsTable');
  const filterRevision = systemLogsFilterRevision;
  systemLogsLoading = true;
  updateSystemLogSelectionControls(systemLogsData && systemLogsData.records || []);
  if (host) host.innerHTML = '<div class="loading-state">正在读取网络日志</div>';
  const pageSize = Number(el('systemLogsPageSize') && el('systemLogsPageSize').value) || 20;
  const query = new URLSearchParams({limit: String(pageSize), offset: String(systemLogsOffset)});
  const status = el('systemLogStatus').value;
  const search = el('systemLogSearch').value.trim();
  const startDate = el('systemLogStartDate').value;
  const endDate = el('systemLogEndDate').value;
  if (systemLogsCategory) query.set('category', systemLogsCategory);
  if (status) query.set('status', status);
  if (search) query.set('q', search);
  if (startDate) query.set('startDate', startDate);
  if (endDate) query.set('endDate', endDate);
  if (systemLogsEndpointPath) {
    query.set('endpointPath', systemLogsEndpointPath);
    query.set('endpointMethod', systemLogsEndpointMethod);
  }

  try {
    const response = await fetch(ADMIN_API_BASE + '/system-logs?' + query.toString(), {
      method: 'GET',
      headers: headers(),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok) {
      throw new Error(adminErrorMessage(data.error, '网络日志读取失败（HTTP ' + response.status + '）'));
    }
    if (filterRevision !== systemLogsFilterRevision) return;
    systemLogsData = data;
    renderSystemLogs();
    if (systemLogDetailRecord) {
      const updatedRecord = (data.records || []).find(function(record) { return record.id === systemLogDetailRecord.id; });
      if (updatedRecord) {
        systemLogDetailRecord = updatedRecord;
        renderSystemLogDetails();
      }
    }
  } catch (error) {
    if (filterRevision === systemLogsFilterRevision) {
      if (host) host.innerHTML = '<div class="error-state">' + esc(error.message || '网络日志读取失败') + '</div>';
      updateSystemLogSelectionControls([]);
    }
  } finally {
    systemLogsLoading = false;
    if (systemLogsReloadQueued) {
      systemLogsReloadQueued = false;
      systemLogsData = null;
      loadSystemLogs(true);
    } else {
      updateSystemLogSelectionControls(systemLogsData && systemLogsData.records || []);
    }
  }
}

function renderSystemLogRecordingSettings() {
  if (!systemLogRecordingSettings) return;
  document.querySelectorAll('[data-system-log-recording]').forEach(function(input) {
    const category = input.dataset.systemLogRecording;
    input.checked = systemLogRecordingSettings.categories[category] !== false;
    input.disabled = false;
  });
  document.querySelectorAll('[data-system-log-detail]').forEach(function(input) {
    const detail = input.dataset.systemLogDetail;
    const category = input.dataset.systemLogDetailCategory || 'request';
    input.checked = systemLogRecordingSettings.details[category][detail] === true;
    input.disabled = false;
  });
  const schedule = systemLogRecordingSettings.schedule || {enabled: false, startTime: '00:00', endTime: '23:59'};
  const scheduleToggle = el('systemLogScheduleToggle');
  if (scheduleToggle) {
    scheduleToggle.checked = schedule.enabled === true;
    scheduleToggle.disabled = false;
  }
  document.querySelectorAll('[data-system-log-schedule-time]').forEach(function(input) {
    input.value = schedule[input.dataset.systemLogScheduleTime] || '';
    input.disabled = schedule.enabled !== true;
  });
  statistics.render();
}

function disableSystemLogSettingControls(disabled) {
  document.querySelectorAll('[data-system-log-recording], [data-system-log-detail], [data-system-log-endpoint], [data-system-log-schedule-toggle], [data-system-log-schedule-time]').forEach(function(input) {
    input.disabled = disabled;
  });
}

export async function loadSystemLogRecordingSettings(force) {
  if (systemLogRecordingSettingsLoading) return;
  if (systemLogRecordingSettings && !force) {
    await statistics.loadIfMissing();
    return;
  }
  systemLogRecordingSettingsLoading = true;
  disableSystemLogSettingControls(true);
  try {
    const response = await fetch(ADMIN_API_BASE + '/system-log-settings', {
      method: 'GET',
      headers: headers(),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok || !data.settings) {
      throw new Error(adminErrorMessage(data.error, '日志记录设置读取失败'));
    }
    systemLogRecordingSettings = data.settings;
    renderSystemLogRecordingSettings();
  } catch (error) {
    show(error.message || '日志记录设置读取失败', true);
  } finally {
    systemLogRecordingSettingsLoading = false;
    statistics.render();
    await statistics.load(force);
  }
}

function selectSystemLogSettingsTab(tab, moveFocus) {
  if (!tab) return;
  const selected = tab.dataset.systemLogSettingsTab;
  document.querySelectorAll('[data-system-log-settings-tab]').forEach(function(item) {
    const isSelected = item === tab;
    item.classList.toggle('active', isSelected);
    item.setAttribute('aria-selected', String(isSelected));
    item.tabIndex = isSelected ? 0 : -1;
  });
  document.querySelectorAll('[data-system-log-settings-panel]').forEach(function(panel) {
    panel.hidden = panel.dataset.systemLogSettingsPanel !== selected;
  });
  if (moveFocus) tab.focus();
}

async function updateSystemLogRecordingSetting(input) {
  const category = input.dataset.systemLogRecording;
  if (!category || !systemLogRecordingSettings) return;
  const previous = systemLogRecordingSettings.categories[category] !== false;
  const enabled = input.checked;
  disableSystemLogSettingControls(true);
  try {
    const response = await fetch(ADMIN_API_BASE + '/system-log-settings', {
      method: 'PUT',
      headers: headers(),
      body: JSON.stringify({category: category, enabled: enabled}),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok || !data.settings) {
      throw new Error(adminErrorMessage(data.error, '日志记录设置保存失败'));
    }
    systemLogRecordingSettings = data.settings;
    renderSystemLogRecordingSettings();
    show(enabled ? '已开启该类型日志记录' : '已关闭该类型日志记录');
  } catch (error) {
    systemLogRecordingSettings.categories[category] = previous;
    renderSystemLogRecordingSettings();
    show(error.message || '日志记录设置保存失败', true);
  }
}

async function updateSystemLogDetailSetting(input) {
  if (!systemLogRecordingSettings) return;
  const detail = input.dataset.systemLogDetail;
  const category = input.dataset.systemLogDetailCategory || 'request';
  if (!detail) return;
  const previous = systemLogRecordingSettings.details[category][detail] === true;
  const enabled = input.checked;
  disableSystemLogSettingControls(true);
  try {
    const response = await fetch(ADMIN_API_BASE + '/system-log-settings', {
      method: 'PUT',
      headers: headers(),
      body: JSON.stringify({detail: detail, category: category, enabled: enabled}),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok || !data.settings) {
      throw new Error(adminErrorMessage(data.error, '详细记录设置保存失败'));
    }
    systemLogRecordingSettings = data.settings;
    renderSystemLogRecordingSettings();
    show(enabled ? '已开启该项详细记录' : '已关闭该项详细记录');
  } catch (error) {
    systemLogRecordingSettings.details[category][detail] = previous;
    renderSystemLogRecordingSettings();
    show(error.message || '详细记录设置保存失败', true);
  }
}

async function saveSystemLogEndpointRecording(endpointRule, enabled) {
  disableSystemLogSettingControls(true);
  try {
    const response = await fetch(ADMIN_API_BASE + '/system-log-settings', {
      method: 'PUT',
      headers: headers(),
      body: JSON.stringify({endpointRule: endpointRule, enabled: enabled}),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok || !data.settings) {
      throw new Error(adminErrorMessage(data.error, '端点记录设置保存失败'));
    }
    systemLogRecordingSettings = data.settings;
    renderSystemLogRecordingSettings();
    show(enabled ? '已开启该端点日志记录' : '已关闭该端点日志记录');
  } catch (error) {
    renderSystemLogRecordingSettings();
    show(error.message || '端点记录设置保存失败', true);
  }
}

export async function updateSystemLogEndpointSetting(input) {
  if (!systemLogRecordingSettings) return;
  const endpointPath = input.dataset.systemLogEndpoint;
  if (!endpointPath) return;
  await saveSystemLogEndpointRecording(endpointPath, input.checked);
}

async function updateSystemLogRecordingSchedule() {
  if (!systemLogRecordingSettings) return;
  const scheduleToggle = el('systemLogScheduleToggle');
  const startInput = document.querySelector('[data-system-log-schedule-time="startTime"]');
  const endInput = document.querySelector('[data-system-log-schedule-time="endTime"]');
  const schedule = {
    enabled: scheduleToggle.checked,
    startTime: startInput.value,
    endTime: endInput.value
  };
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(schedule.startTime) ||
      !/^([01]\d|2[0-3]):[0-5]\d$/.test(schedule.endTime) ||
      schedule.startTime === schedule.endTime) {
    renderSystemLogRecordingSettings();
    show('开始时间和结束时间必须有效且不能相同', true);
    return;
  }
  disableSystemLogSettingControls(true);
  try {
    const response = await fetch(ADMIN_API_BASE + '/system-log-settings', {
      method: 'PUT',
      headers: headers(),
      body: JSON.stringify({schedule: schedule}),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok || !data.settings) {
      throw new Error(adminErrorMessage(data.error, '定时记录设置保存失败'));
    }
    systemLogRecordingSettings = data.settings;
    renderSystemLogRecordingSettings();
    show(schedule.enabled ? '定时记录已开启' : '定时记录已关闭');
  } catch (error) {
    renderSystemLogRecordingSettings();
    show(error.message || '定时记录设置保存失败', true);
  }
}

function applySystemLogFilters() {
  clearSystemLogSelection();
  systemLogsFilterRevision += 1;
  if (systemLogDetailRecord) closeSystemLogDetails();
  systemLogsOffset = 0;
  systemLogsData = null;
  loadSystemLogs(true);
}

function systemLogBeijingDate(date) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit'
  }).formatToParts(date);
  const values = {};
  parts.forEach(function(part) { values[part.type] = part.value; });
  return values.year + '-' + values.month + '-' + values.day;
}

function systemLogBeijingDateTime(date) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Shanghai', hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit'
  }).formatToParts(date);
  const values = {};
  parts.forEach(function(part) { values[part.type] = part.value; });
  return values.year + '-' + values.month + '-' + values.day + 'T' + values.hour + ':' + values.minute;
}

function shiftSystemLogDate(value, days) {
  const date = new Date(value + 'T00:00:00.000Z');
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

function setDefaultSystemLogDateRange() {
  const now = new Date();
  const endDateTime = systemLogBeijingDateTime(now);
  const startDate = shiftSystemLogDate(systemLogBeijingDate(now), -9);
  el('systemLogEndDate').value = endDateTime;
  el('systemLogStartDate').value = startDate + 'T00:00';
}

function resetSystemLogFilters() {
  el('systemLogSearch').value = '';
  el('systemLogStatus').value = '';
  el('systemLogCategory').value = 'all';
  systemLogsCategory = '';
  systemLogsEndpointPath = '';
  systemLogsEndpointMethod = '';
  setDefaultSystemLogDateRange();
  applySystemLogFilters();
}

function changeSystemLogsPage(page) {
  const total = Number(systemLogsData && systemLogsData.total) || 0;
  const limit = Number(systemLogsData && systemLogsData.limit) || 20;
  const pageCount = Math.max(1, Math.ceil(total / limit));
  const nextPage = Math.max(1, Math.min(pageCount, Number(page) || 1));
  if (nextPage === Math.floor(systemLogsOffset / limit) + 1) return;
  clearSystemLogSelection();
  systemLogsFilterRevision += 1;
  if (systemLogDetailRecord) closeSystemLogDetails();
  systemLogsOffset = (nextPage - 1) * limit;
  systemLogsData = null;
  loadSystemLogs(true);
}

async function deleteSelectedSystemLogs() {
  const currentRecords = systemLogsData && Array.isArray(systemLogsData.records) ? systemLogsData.records : [];
  const ids = currentRecords.map(function(record) { return Number(record.id); })
    .filter(function(id) { return systemLogSelectedIds.has(id); });
  if (!ids.length || systemLogsDeleting || systemLogsLoading) return;
  if (!window.confirm('确认删除选中的 ' + ids.length + ' 条网络日志及其请求/响应详细内容？此操作不可撤销。')) return;

  systemLogsDeleting = true;
  updateSystemLogSelectionControls(currentRecords);
  try {
    const response = await fetch(ADMIN_API_BASE + '/system-logs', {
      method: 'DELETE',
      headers: headers(),
      body: JSON.stringify({ids: ids}),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok || data.ok === false) {
      throw new Error(adminErrorMessage(data.error, '网络日志删除失败（HTTP ' + response.status + '）'));
    }

    const deletedCount = Math.max(0, Number(data.deleted) || 0);
    if (systemLogDetailRecord && ids.includes(Number(systemLogDetailRecord.id))) closeSystemLogDetails();
    systemLogSelectedIds.clear();
    const pageSize = Number(el('systemLogsPageSize').value) || 20;
    const remaining = Math.max(0, (Number(systemLogsData && systemLogsData.total) || 0) - deletedCount);
    const lastPageOffset = Math.max(0, (Math.ceil(remaining / pageSize) - 1) * pageSize);
    systemLogsOffset = Math.min(systemLogsOffset, lastPageOffset);
    systemLogsData = null;
    systemLogsDeleting = false;
    await loadSystemLogs(true);
    show('已删除 ' + deletedCount + ' 条网络日志');
  } catch (error) {
    show(error.message || '网络日志删除失败', true);
  } finally {
    systemLogsDeleting = false;
    updateSystemLogSelectionControls(systemLogsData && systemLogsData.records || []);
  }
}

async function deleteAllSystemLogs() {
  if (systemLogsDeleting || systemLogsLoading) return;
  if (!window.confirm('确认删除全部网络日志（包括当前筛选条件以外的记录）及请求/响应详情？此操作不可撤销。')) return;

  systemLogsDeleting = true;
  updateSystemLogSelectionControls(systemLogsData && systemLogsData.records || []);
  try {
    const response = await fetch(ADMIN_API_BASE + '/system-logs', {
      method: 'DELETE',
      headers: headers(),
      body: JSON.stringify({all: true}),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok || data.ok === false) {
      throw new Error(adminErrorMessage(data.error, '网络日志删除失败（HTTP ' + response.status + '）'));
    }

    const deletedCount = Math.max(0, Number(data.deleted) || 0);
    if (systemLogDetailRecord) closeSystemLogDetails();
    systemLogSelectedIds.clear();
    systemLogsOffset = 0;
    systemLogsData = null;
    systemLogsDeleting = false;
    await loadSystemLogs(true);
    show('已删除 ' + deletedCount + ' 条网络日志');
  } catch (error) {
    show(error.message || '网络日志删除失败', true);
  } finally {
    systemLogsDeleting = false;
    updateSystemLogSelectionControls(systemLogsData && systemLogsData.records || []);
  }
}

function toggleSystemLogPageSelection() {
  if (systemLogsDeleting || systemLogsLoading) return;
  const records = systemLogsData && Array.isArray(systemLogsData.records) ? systemLogsData.records : [];
  if (!records.length) return;
  const allSelected = records.every(function(record) { return systemLogSelectedIds.has(Number(record.id)); });
  records.forEach(function(record) {
    const id = Number(record.id);
    if (allSelected) systemLogSelectedIds.delete(id);
    else systemLogSelectedIds.add(id);
  });
  updateSystemLogSelectionControls(records);
}

function openSystemLogDetailsById(id) {
  const record = (systemLogsData && systemLogsData.records || []).find(function(item) {
    return Number(item.id) === Number(id);
  });
  if (!record) return;
  systemLogDetailRecord = record;
  systemLogDetailTab = 'basic';
  systemLogPayload = null;
  systemLogPayloadError = '';
  systemLogPayloadLoading = Boolean(record.logId);
  const drawer = el('systemLogDetailDrawer');
  drawer.hidden = false;
  drawer.setAttribute('aria-hidden', 'false');
  document.querySelectorAll('[data-system-log-detail-tab]').forEach(function(button) {
    button.classList.toggle('active', button.dataset.systemLogDetailTab === systemLogDetailTab);
  });
  renderSystemLogDetails();
  renderSystemLogs();
  if (systemLogPayloadLoading) loadSystemLogPayload(record.logId);
}

function closeSystemLogDetails() {
  const drawer = el('systemLogDetailDrawer');
  if (!drawer) return;
  drawer.hidden = true;
  drawer.setAttribute('aria-hidden', 'true');
  systemLogDetailRecord = null;
  systemLogPayload = null;
  systemLogPayloadLoading = false;
  systemLogPayloadError = '';
  renderSystemLogs();
}

async function loadSystemLogPayload(logId) {
  const requestedId = String(logId || '');
  try {
    const query = new URLSearchParams({logId: requestedId});
    const response = await fetch(ADMIN_API_BASE + '/system-logs/payload?' + query.toString(), {
      method: 'GET',
      headers: headers(),
      cache: 'no-store'
    });
    const responseText = await response.text();
    const data = parseResponseJson(responseText);
    if (!response.ok || data.ok === false) {
      throw new Error(adminErrorMessage(data.error, '请求与响应详情读取失败'));
    }
    if (systemLogDetailRecord && systemLogDetailRecord.logId === requestedId) {
      systemLogPayload = data.payload || null;
    }
  } catch (error) {
    if (systemLogDetailRecord && systemLogDetailRecord.logId === requestedId) {
      systemLogPayloadError = error.message || '请求与响应详情读取失败';
    }
  } finally {
    if (systemLogDetailRecord && systemLogDetailRecord.logId === requestedId) {
      systemLogPayloadLoading = false;
      renderSystemLogDetails();
    }
  }
}

function systemLogDetailField(label, value, copyValue) {
  const shown = value == null || value === '' ? '-' : String(value);
  const copy = copyValue == null ? shown : String(copyValue);
  return '<div class="system-log-detail-field"><span>' + esc(label) + '</span><div><strong>' + esc(shown) + '</strong>' +
    (copy !== '-' ? '<button type="button" class="system-log-copy-inline" data-system-log-copy="' + esc(copy) + '" aria-label="复制' + esc(label) + '" title="复制' + esc(label) + '">' + systemLogCopyIcon() + '</button>' : '') +
    '</div></div>';
}

function systemLogCopyIcon() {
  return '<svg class="system-log-copy-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false"><rect x="8" y="8" width="12" height="12" rx="2"></rect><path d="M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2"></path></svg>';
}

function systemLogPayloadText(kind) {
  if (!systemLogPayload || !systemLogPayload[kind]) return '';
  const message = systemLogPayload[kind];
  const lines = [];
  if (kind === 'request') {
    lines.push(String(message.method || '-') + ' ' + String(message.url || '(URL 未记录)'));
  } else {
    if (message.available === false) {
      lines.push('HTTP 响应不可用：' + String(message.reason || '请求未收到响应'));
      return lines.join('\n');
    }
    lines.push('HTTP ' + String(message.status || '-') + ' ' + String(message.statusText || ''));
  }
  lines.push('', 'Headers:');
  if (Array.isArray(message.headers)) {
    const headers = message.headers.map(function(header) {
      return String(header[0] || '') + ': ' + String(header[1] || '');
    }).join('\n');
    lines.push(headers || '(empty)');
  } else {
    lines.push('(未记录)');
  }
  if (message.headersTruncated) lines.push(kind === 'request' ? '(请求头已截断)' : '(响应头已截断)');
  lines.push('');
  if (message.body) {
    if (message.body.available === false) {
      lines.push('Body: (不可用：' + String(message.body.reason || '运行环境无法读取') + ')');
    } else {
      lines.push('Body (' + String(message.body.contentType || 'unknown content type') + '; ' + String(message.body.encoding || 'utf-8') + (message.body.truncated ? '; 已截断' : '') + '):', String(message.body.data || ''));
    }
  } else {
    lines.push('Body: (未记录)');
  }
  return lines.join('\n');
}

function systemLogPayloadCard(title, kind) {
  const text = systemLogPayloadText(kind);
  return '<section class="system-log-json-card"><div class="system-log-json-heading"><strong>' + esc(title) + '</strong><button type="button" class="secondary" data-system-log-copy-full="' + esc(kind) + '">复制</button></div><pre>' + esc(text) + '</pre></section>';
}

function renderSystemLogDetails() {
  const record = systemLogDetailRecord;
  if (!record) return;
  const content = el('systemLogDrawerContent');
  const detail = systemLogDetailTab;
  document.querySelectorAll('[data-system-log-detail-tab]').forEach(function(button) {
    button.classList.toggle('active', button.dataset.systemLogDetailTab === detail);
  });
  if (!content) return;
  if (detail === 'basic') {
    content.innerHTML = '<div class="system-log-detail-fields">' +
      systemLogDetailField('类型', systemLogCategoryName(record.category)) +
      systemLogDetailField('日志 ID', record.logId, record.logId) +
      systemLogDetailField('请求域名', record.host) +
      systemLogDetailField('请求目标', (record.method || '-') + ' ' + (record.path || '-')) +
      systemLogDetailField('用户 UID', record.userUid, record.userUid) +
      systemLogDetailField('设备 ID', record.deviceId, record.deviceId) +
      systemLogDetailField('身份来源', ({ login: '密码登录', session: '登录会话', registration: '注册', device: '设备关联' })[record.identitySource] || '-') +
      systemLogDetailField('请求关联 ID', record.requestId, record.requestId) +
      systemLogDetailField('操作者', record.actor) +
      systemLogDetailField('User-Agent', record.userAgent) +
      '</div>';
  } else if (detail === 'request' && systemLogPayloadLoading) {
    content.innerHTML = '<div class="loading-state">正在读取请求详细内容…</div>';
  } else if (detail === 'request' && systemLogPayloadError) {
    content.innerHTML = '<div class="error-state">' + esc(systemLogPayloadError) + '</div>';
  } else if (detail === 'request' && systemLogPayload && systemLogPayload.request) {
    content.innerHTML = systemLogPayloadCard('已记录的请求内容', 'request');
  } else if (detail === 'request') {
    content.innerHTML = '<section class="system-log-detail-note"><strong>请求摘要</strong><p>完整请求内容未单独保存；以下仅展示 User-Agent。</p>' +
      '<dl><div><dt>User-Agent</dt><dd>' + esc(record.userAgent || '-') + '</dd></div></dl></section>';
  } else if (detail === 'response' && systemLogPayloadLoading) {
    content.innerHTML = '<div class="loading-state">正在读取响应详细内容…</div>';
  } else if (detail === 'response' && systemLogPayloadError) {
    content.innerHTML = '<div class="error-state">' + esc(systemLogPayloadError) + '</div>';
  } else if (detail === 'response' && systemLogPayload && systemLogPayload.response) {
    content.innerHTML = systemLogPayloadCard('已记录的响应内容', 'response');
  } else if (detail === 'response') {
    content.innerHTML = '<section class="system-log-detail-note"><strong>响应摘要</strong><p>完整响应内容未单独保存，以下为日志中额外保留的说明字段。</p>' +
      '<dl><div><dt>说明</dt><dd>' + esc(record.message || '-') + '</dd></div><div><dt>附加详情</dt><dd>' + esc(record.details || '-') + '</dd></div></dl></section>';
  } else {
    const raw = JSON.stringify(record, null, 2);
    content.innerHTML = '<section class="system-log-json-card"><div class="system-log-json-heading"><strong>原始日志 (JSON)</strong><button type="button" class="secondary" data-system-log-copy="' + esc(raw) + '" aria-label="复制原始日志" title="复制原始日志">' + systemLogCopyIcon() + ' 复制</button></div><pre>' + esc(raw) + '</pre></section>';
  }
  content.querySelectorAll('[data-system-log-copy]').forEach(function(button) {
    button.addEventListener('click', function() { copySystemLogText(button.dataset.systemLogCopy || ''); });
  });
  content.querySelectorAll('[data-system-log-copy-full]').forEach(function(button) {
    button.addEventListener('click', function() {
      copySystemLogText(systemLogPayloadText(button.dataset.systemLogCopyFull || ''));
    });
  });
}

async function copySystemLogText(value) {
  try {
    await navigator.clipboard.writeText(String(value || ''));
    show('日志信息已复制');
  } catch (_) {
    show('复制失败，请检查浏览器剪贴板权限', true);
  }
}

function scheduleSystemLogRangeUpdate() {
  if (systemLogsRangeTimer) clearTimeout(systemLogsRangeTimer);
  systemLogsRangeTimer = setTimeout(function() {
    systemLogsRangeTimer = null;
    applySystemLogFilters();
  }, 120);
}

export function getSystemLogRecordingState() {
  return { settings: systemLogRecordingSettings, loading: systemLogRecordingSettingsLoading };
}

export function openSystemLogs() {
  if (!systemLogsData && !systemLogsLoading) void loadSystemLogs();
}

export function resetSystemLogs() {
  closeSystemLogDetails();
  systemLogsData = null;
  systemLogsLoading = false;
  systemLogsOffset = 0;
  systemLogsCategory = '';
  el('systemLogCategory').value = 'all';
  systemLogsEndpointPath = '';
  systemLogsEndpointMethod = '';
}

export function initializeSystemLogs(analytics) {
  statistics = analytics;
  bindActions('click', 'data-system-log-action', {
    'reset-filters': resetSystemLogFilters,
    'close-details': closeSystemLogDetails,
  });
  document.querySelectorAll('[data-system-log-settings-tab]').forEach(function(tab) {
    tab.addEventListener('click', function() {
      selectSystemLogSettingsTab(tab, false);
    });
    tab.addEventListener('keydown', function(event) {
      const tabs = Array.from(document.querySelectorAll('[data-system-log-settings-tab]'));
      const index = tabs.indexOf(tab);
      let nextIndex = index;
      if (event.key === 'ArrowRight') nextIndex = (index + 1) % tabs.length;
      else if (event.key === 'ArrowLeft') nextIndex = (index - 1 + tabs.length) % tabs.length;
      else if (event.key === 'Home') nextIndex = 0;
      else if (event.key === 'End') nextIndex = tabs.length - 1;
      else return;
      event.preventDefault();
      selectSystemLogSettingsTab(tabs[nextIndex], true);
    });
  });
  document.querySelectorAll('[data-system-log-recording]').forEach(function(input) {
    input.addEventListener('change', function() {
      updateSystemLogRecordingSetting(input);
    });
  });
  document.querySelectorAll('[data-system-log-detail]').forEach(function(input) {
    input.addEventListener('change', function() {
      updateSystemLogDetailSetting(input);
    });
  });
  el('systemLogScheduleToggle').addEventListener('change', updateSystemLogRecordingSchedule);
  document.querySelectorAll('[data-system-log-schedule-time]').forEach(function(input) {
    input.addEventListener('change', updateSystemLogRecordingSchedule);
  });
  document.querySelectorAll('[data-system-log-detail-tab]').forEach(function(button) {
    button.addEventListener('click', function() {
      systemLogDetailTab = button.dataset.systemLogDetailTab || 'basic';
      renderSystemLogDetails();
    });
  });
  el('systemLogsPager').addEventListener('click', function(event) {
    const button = event.target.closest('[data-system-log-page]');
    if (button && !button.disabled) changeSystemLogsPage(button.dataset.systemLogPage);
  });
  el('systemLogsSelectPageButton').addEventListener('click', toggleSystemLogPageSelection);
  el('systemLogsDeleteSelectedButton').addEventListener('click', deleteSelectedSystemLogs);
  el('systemLogsDeleteAllButton').addEventListener('click', deleteAllSystemLogs);
  el('systemLogSearch').addEventListener('input', function() {
    if (systemLogsSearchTimer) clearTimeout(systemLogsSearchTimer);
    systemLogsSearchTimer = setTimeout(applySystemLogFilters, 350);
  });
  el('systemLogStatus').addEventListener('change', applySystemLogFilters);
  el('systemLogCategory').addEventListener('change', function() {
    systemLogsCategory = el('systemLogCategory').value === 'all' ? '' : el('systemLogCategory').value;
    systemLogsEndpointPath = '';
    systemLogsEndpointMethod = '';
    applySystemLogFilters();
  });
  ['systemLogStartDate', 'systemLogEndDate'].forEach(function(id) {
    el(id).addEventListener('input', scheduleSystemLogRangeUpdate);
    el(id).addEventListener('change', scheduleSystemLogRangeUpdate);
  });
  el('systemLogsPageSize').addEventListener('change', function() {
    systemLogsOffset = 0;
    applySystemLogFilters();
  });
  document.addEventListener('keydown', function(event) {
    if (event.key !== 'Escape') return;
    if (systemLogDetailRecord) closeSystemLogDetails();
  });
  setDefaultSystemLogDateRange();
}
