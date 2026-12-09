-- Migrate USERS_DB v38 to the device/session ownership model used by schema.sql.
-- Existing device creation timestamps become first_seen_at; session and relation rows are preserved.
PRAGMA defer_foreign_keys = ON;

DELETE FROM account_device_ip_stats_mb
WHERE user_uid NOT IN (SELECT uid FROM users_mb)
   OR device_id NOT IN (SELECT device_id FROM user_devices_mb);
DELETE FROM device_account_links_mb
WHERE user_uid NOT IN (SELECT uid FROM users_mb);

DROP TRIGGER IF EXISTS trg_user_sessions_revoke_device_switch_mb;
DROP TRIGGER IF EXISTS trg_user_sessions_revoke_banned_mb;
DROP TRIGGER IF EXISTS trg_user_sessions_revoke_password_mb;
DROP TRIGGER IF EXISTS trg_user_sessions_revoke_device_ban_mb;
DROP TRIGGER IF EXISTS trg_user_sessions_revoke_device_reban_mb;
DROP TRIGGER IF EXISTS trg_user_sessions_record_refresh_mb;
DROP TRIGGER IF EXISTS trg_user_sessions_replace_device_mb;

DROP INDEX IF EXISTS idx_user_devices_mb_user_seen;
DROP INDEX IF EXISTS idx_device_account_links_mb_user;
DROP INDEX IF EXISTS idx_device_account_links_last_bound;
DROP INDEX IF EXISTS idx_device_bans_mb_active;
DROP INDEX IF EXISTS idx_account_device_ip_stats_ip;
DROP INDEX IF EXISTS idx_account_device_ip_stats_device;
DROP INDEX IF EXISTS idx_account_device_ip_stats_user;
DROP INDEX IF EXISTS idx_user_sessions_mb_user_active;
DROP INDEX IF EXISTS idx_user_sessions_mb_device_active;
DROP INDEX IF EXISTS idx_user_sessions_mb_expiry;
DROP INDEX IF EXISTS idx_user_sessions_mb_refresh_expiry;

ALTER TABLE user_devices_mb RENAME TO user_devices_mb_v38;
CREATE TABLE user_devices_mb (
  id INTEGER PRIMARY KEY,
  device_id TEXT NOT NULL UNIQUE,
  brand TEXT NOT NULL DEFAULT '',
  model TEXT NOT NULL DEFAULT '',
  android_version TEXT NOT NULL DEFAULT '',
  android_sdk INTEGER NOT NULL DEFAULT 0 CHECK (android_sdk BETWEEN 0 AND 1000),
  app_version TEXT NOT NULL DEFAULT '',
  first_seen_at TEXT NOT NULL,
  last_seen_at TEXT NOT NULL
);
INSERT INTO user_devices_mb (
  id, device_id, brand, model, android_version, android_sdk, app_version, first_seen_at, last_seen_at
)
SELECT id, device_id, brand, model, android_version, android_sdk, app_version, created_at, last_seen_at
FROM user_devices_mb_v38;

ALTER TABLE device_account_links_mb RENAME TO device_account_links_mb_v38;
CREATE TABLE device_account_links_mb (
  id INTEGER PRIMARY KEY,
  device_row_id INTEGER NOT NULL,
  user_id INTEGER,
  user_uid TEXT NOT NULL,
  first_bound_at TEXT NOT NULL,
  last_bound_at TEXT NOT NULL,
  UNIQUE (device_row_id, user_uid),
  FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
);
INSERT INTO device_account_links_mb (id, device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
SELECT l.id, l.device_row_id, u.id, l.user_uid, l.first_bound_at, l.last_bound_at
FROM device_account_links_mb_v38 l
JOIN users_mb u ON u.uid = l.user_uid
JOIN user_devices_mb d ON d.id = l.device_row_id;
DROP TABLE device_account_links_mb_v38;

ALTER TABLE device_bans_mb RENAME TO device_bans_mb_v38;
CREATE TABLE device_bans_mb (
  device_row_id INTEGER NOT NULL,
  source_uid TEXT NOT NULL,
  reason TEXT NOT NULL,
  banned_at TEXT NOT NULL,
  lifted_at TEXT,
  PRIMARY KEY (device_row_id, source_uid, reason),
  FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE
);
INSERT INTO device_bans_mb SELECT * FROM device_bans_mb_v38;
DROP TABLE device_bans_mb_v38;

ALTER TABLE account_device_ip_stats_mb RENAME TO account_device_ip_stats_mb_v38;
CREATE TABLE account_device_ip_stats_mb (
  user_uid TEXT NOT NULL,
  device_id TEXT NOT NULL,
  ip TEXT NOT NULL,
  request_count INTEGER NOT NULL DEFAULT 0 CHECK (request_count >= 0),
  subscription_count INTEGER NOT NULL DEFAULT 0 CHECK (subscription_count >= 0),
  login_count INTEGER NOT NULL DEFAULT 0 CHECK (login_count >= 0),
  first_seen_at TEXT NOT NULL,
  last_seen_at TEXT NOT NULL,
  PRIMARY KEY (user_uid, device_id, ip),
  FOREIGN KEY (user_uid) REFERENCES users_mb(uid) ON DELETE CASCADE,
  FOREIGN KEY (device_id) REFERENCES user_devices_mb(device_id) ON DELETE CASCADE
);
INSERT INTO account_device_ip_stats_mb
SELECT s.user_uid, s.device_id, s.ip, s.request_count, s.subscription_count,
  s.login_count, s.first_seen_at, s.last_seen_at
FROM account_device_ip_stats_mb_v38 s
JOIN users_mb u ON u.uid = s.user_uid
JOIN user_devices_mb d ON d.device_id = s.device_id;
DROP TABLE account_device_ip_stats_mb_v38;

ALTER TABLE user_session_refresh_history_mb RENAME TO user_session_refresh_history_mb_v38;
ALTER TABLE user_sessions_mb RENAME TO user_sessions_mb_v38;
CREATE TABLE user_sessions_mb (
  id TEXT PRIMARY KEY,
  user_id INTEGER NOT NULL,
  device_row_id INTEGER NOT NULL,
  access_token_hash TEXT NOT NULL UNIQUE,
  refresh_token_hash TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL,
  access_expires_at TEXT NOT NULL,
  refresh_expires_at TEXT NOT NULL,
  absolute_expires_at TEXT NOT NULL,
  last_used_at TEXT NOT NULL,
  revoked_at TEXT,
  revoke_reason TEXT NOT NULL DEFAULT '',
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE,
  FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE
);
INSERT INTO user_sessions_mb SELECT * FROM user_sessions_mb_v38;
CREATE TABLE user_session_refresh_history_mb (
  session_id TEXT NOT NULL,
  token_hash TEXT NOT NULL UNIQUE,
  used_at TEXT NOT NULL,
  PRIMARY KEY (session_id, token_hash),
  FOREIGN KEY (session_id) REFERENCES user_sessions_mb(id) ON DELETE CASCADE
);
INSERT INTO user_session_refresh_history_mb SELECT * FROM user_session_refresh_history_mb_v38;
DROP TABLE user_session_refresh_history_mb_v38;
DROP TABLE user_sessions_mb_v38;
DROP TABLE user_devices_mb_v38;

CREATE INDEX IF NOT EXISTS idx_device_account_links_mb_user
ON device_account_links_mb(user_id, device_row_id)
WHERE user_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_device_account_links_last_bound
ON device_account_links_mb(last_bound_at DESC, device_row_id DESC);
CREATE INDEX IF NOT EXISTS idx_device_bans_mb_active
ON device_bans_mb(device_row_id)
WHERE lifted_at IS NULL;
CREATE INDEX idx_account_device_ip_stats_ip
ON account_device_ip_stats_mb(ip, last_seen_at DESC);
CREATE INDEX idx_account_device_ip_stats_device
ON account_device_ip_stats_mb(device_id, last_seen_at DESC);
CREATE INDEX idx_account_device_ip_stats_user
ON account_device_ip_stats_mb(user_uid, last_seen_at DESC);
CREATE INDEX idx_user_sessions_mb_user_active
ON user_sessions_mb(user_id, revoked_at, absolute_expires_at);
CREATE INDEX idx_user_sessions_mb_device_active
ON user_sessions_mb(device_row_id, revoked_at, absolute_expires_at);
CREATE INDEX idx_user_sessions_mb_expiry
ON user_sessions_mb(absolute_expires_at, revoked_at);
CREATE INDEX idx_user_sessions_mb_refresh_expiry
ON user_sessions_mb(refresh_expires_at);

CREATE TRIGGER trg_user_sessions_revoke_banned_mb
AFTER UPDATE OF status ON users_mb WHEN NEW.status = 'banned'
BEGIN
  UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    revoke_reason = CASE WHEN revoked_at IS NULL THEN 'account_banned' ELSE revoke_reason END
  WHERE user_id = NEW.id AND revoked_at IS NULL;
END;
CREATE TRIGGER trg_user_sessions_revoke_password_mb
AFTER UPDATE OF password_hash ON users_mb WHEN NEW.password_hash <> OLD.password_hash
BEGIN
  UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    revoke_reason = CASE WHEN revoked_at IS NULL THEN 'password_changed' ELSE revoke_reason END
  WHERE user_id = NEW.id AND revoked_at IS NULL;
END;
CREATE TRIGGER trg_user_sessions_revoke_device_ban_mb
AFTER INSERT ON device_bans_mb WHEN NEW.lifted_at IS NULL
BEGIN
  UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    revoke_reason = CASE WHEN revoked_at IS NULL THEN 'device_banned' ELSE revoke_reason END
  WHERE device_row_id = NEW.device_row_id AND revoked_at IS NULL;
END;
CREATE TRIGGER trg_user_sessions_revoke_device_reban_mb
AFTER UPDATE OF lifted_at ON device_bans_mb
WHEN NEW.lifted_at IS NULL AND OLD.lifted_at IS NOT NULL
BEGIN
  UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    revoke_reason = CASE WHEN revoked_at IS NULL THEN 'device_banned' ELSE revoke_reason END
  WHERE device_row_id = NEW.device_row_id AND revoked_at IS NULL;
END;
CREATE TRIGGER trg_user_sessions_record_refresh_mb
AFTER UPDATE OF refresh_token_hash ON user_sessions_mb
WHEN NEW.refresh_token_hash <> OLD.refresh_token_hash
BEGIN
  INSERT INTO user_session_refresh_history_mb (session_id, token_hash, used_at)
  VALUES (OLD.id, OLD.refresh_token_hash, NEW.last_used_at);
END;
CREATE TRIGGER trg_user_sessions_replace_device_mb
AFTER INSERT ON user_sessions_mb
BEGIN
  UPDATE user_sessions_mb SET revoked_at = NEW.created_at, revoke_reason = 'new_login'
  WHERE device_row_id = NEW.device_row_id AND id <> NEW.id AND revoked_at IS NULL;
END;

UPDATE app_schema_mb
SET version = 39, applied_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE component = 'users' AND version = 38;
