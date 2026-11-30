import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import vm from 'node:vm';
import test from 'node:test';

const readScript = path => readFileSync(new URL('../src/admin-ui/' + path, import.meta.url), 'utf8');
const scripts = [
  readScript('pages/users/user-management.client.js'),
  readScript('pages/settings/settings-drafts.client.js'),
  [
    'pages/subscriptions/subscriptions.client.js',
    'pages/settings/fill-state.client.js',
    'pages/subscriptions/read-subscriptions.client.js',
    'pages/settings/form.client.js',
    'pages/registration-codes/registration-codes.client.js',
    'pages/vip-codes/vip-codes.client.js',
    'pages/registration-codes/issue-registration-codes.client.js',
    'pages/settings/settings.client.js',
  ].map(readScript).join(''),
];
const settingsSections = ['subscriptions', 'about-page', 'update-management', 'registration-control'];

// Small DOM/API adapters keep these tests focused on browser-script behavior,
// without accessing a real Worker or substituting the save/filter functions.
function element() {
  const classes = new Set();
  return {
    value: '', checked: false, disabled: false, textContent: '', innerHTML: '',
    children: [], dataset: {}, listeners: {}, open: false,
    classList: { toggle(name, enabled) { if (enabled) classes.add(name); else classes.delete(name); } },
    querySelector() { return null; }, querySelectorAll() { return []; },
    addEventListener(type, handler) { this.listeners[type] = handler; },
    setAttribute() {}, focus() {},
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
  const calls = [];
  const messages = [];
  const windowEvents = new Map();
  const documentEvents = new Map();
  const serverUsers = [{uid: 'a', nickname: 'Alice', accountType: 'formal', email: 'alice@example.test'}, {uid: 'b', nickname: 'Bob', accountType: 'banned', email: 'bob@example.test'}];
  const filterState = {enabled: false, status: 'active'};
  let requestHandler = async (url, options) => {
    if (url.endsWith('/state')) return {state: JSON.parse(options.body)};
    if (url.endsWith('/security/accounts')) return {accounts: []};
    if (url.endsWith('/users')) return {users: serverUsers};
    if (url.endsWith('/users/batch') && options.method === 'DELETE') {
      const { uids } = JSON.parse(options.body);
      for (let i = serverUsers.length - 1; i >= 0; i--) if (uids.includes(serverUsers[i].uid)) serverUsers.splice(i, 1);
      return {changed: uids.length};
    }
    return {ok: true};
  };
  const context = vm.createContext({
    el: get, value: id => get(id).value.trim(),
    setValue: (id, value) => { get(id).value = String(value ?? ''); },
    checked: (id, value) => { get(id).checked = Boolean(value); },
    esc: value => String(value ?? '').replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('"', '&quot;'),
    headers: () => ({}), ADMIN_API_BASE: '/local-admin/api', adminToken: 'test',
    currentState: {subscriptionGroups: [], settings: {}},
    parseResponseJson: JSON.parse, adminErrorMessage: (error, fallback) => error || fallback,
    formatMegabytes: value => (value || 0) + ' MB',
    show: (message, error) => messages.push({message, error: Boolean(error)}), confirm: () => true,
    URL, setTimeout, clearTimeout,
    document: {
      getElementById: get,
      querySelector(selector) {
        if (selector === '[data-admin-user-filter-toggle="status"]') return {checked: filterState.enabled};
        return panels.get(selector.match(/^\[data-panel="(.+)"\]$/)?.[1]) || null;
      },
      querySelectorAll(selector) {
        if (selector === '[data-settings-discard]') return [...panels.values()].map(panel => panel.querySelector(selector));
        if (selector === '[data-admin-user-filter="status"]:checked') return [{value: filterState.status}];
        return [];
      },
      addEventListener(type, handler) { documentEvents.set(type, handler); },
    },
    window: {location: {origin: 'https://worker.test'}, addEventListener(type, handler) { windowEvents.set(type, handler); }},
    initializeGrowthRange() {}, initializeActivityRange() {}, initializeTrafficRange() {},
    fetch: async (url, options = {}) => {
      calls.push({url, ...options});
      const data = await requestHandler(url, options);
      const ok = data.ok !== false;
      return {ok, status: ok ? 200 : 400, text: async () => JSON.stringify(data), json: async () => data};
    },
  });
  scripts.forEach((script, index) => {
    const source = index === 2 ? script.replace('initializeSubscriptionManager();', '') : script;
    vm.runInContext(source, context);
  });
  vm.runInContext('fillState(currentState)', context);
  t.after(() => vm.runInContext('resetSettingsDrafts()', context));
  context.fixtureUsers = serverUsers;
  vm.runInContext('adminUserData = {users: fixtureUsers, securityAccounts: []}', context);
  return {
    get, panels, calls, messages, windowEvents, documentEvents, context, filterState,
    run: code => vm.runInContext(code, context),
  };
}

test('注册状态筛选已移除，封禁状态筛选仍可用', t => {
  const h = harness(t);
  const pages = new URL('../src/admin-ui/pages/', import.meta.url);
  const panels = readdirSync(pages, { recursive: true })
    .filter(path => path.endsWith('.html'))
    .map(path => readFileSync(new URL(path.replaceAll('\\', '/'), pages), 'utf8'));
  const document = readFileSync(new URL('../src/admin-ui/layout/document.html', import.meta.url), 'utf8');
  const html = document.replace('<!-- __ADMIN_PANELS__ -->', () => panels.join(''));
  assert.equal(html.includes('data-admin-user-filter-toggle="type"'), false);
  assert.equal(scripts[2].includes('data-field="allowedAccountTypes"'), false);
  h.filterState.enabled = true;
  h.filterState.status = 'banned';
  assert.equal(h.run('adminUserList().map(user => user.uid).join()'), 'b');
  h.filterState.status = 'active';
  assert.equal(h.run('adminUserList().map(user => user.uid).join()'), 'a');
});

test('保存关于页时保留未提交的更新管理草稿', async t => {
  const h = harness(t);
  assert.equal(h.run('SETTINGS_SECTIONS.join(",")'), settingsSections.join(','));
  assert.equal(h.run('SETTINGS_SECTIONS.includes("notice") || SETTINGS_SECTIONS.includes("app-update")'), false);
  h.get('websiteUrl').value = 'https://example.test';
  h.get('latestAppVersion').value = '2.0.0';
  h.get('appDownloadUrl').value = 'https://example.test/app.apk';
  h.run('markSettingsDirty("about-page"); markSettingsDirty("update-management")');
  assert.equal(await h.run('pushSection("about-page")'), true);
  const request = h.calls.find(call => call.method === 'PUT');
  const payload = JSON.parse(request.body);
  assert.equal(payload.settings.websiteUrl, 'https://example.test');
  assert.equal(Object.hasOwn(payload.settings, 'latestAppVersion'), false);
  assert.equal(Object.hasOwn(payload.settings, 'appDownloadUrl'), false);
  assert.equal(Object.hasOwn(payload, 'notice'), false);
  assert.equal(Object.hasOwn(payload, 'appUpdate'), false);
  assert.equal(h.get('latestAppVersion').value, '2.0.0');
  assert.equal(h.run('settingsDirtySections.has("update-management")'), true);
});


test('离开提示只检查未保存的设置', t => {
  const h = harness(t);
  let prevented = false;
  const event = {preventDefault() { prevented = true; }};
  const beforeUnload = h.windowEvents.get('beforeunload');
  beforeUnload(event);
  assert.equal(prevented, false);
  h.run('markSettingsDirty("about-page")');
  beforeUnload(event);
  assert.equal(prevented, true);
  h.run('resetAdminUsers(); resetSettingsDrafts()');
  assert.equal(h.run('hasUnsavedAdminChanges()'), false);
});
