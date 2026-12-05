const STORAGE_KEY_MAP = {
  panelAutoRefresh: {
    current: 'lychee.admin.panel-auto-refresh.v1',
    legacy: 'chimera.admin.panel-auto-refresh.v1',
  },
  settingsAutoSave: {
    current: 'lychee.admin.settingsAutoSave',
    legacy: 'chimera.admin.settingsAutoSave',
  },
  userColumnVisibility: {
    current: 'lychee.admin-user-table-column-visibility.v1',
    legacy: 'chimera.admin-user-table-column-visibility.v1',
  },
};

/** 读取新浏览器键；首次读取时复制旧值，迁移失败时继续返回旧值并等待下次重试。 */
export function readBrandedLocalStorage(name) {
  const keys = STORAGE_KEY_MAP[name];
  if (!keys) return null;
  try {
    const current = window.localStorage.getItem(keys.current);
    if (current !== null) return current;
    const migrationKey = `lychee.admin.brand-migration.v1.${name}`;
    if (window.localStorage.getItem(migrationKey) === '1') return null;
    const legacy = window.localStorage.getItem(keys.legacy);
    if (legacy !== null) {
      try {
        window.localStorage.setItem(keys.current, legacy);
        if (window.localStorage.getItem(keys.current) === legacy) {
          window.localStorage.setItem(migrationKey, '1');
        }
      } catch (_) { /* 下次读取重试 */ }
    } else {
      try { window.localStorage.setItem(migrationKey, '1'); } catch (_) { /* 下次读取重试 */ }
    }
    return legacy;
  } catch (_) {
    return null;
  }
}

/** 新设置只写入 Lychee 键，保留旧值作为回滚恢复来源。 */
export function writeBrandedLocalStorage(name, value) {
  const keys = STORAGE_KEY_MAP[name];
  if (!keys) return;
  try {
    window.localStorage.setItem(keys.current, value);
    window.localStorage.setItem(`lychee.admin.brand-migration.v1.${name}`, '1');
  } catch (_) { /* 浏览器存储不可用时保持页面可用 */ }
}
