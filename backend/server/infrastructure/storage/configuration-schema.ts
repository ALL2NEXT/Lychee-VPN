export const CONFIGURATION_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS app_display_settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    website_url TEXT NOT NULL DEFAULT '',
    feedback_email TEXT NOT NULL DEFAULT '',
    feedback_url TEXT NOT NULL DEFAULT '',
    github_url TEXT NOT NULL DEFAULT '',
    telegram_url TEXT NOT NULL DEFAULT '',
    updated_at TEXT NOT NULL DEFAULT ''
  )`,
  `CREATE TABLE IF NOT EXISTS app_update_settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    latest_app_version TEXT NOT NULL DEFAULT '',
    resource_mode TEXT NOT NULL DEFAULT 'remote'
      CHECK (resource_mode IN ('remote', 'managed')),
    remote_source_url TEXT NOT NULL DEFAULT '',
    remote_app_version TEXT NOT NULL DEFAULT '',
    cdn_enabled INTEGER NOT NULL DEFAULT 0 CHECK (cdn_enabled IN (0, 1)),
    managed_resource_key TEXT NOT NULL DEFAULT '',
    managed_sha256 TEXT NOT NULL DEFAULT '',
    migration_status TEXT NOT NULL DEFAULT '',
    migration_fallback_url TEXT NOT NULL DEFAULT '',
    migration_legacy_json TEXT NOT NULL DEFAULT '',
    cdn_proxy_sync_key TEXT NOT NULL DEFAULT '',
    cdn_proxy_pending_sync_key TEXT NOT NULL DEFAULT '',
    managed_operation_lock TEXT NOT NULL DEFAULT '',
    managed_operation_expires_at INTEGER NOT NULL DEFAULT 0,
    updated_at TEXT NOT NULL DEFAULT ''
  )`,
  `CREATE TABLE IF NOT EXISTS registration_settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    registration_enabled INTEGER NOT NULL DEFAULT 1 CHECK (registration_enabled IN (0, 1)),
    require_admin_registration_code INTEGER NOT NULL DEFAULT 0 CHECK (require_admin_registration_code IN (0, 1)),
    updated_at TEXT NOT NULL DEFAULT ''
  )`,
  `CREATE TABLE IF NOT EXISTS download_proxy_authorizations (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    enabled INTEGER NOT NULL DEFAULT 0 CHECK (enabled IN (0, 1)),
    latest_app_version TEXT NOT NULL DEFAULT '',
    remote_source_url TEXT NOT NULL DEFAULT '',
    resource_id TEXT NOT NULL DEFAULT '',
    sync_key TEXT NOT NULL DEFAULT '',
    updated_at TEXT NOT NULL DEFAULT ''
  )`,
  "INSERT OR IGNORE INTO app_display_settings (id) VALUES (1)",
  "INSERT OR IGNORE INTO app_update_settings (id) VALUES (1)",
  "INSERT OR IGNORE INTO registration_settings (id) VALUES (1)",
  "INSERT OR IGNORE INTO download_proxy_authorizations (id) VALUES (1)",
];
