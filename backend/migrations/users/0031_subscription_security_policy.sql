ALTER TABLE user_devices_mb
  ADD COLUMN last_security_status TEXT NOT NULL DEFAULT 'unknown'
    CHECK (last_security_status IN ('unknown', 'clean', 'flagged'));

ALTER TABLE user_devices_mb
  ADD COLUMN last_security_check_at TEXT;

CREATE TABLE security_policy_settings_mb (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  subscription_security_mode TEXT NOT NULL DEFAULT 'record_only'
    CHECK (subscription_security_mode IN ('record_only', 'require_clean')),
  updated_at TEXT NOT NULL
);

INSERT INTO security_policy_settings_mb (id, subscription_security_mode, updated_at)
VALUES (1, 'record_only', strftime('%Y-%m-%dT%H:%M:%fZ', 'now'));

UPDATE app_schema_mb
   SET version = 41, applied_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
 WHERE component = 'users' AND version = 40;
