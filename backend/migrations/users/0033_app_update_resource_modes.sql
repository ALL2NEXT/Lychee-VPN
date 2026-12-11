-- Preserve legacy release data while migrating the four download modes to
-- remote and managed resources. Managed releases keep their existing public
-- URL until an administrator verifies a local object and explicitly republishes.
ALTER TABLE app_update_settings RENAME TO app_update_settings_v42;

CREATE TABLE app_update_settings (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  latest_app_version TEXT NOT NULL DEFAULT '',
  resource_mode TEXT NOT NULL DEFAULT 'remote' CHECK (resource_mode IN ('remote', 'managed')),
  remote_source_url TEXT NOT NULL DEFAULT '',
  cdn_enabled INTEGER NOT NULL DEFAULT 0 CHECK (cdn_enabled IN (0, 1)),
  managed_resource_key TEXT NOT NULL DEFAULT '',
  managed_sha256 TEXT NOT NULL DEFAULT '',
  migration_status TEXT NOT NULL DEFAULT '',
  migration_fallback_url TEXT NOT NULL DEFAULT '',
  migration_legacy_json TEXT NOT NULL DEFAULT '',
  cdn_proxy_sync_key TEXT NOT NULL DEFAULT '',
  managed_operation_lock TEXT NOT NULL DEFAULT '',
  managed_operation_expires_at INTEGER NOT NULL DEFAULT 0,
  updated_at TEXT NOT NULL DEFAULT ''
);

INSERT INTO app_update_settings (
  id, latest_app_version, resource_mode, remote_source_url, cdn_enabled,
  managed_resource_key, managed_sha256, migration_status, migration_fallback_url,
  migration_legacy_json, cdn_proxy_sync_key, managed_operation_lock,
  managed_operation_expires_at, updated_at
)
SELECT id, latest_app_version,
  CASE WHEN download_mode IN ('direct_url', 'cdn_proxy_url') THEN 'remote' ELSE 'managed' END,
  CASE download_mode WHEN 'direct_url' THEN direct_url WHEN 'cdn_proxy_url' THEN cdn_source_url ELSE '' END,
  CASE WHEN download_mode = 'cdn_proxy_url' THEN 1 ELSE 0 END,
  CASE WHEN download_mode IN ('r2', 'local_file') AND latest_app_version <> ''
    THEN 'v' || latest_app_version ELSE '' END,
  '',
  CASE
    WHEN download_mode IN ('direct_url', 'cdn_proxy_url')
      AND direct_url <> '' AND cdn_source_url <> '' AND direct_url <> cdn_source_url
      THEN 'remote_source_conflict'
    WHEN download_mode IN ('r2', 'local_file') AND latest_app_version <> ''
      THEN 'managed_migration_pending'
    ELSE '' END,
  CASE download_mode
    WHEN 'r2' THEN RTRIM(r2_base_url, '/')
    WHEN 'local_file' THEN RTRIM(local_file_base_url, '/')
    ELSE '' END,
  CASE
    WHEN (direct_url <> '' AND cdn_source_url <> '' AND direct_url <> cdn_source_url)
      OR download_mode IN ('r2', 'local_file')
      THEN json_object('downloadMode', download_mode, 'directUrl', direct_url,
        'cdnSourceUrl', cdn_source_url, 'r2BaseUrl', r2_base_url,
        'localFileBaseUrl', local_file_base_url)
    ELSE '' END,
  '', '', 0, updated_at
FROM app_update_settings_v42;

DROP TABLE app_update_settings_v42;

CREATE TABLE IF NOT EXISTS download_proxy_authorizations (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  enabled INTEGER NOT NULL DEFAULT 0 CHECK (enabled IN (0, 1)),
  latest_app_version TEXT NOT NULL DEFAULT '',
  remote_source_url TEXT NOT NULL DEFAULT '',
  resource_id TEXT NOT NULL DEFAULT '',
  sync_key TEXT NOT NULL DEFAULT '',
  updated_at TEXT NOT NULL DEFAULT ''
);

INSERT OR IGNORE INTO download_proxy_authorizations (id) VALUES (1);

UPDATE app_schema_mb
   SET version = 43, applied_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
 WHERE component = 'users' AND version = 42;
