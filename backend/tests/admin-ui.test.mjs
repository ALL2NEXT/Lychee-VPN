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
      export { initializeSettingsDrafts, fillState, clearSavedSettings, hasUnsavedAdminChanges } from "./admin-ui/app/settings.client.js";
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
  const windowEvents = new Map();
  const documentEvents = new Map();
  const timers = new Map();
  let timerId = 0;
  const serverUsers = [{uid: 'a', nickname: 'Alice', accountType: 'formal', email: 'alice@example.test'}, {uid: 'b', nickname: 'Bob', accountType: 'banned', email: 'bob@example.test'}];
  const filterState = {enabled: false, status: 'active'};
  async function requestHandler(url, options) {
    if (url.endsWith('/state')) return {state: JSON.parse(options.body)};
    if (url.endsWith('/security/accounts')) return {accounts: []};
    if (url.endsWith('/users')) return {users: serverUsers};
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
    setTimeout(callback) { timers.set(++timerId, callback); return timerId; },
    clearTimeout(id) { timers.delete(id); },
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
      addEventListener(type, handler) {
        const listeners = documentEvents.get(type) || [];
        listeners.push(handler);
        documentEvents.set(type, listeners);
      },
    },
    window: {location: {origin: 'https://worker.test'}, addEventListener(type, handler) { windowEvents.set(type, handler); }},
    fetch: async (url, options = {}) => {
      calls.push({url, ...options});
      const data = await requestHandler(url, options);
      const ok = data.ok !== false;
      return {ok, status: ok ? 200 : 400, text: async () => JSON.stringify(data), json: async () => data};
    },
  });
  vm.runInContext(testBundle.text.replaceAll('__ADMIN_BASE_PATH__', '/local-admin'), context);
  const modules = context.modules;
  modules.initializeAdminUsers();
  modules.initializeSettingsDrafts();
  modules.fillState({subscriptionGroups: [], settings: {}});
  t.after(() => modules.clearSavedSettings());
  return {
    get, panels, calls, windowEvents, modules, filterState,
    changeUserFilter() {
      const control = { getAttribute: () => 'render' };
      dispatch('change', { closest: selector => selector === '[data-account-action]' ? control : null });
    },
    edit(section) {
      dispatch('input', {
        closest: selector => selector === '.tab-panel[data-panel]' ? panels.get(section) || {dataset: {panel: section}} : null,
      });
    },
    async runNextSave() {
      const [id, callback] = timers.entries().next().value;
      timers.delete(id);
      callback();
      await new Promise(resolve => setImmediate(resolve));
    },
  };
}

test('注册状态筛选已移除，封禁状态筛选仍可用', async t => {
  const h = harness(t);
  const pages = new URL('../admin-ui/modules/', import.meta.url);
  const panels = readdirSync(pages, { recursive: true })
    .filter(path => path.endsWith('.html'))
    .map(path => readFileSync(new URL(path.replaceAll('\\', '/'), pages), 'utf8'));
  const document = readFileSync(new URL('../admin-ui/layout/document.html', import.meta.url), 'utf8');
  const html = document.replace('<!-- __ADMIN_PANELS__ -->', () => panels.join(''));
  assert.equal(html.includes('data-admin-user-filter-toggle="type"'), false);
  const subscriptions = readFileSync(new URL('subscription/subscriptions.client.js', pages), 'utf8');
  assert.equal(subscriptions.includes('data-field="allowedAccountTypes"'), false);
  assert.equal(await h.modules.loadAdminUsers(), true);
  h.filterState.enabled = true;
  h.filterState.status = 'banned';
  h.changeUserFilter();
  assert.match(h.get('userAdminTable').innerHTML, /data-admin-user-row="b"/);
  assert.doesNotMatch(h.get('userAdminTable').innerHTML, /data-admin-user-row="a"/);
  h.filterState.status = 'active';
  h.changeUserFilter();
  assert.match(h.get('userAdminTable').innerHTML, /data-admin-user-row="a"/);
  assert.doesNotMatch(h.get('userAdminTable').innerHTML, /data-admin-user-row="b"/);
});

test('保存关于页时保留未提交的更新管理草稿', async t => {
  const h = harness(t);
  for (const panel of h.panels.values()) assert.equal(panel.dataset.settingsDirty, 'false');
  h.get('websiteUrl').value = 'https://example.test';
  h.get('latestAppVersion').value = '2.0.0';
  h.get('appDownloadUrl').value = 'https://example.test/app.apk';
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
