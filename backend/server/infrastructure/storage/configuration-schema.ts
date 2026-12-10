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
    download_mode TEXT NOT NULL DEFAULT 'direct_url'
      CHECK (download_mode IN ('direct_url', 'cdn_proxy_url', 'r2', 'local_file')),
    direct_url TEXT NOT NULL DEFAULT '',
    cdn_source_url TEXT NOT NULL DEFAULT '',
    r2_base_url TEXT NOT NULL DEFAULT '',
    local_file_base_url TEXT NOT NULL DEFAULT '',
    cdn_proxy_sync_key TEXT NOT NULL DEFAULT '',
    updated_at TEXT NOT NULL DEFAULT ''
  )`,
  `CREATE TABLE IF NOT EXISTS registration_settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    registration_enabled INTEGER NOT NULL DEFAULT 1 CHECK (registration_enabled IN (0, 1)),
    require_admin_registration_code INTEGER NOT NULL DEFAULT 0 CHECK (require_admin_registration_code IN (0, 1)),
    updated_at TEXT NOT NULL DEFAULT ''
  )`,
  "INSERT OR IGNORE INTO app_display_settings (id) VALUES (1)",
  "INSERT OR IGNORE INTO app_update_settings (id) VALUES (1)",
  "INSERT OR IGNORE INTO registration_settings (id) VALUES (1)",
];
