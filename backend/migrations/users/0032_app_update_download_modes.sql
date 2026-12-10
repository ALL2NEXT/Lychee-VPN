-- Migrate USERS_DB v41 app update settings to the four-mode configuration.
ALTER TABLE app_update_settings RENAME TO app_update_settings_v41;

CREATE TABLE app_update_settings (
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
);

INSERT INTO app_update_settings (
  id, latest_app_version, download_mode, direct_url, cdn_source_url,
  r2_base_url, local_file_base_url, cdn_proxy_sync_key, updated_at
)
SELECT id, latest_app_version, 'direct_url', app_download_url, '', '', '', '', updated_at
  FROM app_update_settings_v41;

DROP TABLE app_update_settings_v41;

UPDATE app_schema_mb
   SET version = 42, applied_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
 WHERE component = 'users' AND version = 41;
