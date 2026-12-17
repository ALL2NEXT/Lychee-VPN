DROP TABLE login_device_challenges_mb;

DROP TABLE user_device_login_limits_mb;

ALTER TABLE app_settings_mb DROP COLUMN enabled;

ALTER TABLE app_settings_mb DROP COLUMN standard_max_devices;

ALTER TABLE app_settings_mb DROP COLUMN vip_max_devices;

ALTER TABLE app_settings_mb DROP COLUMN device_updated_at;

UPDATE user_sessions_mb
SET revoked_at = CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER),
    revoke_reason = 'invalid_session'
WHERE revoked_at IS NULL AND (
  refresh_expires_at <= CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
  OR absolute_expires_at <= CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)
  OR NOT EXISTS (SELECT 1 FROM users_mb u WHERE u.id = user_sessions_mb.user_id AND u.status = 'active')
  OR EXISTS (SELECT 1 FROM device_bans_mb b WHERE b.device_row_id = user_sessions_mb.device_row_id AND b.lifted_at IS NULL)
);

UPDATE user_sessions_mb
SET revoked_at = CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER),
    revoke_reason = 'new_login'
WHERE id IN (
  SELECT id FROM (
    SELECT id, ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY created_at DESC, id DESC) AS position
    FROM user_sessions_mb WHERE revoked_at IS NULL
  ) WHERE position > 1
);

CREATE UNIQUE INDEX idx_user_sessions_one_active_mb
  ON user_sessions_mb(user_id) WHERE revoked_at IS NULL;

CREATE TRIGGER trg_user_sessions_replace_account_mb
  BEFORE INSERT ON user_sessions_mb
  WHEN NEW.revoked_at IS NULL
  BEGIN
    UPDATE user_sessions_mb SET revoked_at = NEW.created_at, revoke_reason = 'new_login'
    WHERE user_id = NEW.user_id AND revoked_at IS NULL;
  END;

UPDATE app_schema_mb SET version=48, applied_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE component='users' AND version=47;
