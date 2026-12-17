DELETE FROM api_rate_limits_mb
WHERE (bucket_key LIKE 'activity:%' OR bucket_key LIKE 'signal:%')
  AND EXISTS (SELECT 1 FROM app_schema_mb WHERE component='users' AND version=46);
UPDATE app_schema_mb SET version=47, applied_at=strftime('%Y-%m-%dT%H:%M:%fZ','now')
WHERE component='users' AND version=46;
