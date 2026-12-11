import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import vm from 'node:vm';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { build } from 'esbuild';

const { outputFiles: [testBundle] } = await build({
  stdin: {
    contents: `
      export { initializeAdminUsers, loadAdminUsers, resetAdminUsers } from "./admin-ui/modules/account/index.client.js";
      export { initializeAdminDeviceLoginPolicy, loadAdminDeviceLoginPolicy, openAdminDeviceLoginPolicy, resetAdminDeviceLoginPolicy } from "./admin-ui/modules/account/index.client.js";
      export { initializeSettingsDrafts, fillState, clearSavedSettings, hasUnsavedAdminChanges } from "./admin-ui/app/settings.client.js";
      export { initializeAppUpdateSettings, parseGithubRepositoryUrl, validateAppUpdateSettings } from "./admin-ui/modules/configuration/index.client.js";
      export { initializeAdminDevices, isAdminDeviceBatchBusy, loadAdminDevices, resetAdminDevices } from "./admin-ui/modules/device/index.client.js";
      export { initializeVipCodes, loadVipCodes, openVipCodes } from "./admin-ui/modules/membership/index.client.js";
      export { loadClientSecurityReports } from "./admin-ui/modules/security/index.client.js";
      export { activateTab, initializeNavigation } from "./admin-ui/app/navigation.client.js";
      export { setAdminToken } from "./admin-ui/core/session/admin-session.client.js";
    `,
    resolveDir: fileURLToPath(new URL('../', import.meta.url)),
  },
  bundle: true,
  write: false,
  format: 'iife',
  globalName: 'modules',
});
const settingsSections = ['subscriptions', 'about-page', 'update-management', 'registration-control'];

// Small DOM/API adapters keep these tests focused on browser-script behavior,
// without accessing a real Worker or substituting the save/filter functions.
function element() {
  const classes = new Set();
  return {
    value: '', checked: false, disabled: false, textContent: '', innerHTML: '',
    children: [], dataset: {}, listeners: {}, open: false, style: {},
    classList: {
      toggle(name, enabled) { if (enabled) classes.add(name); else classes.delete(name); },
      add(name) { classes.add(name); },
      remove(name) { classes.delete(name); },
      contains(name) { return classes.has(name); },
    },
    attributes: {},
    querySelector() { return null; }, querySelectorAll() { return []; },
    append(child) { this.children.push(child); },
    replaceChildren(...children) { this.children = children; },
    closest() { return null; },
    dispatchEvent(event) { event.target = this; dispatch(event.type, this); return true; },
    addEventListener(type, handler) { this.listeners[type] = handler; },
    setAttribute(name, value) { this.attributes[name] = String(value); },
    getAttribute(name) { return this.attributes[name] ?? null; },
    removeAttribute(name) { delete this.attributes[name]; }, focus() { this.focused = true; },
    showModal() { this.open = true; }, close() { this.open = false; },
  };
}

function harness(t) {
  const elements = new Map();
  const get = id => {
    if (!elements.has(id)) elements.set(id, element());
    return elements.get(id);
  };
  const panels = new Map();
  for (const section of settingsSections) {
    const panel = element();
    panel.dataset.panel = section;
    const controls = new Map(['[data-settings-save-status]', '[data-settings-save]', '[data-settings-discard]'].map(selector => [selector, element()]));
    controls.get('[data-settings-discard]').dataset.settingsDiscard = section;
    panel.querySelector = selector => controls.get(selector) || null;
    panels.set(section, panel);
  }
  const resourcePanels = ['remote', 'managed'].map(mode => {
    const panel = element();
    panel.dataset.resourcePanel = mode;
    return panel;
  });
  const resourceModeButtons = ['remote', 'managed'].map(mode => {
    const button = element();
    button.dataset.resourceMode = mode;
    return button;
  });
  const calls = [];
  let confirmResult = true;
  let githubReleaseResponse = {
    version: '4.0.0', htmlUrl: 'https://github.com/ALL2NEXT/Lychee-VPN/releases/tag/v4.0.0',
    publishedAt: '2026-12-01T00:00:00Z',
    assets: [{name: 'lychee-vpn.apk', browserDownloadUrl: 'https://github.com/ALL2NEXT/Lychee-VPN/releases/download/v4.0.0/lychee-vpn.apk'}],
    selectedAsset: {name: 'lychee-vpn.apk', browserDownloadUrl: 'https://github.com/ALL2NEXT/Lychee-VPN/releases/download/v4.0.0/lychee-vpn.apk'},
  };
  const windowEvents = new Map();
  const documentEvents = new Map();
  const timers = new Map();
  let timerId = 0;
  const serverUsers = [
    {id: 1, uid: 'a', nickname: 'Alice', email: 'alice@example.test', accountType: 'formal', status: 'active', identityType: 'human', createdAt: '2026-01-01T00:00:00Z', activeSessionCount: 1, deviceLimit: 4, totalMb: 1.5},
    {id: 2, uid: 'b', nickname: 'Bob', email: 'bob@example.test', accountType: 'banned', status: 'banned', identityType: 'human', createdAt: '2026-01-01T00:00:00Z', activeSessionCount: 0, deviceLimit: null, totalMb: 0},
    ...Array.from({length: 51}, (_, index) => ({
      id: index + 3, uid: `user-${index + 3}`, nickname: `User ${index + 3}`, email: `user-${index + 3}@example.test`,
      accountType: 'formal', status: 'active', identityType: index === 0 ? 'bot' : 'human',
      createdAt: '2026-01-01T00:00:00Z', activeSessionCount: index % 2, deviceLimit: 4, totalMb: index,
    })),
  ];
  const serverDevices = [
    {deviceId: 'device-linked-a', currentUid: 'a', currentAccountStatus: 'active', linkedUids: ['a', 'b'], historicalAccountCount: 2, activeBans: [{sourceUid: 'a', reason: 'client_security_report', bannedAt: '2026-01-02'}], activeBanCount: 1, blocked: true, brand: 'Fixture', model: 'Phone', androidVersion: '15', androidSdk: 35, appVersion: '1.0.0', createdAt: '2026-01-01', lastSeenAt: '2026-01-02'},
    {deviceId: 'device-orphan', currentUid: null, currentAccountStatus: null, linkedUids: [], historicalAccountCount: 0, activeBans: [], activeBanCount: 0, brand: 'Fixture', model: 'Tablet', androidVersion: '14', androidSdk: 34, appVersion: '0.9.0', createdAt: '2025-01-01', lastSeenAt: '2025-01-02'},
    {deviceId: 'device-banned', currentUid: 'b', currentAccountStatus: 'banned', linkedUids: ['b'], historicalAccountCount: 1, activeBans: [{sourceUid: 'admin', reason: 'admin_device_ban', bannedAt: '2024-01-02'}], activeBanCount: 1, blocked: true, brand: 'Fixture', model: 'Watch', androidVersion: '13', androidSdk: 33, appVersion: '0.8.0', createdAt: '2024-01-01', lastSeenAt: '2024-01-02'},
  ];
  const deviceOperations = [];
  const clientSecurityDevice = {
    deviceId: 'security-device-full-fixture-123456789', brand: 'Xiaomi', model: '22041216C',
    androidVersion: '15', androidSdk: 35, appVersion: '2.4.1', lastSecurityStatus: 'flagged',
    lastSecurityCheckAt: '2026-02-03T04:05:06.000Z', blocked: false, totalReportCount: 10,
    latestReportedAt: '2026-02-03T04:05:07.000Z', userUid: 'user-trigger',
    accounts: [
      {uid: 'user-trigger', nickname: 'Trigger User', reported: true},
      {uid: 'user-linked', nickname: 'Linked User', reported: false},
      {uid: 'user-third', nickname: 'Third User', reported: false},
    ],
    findings: [
      {reportId: 401, userUid: 'user-trigger', findingCode: 'frida_maps', reportCount: 3, status: 'pending', firstReportedAt: '2026-02-01T01:00:00.000Z', lastReportedAt: '2026-02-03T04:05:07.000Z', reviewedAt: null},
      {reportId: 402, userUid: 'user-linked', findingCode: 'http_proxy_configured', reportCount: 5, status: 'dismissed', firstReportedAt: '2026-01-30T01:00:00.000Z', lastReportedAt: '2026-02-02T04:05:07.000Z', reviewedAt: '2026-02-02T05:00:00.000Z'},
      {reportId: 403, userUid: 'user-third', findingCode: 'blacklisted_package:com.example.bad', reportCount: 2, status: 'pending', firstReportedAt: '2026-02-02T01:00:00.000Z', lastReportedAt: '2026-02-03T03:05:07.000Z', reviewedAt: null},
    ],
  };
  let securityPolicy = {subscriptionSecurityMode: 'record_only'};
  const securityOperations = [];
  let deviceLoginPolicy = {enabled: true, standardMaxDevices: 4, vipMaxDevices: 8};
  const vipCodes = [{code: 'fixture-vip-code', used: false, durationDays: 30, createdAt: '2026-01-01'}];
  async function requestHandler(url, options) {
    if (url.endsWith('/state')) return {state: JSON.parse(options.body)};
    const parsedUrl = new URL(url, 'https://worker.test');
    if (parsedUrl.pathname.endsWith('/managed-apks')) return {
      storage: {backend: 'filesystem', status: 'connected', uploadAvailable: true, fileCount: 0, usedBytes: 0, availableBytes: 1000000},
      currentVersion: '', currentResourceKey: '', currentDistributionUrl: '', migrationStatus: '', files: [],
    };
    if (parsedUrl.pathname.endsWith('/github-release')) return githubReleaseResponse;
    if (parsedUrl.pathname.endsWith('/security/policy') && options.method === 'PUT') {
      securityPolicy = JSON.parse(options.body);
      return securityPolicy;
    }
    if (parsedUrl.pathname.endsWith('/security/policy')) return securityPolicy;
    const reportReviewPath = parsedUrl.pathname.match(/\/security\/client-reports\/(\d+)\/review$/);
    if (reportReviewPath && options.method === 'POST') {
      const reportId = Number(reportReviewPath[1]);
      const finding = clientSecurityDevice.findings.find(item => item.reportId === reportId);
      const payload = JSON.parse(options.body);
      securityOperations.push({scope: 'finding', reportId, action: payload.action});
      if (finding && payload.action === 'dismiss' && finding.status === 'pending') {
        finding.status = 'dismissed';
        finding.reviewedAt = '2026-02-04T00:00:00.000Z';
      }
      return {ok: true};
    }
    if (parsedUrl.pathname.endsWith('/security/client-reports')) {
      const limit = Number(parsedUrl.searchParams.get('limit') || 25);
      const offset = Number(parsedUrl.searchParams.get('offset') || 0);
      return {devices: [clientSecurityDevice], totalCount: 1, page: Math.floor(offset / limit) + 1, totalPages: 1, hasPrevious: false, hasNext: false, generatedAt: '2026-02-04T00:00:00.000Z'};
    }
    const deviceReviewPath = parsedUrl.pathname.match(/\/security\/devices\/([^/]+)\/review$/);
    if (deviceReviewPath && options.method === 'POST') {
      const payload = JSON.parse(options.body);
      securityOperations.push({scope: 'device', deviceId: decodeURIComponent(deviceReviewPath[1]), action: payload.action});
      if (payload.action === 'ban') {
        clientSecurityDevice.blocked = true;
        for (const finding of clientSecurityDevice.findings) if (finding.status === 'pending') finding.status = 'banned';
      } else if (payload.action === 'dismiss') {
        for (const finding of clientSecurityDevice.findings) if (finding.status === 'pending') finding.status = 'dismissed';
      } else if (payload.action === 'unban') {
        clientSecurityDevice.blocked = false;
        for (const finding of clientSecurityDevice.findings) if (finding.status === 'banned') finding.status = 'dismissed';
      }
      return {ok: true};
    }
    if (parsedUrl.pathname.endsWith('/users') && !parsedUrl.pathname.endsWith('/users/batch')) {
      const params = parsedUrl.searchParams;
      const limit = Number(params.get('limit') || 50);
      const query = (params.get('q') || '').toLowerCase();
      const status = params.get('status') || '';
      const identityType = params.get('identityType') || '';
      const offset = Number((params.get('cursor') || '').replace(/^page:/, '')) || 0;
      const filtered = serverUsers.filter(user =>
        (!status || user.status === status) && (!identityType || user.identityType === identityType) &&
        (!query || [user.uid, user.nickname, user.email].some(value => value.toLowerCase().includes(query))))
        .sort((a, b) => b.id - a.id);
      const users = filtered.slice(offset, offset + limit);
      return {users, totalCount: filtered.length, nextCursor: offset + limit < filtered.length ? `page:${offset + limit}` : null};
    }
    if (parsedUrl.pathname.endsWith('/users/a/device-sessions')) return {devices: [{id: 1, deviceId: 'device-linked-a', brand: 'Fixture', model: 'Phone', androidVersion: '15', appVersion: '1.0.0', loginAt: '2026-01-01', lastActiveAt: '2026-01-02'}], quota: {currentDevices: 1, maxDevices: 4, enabled: true}, userMaxDevices: null};
    if (parsedUrl.pathname.endsWith('/users/a/ip-relations')) return {relations: [{ip: '192.0.2.1', deviceId: 'device-linked-a', requestCount: 2, subscriptionCount: 1, loginCount: 1, firstSeenAt: '2026-01-01', lastSeenAt: '2026-01-02'}]};
    if (url.endsWith('/devices?limit=1000')) return {devices: serverDevices};
    if (url.endsWith('/device-login-policy') && options.method === 'PATCH') {
      deviceLoginPolicy = JSON.parse(options.body);
      return {policy: deviceLoginPolicy};
    }
    if (url.endsWith('/device-login-policy')) return {policy: deviceLoginPolicy};
    if (url.endsWith('/devices/batch') && options.method === 'PATCH') {
      const payload = JSON.parse(options.body);
      deviceOperations.push(payload);
      return {changedDeviceCount: payload.deviceIds.length};
    }
    if (url.endsWith('/vip-codes?limit=200')) return {codes: vipCodes};
    if (url.endsWith('/vip-codes') && options.method === 'POST') {
      return {codes: [{code: 'fixture-issued-vip-code', ...JSON.parse(options.body)}]};
    }
    if (url.endsWith('/users/batch') && options.method === 'DELETE') {
      const { uids } = JSON.parse(options.body);
      for (let i = serverUsers.length - 1; i >= 0; i--) if (uids.includes(serverUsers[i].uid)) serverUsers.splice(i, 1);
      return {changed: uids.length};
    }
    return {ok: true};
  }
  function dispatch(type, target) {
    for (const listener of documentEvents.get(type) || []) listener({ target });
  }
  const context = vm.createContext({
    confirm: () => true,
    URL,
    URLSearchParams,
    setTimeout(callback) { timers.set(++timerId, callback); return timerId; },
    clearTimeout(id) { timers.delete(id); },
    document: {
      getElementById: get,
      createElement(tag) { const node = element(); node.tagName = String(tag).toUpperCase(); return node; },
      querySelector(selector) {
        return panels.get(selector.match(/^\[data-panel="(.+)"\]$/)?.[1]) || null;
      },
      querySelectorAll(selector) {
        if (selector === '[data-settings-discard]') return [...panels.values()].map(panel => panel.querySelector(selector));
        if (selector === '[data-resource-panel]') return resourcePanels;
        if (selector === '[data-resource-mode]') return resourceModeButtons;
        return [];
      },
      addEventListener(type, handler) {
        const listeners = documentEvents.get(type) || [];
        listeners.push(handler);
        documentEvents.set(type, listeners);
      },
      dispatchEvent(event) {
        for (const listener of documentEvents.get(event.type) || []) listener(event);
        return true;
      },
    },
    Event: class { constructor(type) { this.type = type; } },
    window: {location: {origin: 'https://worker.test'}, confirm() { return confirmResult; }, localStorage: {getItem() { return null; }, setItem() {}}, addEventListener(type, handler) { windowEvents.set(type, handler); }},
    fetch: async (url, options = {}) => {
      calls.push({url, ...options});
      const data = await requestHandler(url, options);
      const ok = data.ok !== false;
      return {ok, status: ok ? 200 : 400, text: async () => JSON.stringify(data), json: async () => data};
    },
  });
  vm.runInContext(testBundle.text.replaceAll('__ADMIN_BASE_PATH__', '/local-admin'), context);
  const modules = context.modules;
  for (const id of ['latestAppVersion', 'remoteSourceUrl', 'cdnEnabled']) {
    get(id).closest = selector => selector === '.tab-panel[data-panel]' ? panels.get('update-management') : null;
    get(id).dispatchEvent = event => { event.target = get(id); dispatch(event.type, get(id)); return true; };
  }
  modules.initializeAdminUsers();
  modules.initializeAdminDeviceLoginPolicy();
  modules.initializeAdminDevices();
  modules.initializeVipCodes();
  modules.initializeSettingsDrafts();
  modules.initializeAppUpdateSettings();
  modules.fillState({subscriptionGroups: [], settings: {}});
  t.after(() => modules.clearSavedSettings());
  return {
    get, panels, calls, windowEvents, modules, deviceOperations, securityOperations, clientSecurityDevice,
    dispatchAction(type, attribute, action, dataset = {}, checked = false) {
      const actionElement = {
        dataset, checked,
        getAttribute(name) { return name === attribute ? action : null; },
      };
      dispatch(type, {closest(selector) { return selector === '[' + attribute + ']' ? actionElement : null; }});
      return actionElement;
    },
    changeUserFilter() { this.dispatchAction('change', 'data-account-action', 'server-filter'); },
    edit(section) {
      dispatch('input', {
        closest: selector => selector === '.tab-panel[data-panel]' ? panels.get(section) || {dataset: {panel: section}} : null,
      });
    },
    setGithubReleaseResponse(response) { githubReleaseResponse = response; },
    setConfirmResult(result) { confirmResult = result; },
    async runNextSave() {
      const [id, callback] = timers.entries().next().value;
      timers.delete(id);
      callback();
      await new Promise(resolve => setImmediate(resolve));
    },
    resourcePanels,
    resourceModeButtons,
  };
}

function extractNavigationGroup(nav, name) {
  const marker = '<div class="nav-group" data-nav-group="' + name + '">';
  const start = nav.indexOf(marker);
  assert.notEqual(start, -1, 'missing navigation group: ' + name);
  const contentStart = start + marker.length;
  const divTags = /<\/?div\b[^>]*>/g;
  divTags.lastIndex = contentStart;
  let depth = 1;
  let match;
  while ((match = divTags.exec(nav))) {
    if (match[0].startsWith('</')) depth -= 1;
    else depth += 1;
    if (depth === 0) return nav.slice(contentStart, match.index);
  }
  assert.fail('unterminated navigation group: ' + name);
}

function navigationHarness(savedGroups) {
  const localStorage = new Map([['admin.navigation-expanded.v1', JSON.stringify(savedGroups)]]);
  const groupDefinitions = {
    dashboard: ['user-trends', 'traffic-trends', 'profile-ratio'],
    'user-management': ['users', 'registration-control', 'login-policy', 'vip-codes'],
    'client-management': ['notifications', 'update-management', 'about-page'],
    'security-center': ['environment-anomalies'],
    'system-logs': ['system-logs', 'system-log-settings'],
  };
  const labels = {
    'user-trends': '用户趋势', 'traffic-trends': '流量趋势', 'profile-ratio': '占比画像',
    users: '用户总表', 'registration-control': '注册管理', 'vip-codes': 'VIP 卡密',
    subscriptions: '订阅管理', notifications: '通知管理', 'update-management': '版本更新',
    'about-page': '关于页', 'environment-anomalies': '环境异常', 'system-logs': '网络日志',
    'system-log-settings': '记录控制',
  };
  labels['login-policy'] = '登录策略';
  const tabs = new Map(Object.keys(labels).map(name => {
    const tab = element();
    tab.dataset.tab = name;
    tab.textContent = labels[name];
    return [name, tab];
  }));
  const groups = Object.entries(groupDefinitions).map(([name, children]) => {
    const group = element();
    group.dataset.navGroup = name;
    const parent = element();
    const submenu = element();
    group.querySelector = selector => selector === '.nav-parent' ? parent : selector === '.nav-submenu' ? submenu : null;
    group.querySelectorAll = selector => selector === '.tab-button[data-tab]' ? children.map(child => tabs.get(child)) : [];
    return group;
  });
  const single = element();
  single.dataset.tab = 'subscriptions';
  single.textContent = labels.subscriptions;
  tabs.set('subscriptions', single);
  const panels = Array.from(tabs.keys(), name => {
    const panel = element();
    panel.dataset.panel = name;
    return panel;
  });
  const elements = new Map();
  const get = id => {
    if (!elements.has(id)) elements.set(id, element());
    return elements.get(id);
  };
  const bodyClasses = new Set();
  const context = vm.createContext({
    document: {
      body: {classList: {toggle(name, enabled) { if (enabled) bodyClasses.add(name); else bodyClasses.delete(name); }}},
      getElementById: get,
      querySelector(selector) {
        const tabName = selector.match(/^\.tab-button\[data-tab="([^"]+)"\]$/)?.[1];
        return tabName ? tabs.get(tabName) || null : null;
      },
      querySelectorAll(selector) {
        if (selector === '.nav-group') return groups;
        if (selector === '.tab-button[data-tab]') return [...tabs.values()];
        if (selector === '.tab-panel') return panels;
        return [];
      },
    },
    window: {
      localStorage: {
        getItem(key) { return localStorage.has(key) ? localStorage.get(key) : null; },
        setItem(key, value) { localStorage.set(key, value); },
      },
      scrollTo() {},
    },
    fetch: async () => ({ok: true, status: 200, text: async () => JSON.stringify({policy: {enabled: true, standardMaxDevices: 4, vipMaxDevices: 8}})}),
    setInterval() { return 1; },
    clearInterval() {},
  });
  vm.runInContext(testBundle.text.replaceAll('__ADMIN_BASE_PATH__', '/local-admin'), context);
  return {groups, tabs, panels, bodyClasses, localStorage, title: get('dashboardTitle'), modules: context.modules};
}

test('后台菜单层级、页面注册和设备管理入口符合目标结构', () => {
  const moduleRoot = new URL('../admin-ui/modules/', import.meta.url);
  const document = readFileSync(new URL('../admin-ui/layout/document.html', import.meta.url), 'utf8');
  const nav = document.match(/<nav class="tab-nav"[\s\S]*?<\/nav>/)?.[0] || '';
  const groupNames = Array.from(nav.matchAll(/data-nav-group="([^"]+)"/g), match => match[1]);
  assert.deepEqual(groupNames, ['dashboard', 'user-management', 'client-management', 'security-center', 'system-logs']);
  const expectedGroups = {
    dashboard: ['user-trends', 'traffic-trends', 'profile-ratio'],
    'user-management': ['users', 'registration-control', 'login-policy', 'vip-codes'],
    'client-management': ['notifications', 'update-management', 'about-page'],
    'security-center': ['environment-anomalies'],
    'system-logs': ['system-logs', 'system-log-settings'],
  };
  for (const [name, expected] of Object.entries(expectedGroups)) {
    const group = extractNavigationGroup(nav, name);
    assert.deepEqual(Array.from(group.matchAll(/data-tab="([^"]+)"/g), match => match[1]), expected);
  }
  const tabIds = Array.from(nav.matchAll(/data-tab="([^"]+)"/g), match => match[1]);
  assert.deepEqual(tabIds, [
    'user-trends', 'traffic-trends', 'profile-ratio', 'users', 'registration-control', 'login-policy', 'vip-codes',
    'subscriptions', 'notifications', 'update-management', 'about-page', 'environment-anomalies',
    'system-logs', 'system-log-settings',
  ]);
  assert.match(nav, /class="tab-button nav-single"[^>]*data-tab="subscriptions"[^>]*>[\s\S]*?<span>订阅管理<\/span>/);
  assert.match(nav, /客户端管理/);
  assert.match(document, /data-session-action="logout">退出登录/);
  assert.doesNotMatch(nav, /data-tab="device-management"/);

  const pageFiles = readdirSync(moduleRoot, {recursive: true})
    .filter(path => path.endsWith('.html'));
  const html = pageFiles.map(path => {
    return readFileSync(new URL(path.replaceAll('\\', '/'), moduleRoot), 'utf8');
  }).join('');
  const fullDocument = document.replace('<!-- __ADMIN_PANELS__ -->', () => html);
  const panelIds = Array.from(fullDocument.matchAll(/data-panel="([^"]+)"/g), match => match[1]);
  assert.deepEqual([...new Set(panelIds)].sort(), [...tabIds].sort());
  assert.doesNotMatch(fullDocument, /data-panel="device-management"/);
  assert.doesNotMatch(fullDocument, /adminDeviceManagementDialog|__DEVICE_MANAGEMENT_DIALOG__|data-device-action="open"/);
  const users = readFileSync(new URL('account/users.html', moduleRoot), 'utf8');
  const loginPolicy = readFileSync(new URL('account/login-policy.html', moduleRoot), 'utf8');
  const panelRefresh = readFileSync(new URL('../admin-ui/app/panel-refresh.client.js', import.meta.url), 'utf8');
  assert.doesNotMatch(users, /deviceLoginLimitEnabled|deviceLoginStandardLimit|deviceLoginVipLimit|data-login-policy-action/);
  assert.match(loginPolicy, /data-panel="login-policy"/);
  assert.match(loginPolicy, /id="deviceLoginLimitEnabled"/);
  assert.match(loginPolicy, /id="deviceLoginStandardLimit"/);
  assert.match(loginPolicy, /id="deviceLoginVipLimit"/);
  assert.match(loginPolicy, /data-login-policy-action="save"/);
  assert.match(panelRefresh, /'login-policy': function\(\) \{ return loadAdminDeviceLoginPolicy\(\); \}/);
  assert.match(users, /id="adminDeviceSelectionCount"/);
  assert.match(users, /data-device-action="select-visible"/);
  assert.match(users, /data-device-action="ban"/);
  assert.match(users, /data-device-action="unban"/);
  assert.match(users, /id="adminUnlinkedDevices"/);

  const registration = readFileSync(new URL('registration/registration-control.html', moduleRoot), 'utf8');
  const vipCodes = readFileSync(new URL('membership/vip-codes.html', moduleRoot), 'utf8');
  assert.doesNotMatch(registration, /vipCodesTable|vipCodeCount|membership-action/);
  assert.match(vipCodes, /data-panel="vip-codes"/);
  assert.match(vipCodes, /vipCodesTable/);
});

test('导航保留多个展开分组、按页面展开当前分组并更新选中项和标题', () => {
  const h = navigationHarness(['dashboard', 'system-logs']);
  h.modules.initializeNavigation();
  assert.equal(h.groups.find(group => group.dataset.navGroup === 'dashboard').querySelector('.nav-submenu').hidden, false);
  assert.equal(h.groups.find(group => group.dataset.navGroup === 'system-logs').querySelector('.nav-submenu').hidden, false);
  const userGroup = h.groups.find(group => group.dataset.navGroup === 'user-management');
  userGroup.querySelector('.nav-parent').onclick();
  assert.equal(userGroup.querySelector('.nav-submenu').hidden, false);
  assert.deepEqual(JSON.parse(h.localStorage.get('admin.navigation-expanded.v1')).sort(), ['dashboard', 'system-logs', 'user-management']);

  h.modules.activateTab('vip-codes');
  assert.equal(h.tabs.get('vip-codes').getAttribute('aria-selected'), 'true');
  assert.equal(h.title.textContent, 'VIP 卡密');
  assert.equal(h.panels.find(panel => panel.dataset.panel === 'vip-codes').classList.contains('active'), true);
  assert.equal(userGroup.querySelector('.nav-submenu').hidden, false);
  h.modules.activateTab('login-policy');
  assert.equal(h.tabs.get('login-policy').getAttribute('aria-selected'), 'true');
  assert.equal(h.title.textContent, '登录策略');
  assert.equal(h.panels.find(panel => panel.dataset.panel === 'login-policy').classList.contains('active'), true);
  assert.equal(userGroup.querySelector('.nav-submenu').hidden, false);
  h.modules.activateTab('subscriptions');
  assert.equal(h.tabs.get('subscriptions').getAttribute('aria-selected'), 'true');
  assert.equal(h.title.textContent, '订阅管理');
  assert.equal(h.bodyClasses.has('subscriptions-fullscreen'), true);
  assert.equal(userGroup.querySelector('.nav-submenu').hidden, false);
});

test('用户总表使用服务端游标分页和筛选，详情按需加载，设备管理独立运行', async () => {
  const h = harness({after() {}});
  assert.equal(await h.modules.loadAdminUsers(), true);
  assert.match(h.get('userAdminTable').innerHTML, /data-admin-user-row="user-53"/);
  assert.doesNotMatch(h.get('userAdminTable').innerHTML, /data-admin-user-row="a"/);
  assert.equal(h.get('userAdminNext').disabled, false);
  const firstPage = h.calls.find(call => new URL(call.url, 'https://worker.test').pathname.endsWith('/users'));
  assert.equal(new URL(firstPage.url, 'https://worker.test').searchParams.get('limit'), '50');
  assert.equal(h.calls.some(call => call.url.endsWith('/security/accounts')), false);

  h.dispatchAction('click', 'data-account-action', 'next-page');
  await new Promise(resolve => setImmediate(resolve));
  const secondPage = h.calls.filter(call => new URL(call.url, 'https://worker.test').pathname.endsWith('/users')).at(-1);
  assert.equal(new URL(secondPage.url, 'https://worker.test').searchParams.get('cursor'), 'page:50');
  assert.match(h.get('userAdminTable').innerHTML, /data-admin-user-row="a"/);
  h.dispatchAction('click', 'data-account-action', 'previous-page');
  await new Promise(resolve => setImmediate(resolve));

  h.get('userAdminSearch').value = 'Alice';
  h.changeUserFilter();
  await new Promise(resolve => setImmediate(resolve));
  const searchRequest = h.calls.filter(call => new URL(call.url, 'https://worker.test').pathname.endsWith('/users')).at(-1);
  assert.equal(new URL(searchRequest.url, 'https://worker.test').searchParams.get('q'), 'Alice');
  assert.match(h.get('userAdminTable').innerHTML, /data-admin-user-row="a"/);
  h.dispatchAction('click', 'data-account-action', 'open-user-details', {userUid: 'a'});
  await new Promise(resolve => setImmediate(resolve));
  assert.ok(h.calls.some(call => call.url.endsWith('/users/a/device-sessions')));
  assert.ok(h.calls.some(call => call.url.endsWith('/users/a/ip-relations')));
  assert.match(h.get('userAdminDeviceSessionContent').innerHTML, /192\.0\.2\.1/);

  assert.equal(await h.modules.loadAdminDevices(true), true);
  assert.match(h.get('adminUnlinkedDevices').innerHTML, /device-orphan/);

  h.get('adminDeviceSearch').value = 'device-orphan';
  h.dispatchAction('input', 'data-device-action', 'render-unlinked');
  assert.match(h.get('adminUnlinkedDevices').innerHTML, /device-orphan/);
  assert.doesNotMatch(h.get('adminUnlinkedDevices').innerHTML, /device-banned/);

  h.get('adminDeviceSearch').value = '';
  h.dispatchAction('change', 'data-device-action', 'select-device', {deviceId: 'device-linked-a'}, true);
  h.dispatchAction('change', 'data-device-action', 'select-device', {deviceId: 'device-orphan'}, true);
  assert.equal(h.get('adminDeviceSelectionCount').textContent, '已选择 2 台设备');
  h.dispatchAction('click', 'data-device-action', 'ban');
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(h.deviceOperations.at(-1).deviceIds.sort(), ['device-linked-a', 'device-orphan']);
  assert.equal(h.deviceOperations.at(-1).action, 'ban');
  assert.equal(h.get('adminDeviceSelectionCount').textContent, '已选择 0 台设备');

  h.dispatchAction('change', 'data-device-action', 'select-device', {deviceId: 'device-banned'}, true);
  h.dispatchAction('click', 'data-device-action', 'unban');
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(h.deviceOperations.at(-1).deviceIds, ['device-banned']);
  assert.equal(h.deviceOperations.at(-1).action, 'unban');
});

test('全局登录策略在独立页面读取、保存、刷新并保留现有范围校验', async () => {
  const h = harness({after() {}});
  assert.equal(await h.modules.loadAdminDeviceLoginPolicy(), true);
  assert.equal(h.get('deviceLoginLimitEnabled').checked, true);
  assert.equal(h.get('deviceLoginStandardLimit').value, '4');
  assert.equal(h.get('deviceLoginVipLimit').value, '8');

  h.get('deviceLoginLimitEnabled').checked = false;
  h.get('deviceLoginStandardLimit').value = '6';
  h.get('deviceLoginVipLimit').value = '12';
  h.dispatchAction('click', 'data-login-policy-action', 'save');
  await new Promise(resolve => setImmediate(resolve));
  const save = h.calls.find(call => call.url.endsWith('/device-login-policy') && call.method === 'PATCH');
  assert.deepEqual(JSON.parse(save.body), {enabled: false, standardMaxDevices: 6, vipMaxDevices: 12});

  h.get('deviceLoginLimitEnabled').checked = true;
  h.get('deviceLoginStandardLimit').value = '1001';
  const saveCount = h.calls.filter(call => call.url.endsWith('/device-login-policy') && call.method === 'PATCH').length;
  h.dispatchAction('click', 'data-login-policy-action', 'save');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(h.calls.filter(call => call.url.endsWith('/device-login-policy') && call.method === 'PATCH').length, saveCount);

  assert.equal(await h.modules.loadAdminDeviceLoginPolicy(), true);
  assert.equal(h.get('deviceLoginLimitEnabled').checked, false);
  assert.equal(h.get('deviceLoginStandardLimit').value, '6');
  assert.equal(h.get('deviceLoginVipLimit').value, '12');
  h.modules.resetAdminDeviceLoginPolicy();
  assert.equal(h.get('deviceLoginLimitEnabled').checked, false);
  assert.equal(h.get('deviceLoginStandardLimit').value, '3');
  assert.equal(h.get('deviceLoginVipLimit').value, '5');
});

test('VIP 卡密独立加载、发放和供手动刷新使用', async () => {
  const h = harness({after() {}});
  h.modules.setAdminToken('fixture-admin-session');
  h.modules.openVipCodes();
  await new Promise(resolve => setImmediate(resolve));
  assert.match(h.get('vipCodesTable').innerHTML, /fixture-vip-code/);
  const listCalls = h.calls.filter(call => call.url.endsWith('/vip-codes?limit=200'));
  assert.equal(listCalls.length, 1);

  h.get('vipCodeCount').value = '2';
  h.get('vipCodeDurationDays').value = '45';
  h.dispatchAction('click', 'data-membership-action', 'issue');
  await new Promise(resolve => setImmediate(resolve));
  const issue = h.calls.find(call => call.url.endsWith('/vip-codes') && call.method === 'POST');
  assert.deepEqual(JSON.parse(issue.body), {count: 2, durationDays: 45});
  assert.equal(h.calls.filter(call => call.url.endsWith('/vip-codes?limit=200')).length, 2);
});

test('注册状态筛选已移除，封禁状态筛选仍可用', async t => {
  const h = harness(t);
  const pages = new URL('../admin-ui/modules/', import.meta.url);
  const panels = readdirSync(pages, { recursive: true })
    .filter(path => path.endsWith('.html'))
    .map(path => readFileSync(new URL(path.replaceAll('\\', '/'), pages), 'utf8'));
  const document = readFileSync(new URL('../admin-ui/layout/document.html', import.meta.url), 'utf8');
  const html = document.replace('<!-- __ADMIN_PANELS__ -->', () => panels.join(''));
  assert.equal(html.includes('data-admin-user-filter-toggle="type"'), false);
  assert.match(html, /id="userAdminIdentityFilter"/);
  assert.match(html, /id="userAdminStatusFilter"/);
  const subscriptions = readFileSync(new URL('subscription/subscriptions.client.js', pages), 'utf8');
  assert.equal(subscriptions.includes('data-field="allowedAccountTypes"'), false);
  assert.equal(await h.modules.loadAdminUsers(), true);
  h.get('userAdminStatusFilter').value = 'banned';
  h.changeUserFilter();
  await new Promise(resolve => setImmediate(resolve));
  assert.match(h.get('userAdminTable').innerHTML, /data-admin-user-row="b"/);
  assert.doesNotMatch(h.get('userAdminTable').innerHTML, /data-admin-user-row="a"/);
  const bannedRequest = h.calls.filter(call => new URL(call.url, 'https://worker.test').pathname.endsWith('/users')).at(-1);
  assert.equal(new URL(bannedRequest.url, 'https://worker.test').searchParams.get('status'), 'banned');
  h.get('userAdminSearch').value = 'Alice';
  h.get('userAdminStatusFilter').value = 'active';
  h.changeUserFilter();
  await new Promise(resolve => setImmediate(resolve));
  assert.match(h.get('userAdminTable').innerHTML, /data-admin-user-row="a"/);
  assert.doesNotMatch(h.get('userAdminTable').innerHTML, /data-admin-user-row="b"/);
  const activeRequest = h.calls.filter(call => new URL(call.url, 'https://worker.test').pathname.endsWith('/users')).at(-1);
  assert.equal(new URL(activeRequest.url, 'https://worker.test').searchParams.get('q'), 'Alice');
  h.get('userAdminStatusFilter').value = '';
  h.get('userAdminSearch').value = '';
  h.get('userAdminIdentityFilter').value = 'bot';
  h.changeUserFilter();
  await new Promise(resolve => setImmediate(resolve));
  assert.match(h.get('userAdminTable').innerHTML, /data-admin-user-row="user-3"/);
  const identityRequest = h.calls.filter(call => new URL(call.url, 'https://worker.test').pathname.endsWith('/users')).at(-1);
  assert.equal(new URL(identityRequest.url, 'https://worker.test').searchParams.get('identityType'), 'bot');
});

test('保存关于页时保留未提交的版本更新草稿', async t => {
  const h = harness(t);
  for (const panel of h.panels.values()) assert.equal(panel.dataset.settingsDirty, 'false');
  h.get('websiteUrl').value = 'https://example.test';
  h.get('latestAppVersion').value = '2.0.0';
  h.get('remoteSourceUrl').value = 'https://example.test/app.apk';
  h.edit('about-page');
  h.edit('update-management');
  await h.runNextSave();
  const request = h.calls.find(call => call.method === 'PUT');
  assert.equal(request.url, '/local-admin/api/state');
  const payload = JSON.parse(request.body);
  assert.equal(payload.settings.websiteUrl, 'https://example.test');
  assert.equal(Object.hasOwn(payload.settings, 'latestAppVersion'), false);
  assert.equal(Object.hasOwn(payload.settings, 'appDownloadUrl'), false);
  assert.equal(Object.hasOwn(payload, 'notice'), false);
  assert.equal(Object.hasOwn(payload, 'appUpdate'), false);
  assert.equal(h.get('latestAppVersion').value, '2.0.0');
  assert.equal(h.panels.get('about-page').dataset.settingsDirty, 'false');
  assert.equal(h.panels.get('update-management').dataset.settingsDirty, 'true');
});

test('资源来源面板切换不自动发布，远程资源表单校验不完整草稿', async t => {
  const h = harness(t);
  assert.equal(h.resourcePanels.find(panel => panel.dataset.resourcePanel === 'remote').hidden, false);
  assert.equal(h.resourcePanels.find(panel => panel.dataset.resourcePanel === 'managed').hidden, true);
  h.resourceModeButtons.find(button => button.dataset.resourceMode === 'managed').listeners.click();
  assert.equal(h.resourcePanels.find(panel => panel.dataset.resourcePanel === 'remote').hidden, true);
  assert.equal(h.resourcePanels.find(panel => panel.dataset.resourcePanel === 'managed').hidden, false);
  assert.equal(h.modules.hasUnsavedAdminChanges(), false);

  assert.equal(h.modules.validateAppUpdateSettings({
    latestAppVersion: '2.0.0', remoteSourceUrl: '', cdnEnabled: false,
  }), 'incomplete_app_update_config');
  assert.equal(h.modules.validateAppUpdateSettings({
    latestAppVersion: '2.0.0', remoteSourceUrl: 'javascript:alert(1)', cdnEnabled: false,
  }), 'invalid_remote_source_url');

  h.get('latestAppVersion').value = '2.0.0';
  h.get('remoteSourceUrl').value = '';
  h.edit('update-management');
  await h.runNextSave();
  assert.equal(h.calls.some(call => call.method === 'PUT'), false);
  assert.equal(h.panels.get('update-management').dataset.settingsDirty, 'true');
});

test('GitHub Release 地址解析支持仓库、Release、标签和 APK 下载地址', () => {
  const parse = harness({after() {}}).modules.parseGithubRepositoryUrl;
  for (const path of [
    'https://github.com/OWNER/REPO',
    'https://github.com/OWNER/REPO/releases',
    'https://github.com/OWNER/REPO/releases/latest',
    'https://github.com/OWNER/REPO/releases/tag/v1.0.0',
  ]) {
    assert.deepEqual(JSON.parse(JSON.stringify(parse(path))), {owner: 'OWNER', repo: 'REPO', preferredAssetName: ''});
  }
  assert.deepEqual(JSON.parse(JSON.stringify(parse('https://github.com/OWNER/REPO/releases/download/v1.0.0/app.apk'))), {
    owner: 'OWNER', repo: 'REPO', preferredAssetName: 'app.apk',
  });
  assert.deepEqual(JSON.parse(JSON.stringify(parse(''))), {owner: 'ALL2NEXT', repo: 'Lychee-VPN', preferredAssetName: ''});
  assert.equal(parse('https://files.example.com/app.apk'), null);
  assert.equal(parse('https://github.com/OWNER/REPO/issues'), null);
});

test('GitHub Release 获取复用管理员 API 和表单草稿修改流程', async t => {
  const h = harness(t);
  h.get('latestAppVersion').value = '3.9.0';
  h.get('remoteSourceUrl').value = '';
  const button = h.get('fetchGithubRelease');
  assert.equal(button.disabled, false);
  await button.listeners.click();

  assert.equal(h.get('latestAppVersion').value, '4.0.0');
  assert.equal(h.get('remoteSourceUrl').value, 'https://github.com/ALL2NEXT/Lychee-VPN/releases/download/v4.0.0/lychee-vpn.apk');
  assert.equal(h.modules.hasUnsavedAdminChanges(), true);
  assert.equal(h.panels.get('update-management').dataset.settingsDirty, 'true');
  assert.equal(h.get('appDownloadUrlPreview').value, '');
  const request = h.calls.find(call => new URL(call.url).pathname.endsWith('/github-release'));
  assert.equal(request.method, 'POST');
  assert.deepEqual(JSON.parse(request.body), {owner: 'ALL2NEXT', repo: 'Lychee-VPN', preferredAssetName: ''});
  assert.equal(new URL(request.url).origin, 'https://worker.test');
  assert.equal(new URL(request.url).pathname, '/local-admin/api/github-release');
  await h.runNextSave();
  const saveRequest = h.calls.find(call => new URL(call.url, 'https://worker.test').pathname.endsWith('/state') && call.method === 'PUT');
  const savedSettings = JSON.parse(saveRequest.body).settings;
  assert.equal(savedSettings.latestAppVersion, '4.0.0');
  assert.equal(savedSettings.remoteSourceUrl, 'https://github.com/ALL2NEXT/Lychee-VPN/releases/download/v4.0.0/lychee-vpn.apk');
  assert.equal(h.panels.get('update-management').dataset.settingsDirty, 'false');
});

test('多 APK Release 需要管理员选择，版本回退确认取消时不改现有字段', async t => {
  const h = harness(t);
  h.get('latestAppVersion').value = '5.0.0';
  h.get('remoteSourceUrl').value = 'https://files.example.com/existing.apk';
  h.setGithubReleaseResponse({
    version: '4.9.0', assets: [
      {name: 'arm64.apk', browserDownloadUrl: 'https://github.com/o/r/releases/download/v4.9.0/arm64.apk'},
      {name: 'universal.apk', browserDownloadUrl: 'https://github.com/o/r/releases/download/v4.9.0/universal.apk'},
    ], selectedAsset: null,
  });
  h.get('remoteSourceUrl').value = 'https://github.com/o/r/releases';
  h.get('remoteSourceUrl').listeners.input();
  await h.get('fetchGithubRelease').listeners.click();
  assert.equal(h.get('githubReleaseAssetPicker').hidden, false);
  assert.equal(h.get('latestAppVersion').value, '5.0.0');
  h.get('githubReleaseAssetSelect').value = '1';
  h.get('githubReleaseAssetSelect').listeners.change();
  h.setConfirmResult(false);
  h.get('applyGithubReleaseAsset').listeners.click();
  assert.equal(h.get('latestAppVersion').value, '5.0.0');
  assert.equal(h.get('remoteSourceUrl').value, 'https://github.com/o/r/releases');
  assert.equal(h.get('githubReleaseStatus').textContent.includes('已取消'), true);
});

test('非 GitHub 文件直链禁用自动获取但保留手动编辑能力', t => {
  const h = harness(t);
  const input = h.get('remoteSourceUrl');
  h.modules.fillState({settings: {resourceMode: 'remote', remoteSourceUrl: 'https://files.example.com/saved.apk'}});
  assert.equal(h.get('fetchGithubRelease').disabled, true);
  input.value = 'https://files.example.com/app.apk';
  input.listeners.input();
  assert.equal(h.get('fetchGithubRelease').disabled, true);
  assert.match(h.get('githubReleaseHint').textContent, /仍可手动填写直链/);
  input.value = 'https://files.example.com/other.apk';
  assert.equal(input.value, 'https://files.example.com/other.apk');
});

test('GitHub 查询失败时保留现有版本和来源配置', async t => {
  const h = harness(t);
  h.setGithubReleaseResponse({ok: false, error: 'github_release_apk_not_found'});
  h.get('latestAppVersion').value = '3.2.1';
  h.get('remoteSourceUrl').value = 'https://github.com/ALL2NEXT/Lychee-VPN/releases';
  await h.get('fetchGithubRelease').listeners.click();
  assert.equal(h.get('latestAppVersion').value, '3.2.1');
  assert.equal(h.get('remoteSourceUrl').value, 'https://github.com/ALL2NEXT/Lychee-VPN/releases');
  assert.match(h.get('githubReleaseStatus').textContent, /没有 APK 附件/);
});

test('GitHub 查询加载期间禁用重复请求', async t => {
  const h = harness(t);
  let finishRequest;
  h.setGithubReleaseResponse(new Promise(resolve => { finishRequest = resolve; }));
  const button = h.get('fetchGithubRelease');
  const pending = button.listeners.click();
  assert.equal(button.disabled, true);
  assert.equal(button.textContent, '正在获取…');
  await button.listeners.click();
  assert.equal(h.calls.filter(call => new URL(call.url).pathname.endsWith('/github-release')).length, 1);
  finishRequest({
    version: '4.0.0', assets: [{name: 'lychee-vpn.apk', browserDownloadUrl: 'https://github.com/o/r/releases/download/v4/lychee-vpn.apk'}],
    selectedAsset: {name: 'lychee-vpn.apk', browserDownloadUrl: 'https://github.com/o/r/releases/download/v4/lychee-vpn.apk'},
  });
  await pending;
  assert.equal(button.disabled, false);
});

test('获取期间原始地址被修改时丢弃过期结果', async t => {
  const h = harness(t);
  let finishRequest;
  h.get('latestAppVersion').value = '3.0.0';
  h.get('remoteSourceUrl').value = 'https://github.com/first/repo/releases';
  h.setGithubReleaseResponse(new Promise(resolve => { finishRequest = resolve; }));
  const pending = h.get('fetchGithubRelease').listeners.click();
  h.get('remoteSourceUrl').value = 'https://github.com/second/repo/releases';
  h.get('remoteSourceUrl').listeners.input();
  finishRequest({
    version: '4.0.0', assets: [{name: 'app.apk', browserDownloadUrl: 'https://github.com/o/r/releases/download/v4/app.apk'}],
    selectedAsset: {name: 'app.apk', browserDownloadUrl: 'https://github.com/o/r/releases/download/v4/app.apk'},
  });
  await pending;
  assert.equal(h.get('latestAppVersion').value, '3.0.0');
  assert.equal(h.get('remoteSourceUrl').value, 'https://github.com/second/repo/releases');
  assert.match(h.get('githubReleaseStatus').textContent, /地址在获取过程中已更改/);
});


test('离开提示只检查未保存的设置', t => {
  const h = harness(t);
  let prevented = false;
  const event = {preventDefault() { prevented = true; }};
  const beforeUnload = h.windowEvents.get('beforeunload');
  h.edit('notice');
  h.edit('app-update');
  beforeUnload(event);
  assert.equal(prevented, false);
  h.edit('about-page');
  beforeUnload(event);
  assert.equal(prevented, true);
  h.modules.resetAdminUsers();
  h.modules.clearSavedSettings();
  assert.equal(h.modules.hasUnsavedAdminChanges(), false);
});

test('security anomaly list is a compact table and its modal includes every device, account, and finding detail', async () => {
  const h = harness({after() {}});
  assert.equal(await h.modules.loadClientSecurityReports(true), true);
  await new Promise(resolve => setImmediate(resolve));

  const host = h.get('clientSecurityReports');
  const dialog = h.get('clientSecurityReportDialog');
  const content = h.get('clientSecurityReportDialogContent');
  assert.match(host.innerHTML, /<table class="security-report-table"/);
  assert.match(host.innerHTML, /Xiaomi 22041216C/);
  assert.match(host.innerHTML, /\+2/);
  assert.match(host.innerHTML, /3.{0,20}10/);
  assert.doesNotMatch(host.innerHTML, /user-linked|user-third|http_proxy_configured|blacklisted_package/);

  const row = {dataset: {deviceId: h.clientSecurityDevice.deviceId}, focus() { this.focused = true; }};
  const rowClick = () => host.listeners.click({target: {closest(selector) {
    return selector === '[data-security-report-row]' ? row : null;
  }}});
  rowClick();
  assert.equal(dialog.open, true);
  for (const value of [
    'security-device-full-fixture-123456789', 'Xiaomi', '22041216C', 'Android',
    'user-trigger', 'user-linked', 'user-third', 'frida_maps', 'http_proxy_configured',
    'blacklisted_package:com.example.bad', '401', '402', '403',
    '2026-02-01T01:00:00.000Z', '2026-02-02T05:00:00.000Z',
  ]) assert.ok(content.innerHTML.includes(value), 'missing complete detail value: ' + value);
  assert.match(content.innerHTML, /security-status-flagged/);
  assert.match(h.get('clientSecurityReportDialogActions').innerHTML, /data-device-review-action="ban"/);
  assert.match(h.get('clientSecurityReportDialogActions').innerHTML, /data-device-review-action="dismiss"/);
  assert.match(h.get('clientSecurityReportDialogActions').innerHTML, /data-device-review-action="unban"/);

  let prevented = false;
  dialog.listeners.cancel({preventDefault() { prevented = true; }});
  assert.equal(prevented, true);
  assert.equal(dialog.open, false);
  rowClick();
  dialog.listeners.click({target: dialog});
  assert.equal(dialog.open, false);
  rowClick();
  const closeButton = {closest(selector) { return selector === '[data-security-dialog-close]' ? closeButton : null; }};
  dialog.listeners.click({target: closeButton});
  assert.equal(dialog.open, false);
});

test('security anomaly modal updates after individual and device-level reviews', async () => {
  const h = harness({after() {}});
  await h.modules.loadClientSecurityReports(true);
  await new Promise(resolve => setImmediate(resolve));
  const host = h.get('clientSecurityReports');
  const dialog = h.get('clientSecurityReportDialog');
  const deviceId = h.clientSecurityDevice.deviceId;
  host.listeners.click({preventDefault() {}, target: {closest(selector) {
    return selector === '[data-security-open-details]' ? {dataset: {deviceId}} : null;
  }}});
  assert.equal(dialog.open, true);

  const clickDialogAction = (action, reportId) => dialog.listeners.click({
    preventDefault() {},
    target: {closest(selector) {
      if (selector === '[data-device-review-action]' && action !== 'finding') {
        return {dataset: {deviceId, deviceReviewAction: action}};
      }
      if (selector === '[data-client-report-action="dismiss"]' && action === 'finding') {
        return {dataset: {clientReportId: String(reportId)}};
      }
      return null;
    }},
  });
  const settle = async () => {
    for (let i = 0; i < 5; i++) await new Promise(resolve => setImmediate(resolve));
  };

  clickDialogAction('finding', 401);
  await settle();
  assert.deepEqual(h.securityOperations.at(-1), {scope: 'finding', reportId: 401, action: 'dismiss'});
  assert.equal(h.clientSecurityDevice.findings.find(item => item.reportId === 401).status, 'dismissed');
  assert.match(h.get('clientSecurityReportDialogContent').innerHTML, /2026-02-04T00:00:00.000Z/);

  clickDialogAction('dismiss');
  await settle();
  assert.deepEqual(h.securityOperations.at(-1), {scope: 'device', deviceId, action: 'dismiss'});
  assert.equal(h.clientSecurityDevice.findings.every(item => item.status === 'dismissed'), true);
  assert.match(host.innerHTML, /user-trigger/);
  assert.equal(dialog.open, true);

  clickDialogAction('ban');
  await settle();
  assert.deepEqual(h.securityOperations.at(-1), {scope: 'device', deviceId, action: 'ban'});
  assert.equal(h.clientSecurityDevice.blocked, true);
  assert.match(h.get('clientSecurityReportDialogActions').innerHTML, /data-device-review-action="unban"/);

  clickDialogAction('unban');
  await settle();
  assert.deepEqual(h.securityOperations.at(-1), {scope: 'device', deviceId, action: 'unban'});
  assert.equal(h.clientSecurityDevice.blocked, false);
  assert.equal(h.clientSecurityDevice.findings.every(item => item.status === 'dismissed'), true);
  assert.equal(dialog.open, true);
});
