ALTER TABLE app_update_settings
  ADD COLUMN resource_source TEXT
    CHECK (resource_source IS NULL OR resource_source IN ('remote_url', 'r2', 'local_file'));
ALTER TABLE app_update_settings
  ADD COLUMN distribution_strategy TEXT NOT NULL DEFAULT 'direct'
    CHECK (distribution_strategy IN ('direct', 'cdn_proxy'));
ALTER TABLE app_update_settings ADD COLUMN managed_object_identity TEXT NOT NULL DEFAULT '';

UPDATE app_update_settings
   SET resource_source = CASE
         WHEN resource_mode = 'remote' THEN 'remote_url'
         WHEN resource_mode = 'managed' AND
              json_extract(CASE WHEN json_valid(migration_legacy_json) THEN migration_legacy_json ELSE '{}' END,
                '$.downloadMode') = 'r2' THEN 'r2'
         WHEN resource_mode = 'managed' AND
              json_extract(CASE WHEN json_valid(migration_legacy_json) THEN migration_legacy_json ELSE '{}' END,
                '$.downloadMode') = 'local_file' THEN 'local_file'
         ELSE NULL END,
       distribution_strategy = CASE
         WHEN resource_mode = 'remote' AND cdn_enabled = 1 THEN 'cdn_proxy'
         ELSE 'direct' END,
       migration_status = CASE
         WHEN resource_mode = 'managed' AND NOT (
           COALESCE(json_extract(CASE WHEN json_valid(migration_legacy_json) THEN migration_legacy_json ELSE '{}' END,
             '$.downloadMode'), '') IN ('r2', 'local_file')
         ) THEN 'resource_source_migration_pending'
         ELSE migration_status END;

ALTER TABLE download_proxy_authorizations
  ADD COLUMN resource_source TEXT NOT NULL DEFAULT 'remote_url'
    CHECK (resource_source IN ('remote_url', 'r2', 'local_file'));
ALTER TABLE download_proxy_authorizations ADD COLUMN resource_identity TEXT NOT NULL DEFAULT '';
ALTER TABLE download_proxy_authorizations ADD COLUMN resource_sha256 TEXT NOT NULL DEFAULT '';
ALTER TABLE download_proxy_authorizations ADD COLUMN source_etag TEXT NOT NULL DEFAULT '';
ALTER TABLE download_proxy_authorizations ADD COLUMN source_last_modified TEXT NOT NULL DEFAULT '';
ALTER TABLE download_proxy_authorizations ADD COLUMN source_size INTEGER NOT NULL DEFAULT 0;

UPDATE app_schema_mb
   SET version = 45, applied_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
 WHERE component = 'users' AND version = 44;
