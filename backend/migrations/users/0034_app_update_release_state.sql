ALTER TABLE app_update_settings ADD COLUMN remote_app_version TEXT NOT NULL DEFAULT '';
ALTER TABLE app_update_settings ADD COLUMN cdn_proxy_pending_sync_key TEXT NOT NULL DEFAULT '';
UPDATE app_update_settings SET remote_app_version = latest_app_version WHERE resource_mode = 'remote';

UPDATE app_schema_mb SET version = 44, applied_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
 WHERE component = 'users' AND version = 43;
