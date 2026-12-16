CREATE TABLE ip_addresses_mb (
 id INTEGER PRIMARY KEY, ip TEXT NOT NULL UNIQUE, ip_type INTEGER NOT NULL CHECK(ip_type IN (4,6)),
 first_seen_at INTEGER NOT NULL, last_seen_at INTEGER NOT NULL
);
CREATE TABLE account_device_ip_relations_mb (
 user_id INTEGER NOT NULL REFERENCES users_mb(id) ON DELETE CASCADE,
 device_id INTEGER NOT NULL REFERENCES user_devices_mb(id) ON DELETE CASCADE,
 ip_id INTEGER NOT NULL REFERENCES ip_addresses_mb(id),
 first_seen_at INTEGER NOT NULL, last_seen_at INTEGER NOT NULL,
 request_count INTEGER NOT NULL, login_count INTEGER NOT NULL, subscription_count INTEGER NOT NULL,
 PRIMARY KEY(user_id,device_id,ip_id)
) WITHOUT ROWID;
CREATE INDEX relations_device_ip ON account_device_ip_relations_mb(device_id,ip_id,user_id);
CREATE INDEX relations_ip_user ON account_device_ip_relations_mb(ip_id,user_id,device_id);
CREATE INDEX relations_expiry ON account_device_ip_relations_mb(last_seen_at);
CREATE VIEW relation_details AS
 SELECT u.uid user_uid,d.device_id,a.ip,
 strftime('%Y-%m-%dT%H:%M:%fZ',r.first_seen_at/1000.0,'unixepoch') first_seen_at,
 strftime('%Y-%m-%dT%H:%M:%fZ',r.last_seen_at/1000.0,'unixepoch') last_seen_at,
 r.request_count,r.login_count,r.subscription_count
 FROM account_device_ip_relations_mb r JOIN users_mb u ON u.id=r.user_id
 JOIN user_devices_mb d ON d.id=r.device_id JOIN ip_addresses_mb a ON a.id=r.ip_id;
CREATE VIEW device_history AS
 SELECT r.device_id device_row_id,r.user_id,u.uid user_uid,
 strftime('%Y-%m-%dT%H:%M:%fZ',MIN(r.first_seen_at)/1000.0,'unixepoch') first_bound_at,
 strftime('%Y-%m-%dT%H:%M:%fZ',MAX(r.last_seen_at)/1000.0,'unixepoch') last_bound_at
 FROM account_device_ip_relations_mb r JOIN users_mb u ON u.id=r.user_id GROUP BY r.user_id,r.device_id;
CREATE TABLE app_settings_mb (
  id INTEGER PRIMARY KEY CHECK(id=1),
    website_url TEXT NOT NULL DEFAULT '',
    feedback_email TEXT NOT NULL DEFAULT '',
    feedback_url TEXT NOT NULL DEFAULT '',
    github_url TEXT NOT NULL DEFAULT '',
    telegram_url TEXT NOT NULL DEFAULT '',
    display_updated_at INTEGER NOT NULL DEFAULT 0,
    registration_enabled INTEGER NOT NULL DEFAULT 1 CHECK (registration_enabled IN (0, 1)),
    require_admin_registration_code INTEGER NOT NULL DEFAULT 0 CHECK (require_admin_registration_code IN (0, 1)),
    registration_updated_at INTEGER NOT NULL DEFAULT 0,
    enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    standard_max_devices INTEGER NOT NULL DEFAULT 3 CHECK (standard_max_devices BETWEEN 1 AND 1000),
    vip_max_devices INTEGER NOT NULL DEFAULT 5 CHECK (vip_max_devices BETWEEN 1 AND 1000),
    device_updated_at INTEGER NOT NULL DEFAULT 0,
  subscription_security_mode TEXT NOT NULL DEFAULT 'record_only'
    CHECK (subscription_security_mode IN ('record_only', 'require_clean')),
  security_updated_at INTEGER NOT NULL DEFAULT 0
);
INSERT INTO app_settings_mb SELECT 1,app_display_settings.website_url,app_display_settings.feedback_email,app_display_settings.feedback_url,app_display_settings.github_url,app_display_settings.telegram_url,COALESCE(CAST(ROUND((julianday(app_display_settings.updated_at)-2440587.5)*86400000) AS INTEGER),0),registration_settings.registration_enabled,registration_settings.require_admin_registration_code,COALESCE(CAST(ROUND((julianday(registration_settings.updated_at)-2440587.5)*86400000) AS INTEGER),0),device_login_policy_mb.enabled,device_login_policy_mb.standard_max_devices,device_login_policy_mb.vip_max_devices,COALESCE(CAST(ROUND((julianday(device_login_policy_mb.updated_at)-2440587.5)*86400000) AS INTEGER),0),security_policy_settings_mb.subscription_security_mode,COALESCE(CAST(ROUND((julianday(security_policy_settings_mb.updated_at)-2440587.5)*86400000) AS INTEGER),0) FROM app_display_settings CROSS JOIN registration_settings CROSS JOIN device_login_policy_mb CROSS JOIN security_policy_settings_mb;
DROP TABLE app_display_settings;
DROP TABLE registration_settings;
DROP TABLE device_login_policy_mb;
DROP TABLE security_policy_settings_mb;
CREATE TABLE migration_time_guard(ok INTEGER CHECK(ok=1));
INSERT INTO migration_time_guard SELECT NOT EXISTS(
  SELECT 1 FROM user_sessions_mb WHERE revoked_at IS NOT NULL AND julianday(revoked_at) IS NULL
  UNION ALL SELECT 1 FROM login_device_challenges_mb WHERE used_at IS NOT NULL
    AND julianday(substr(used_at,1,instr(used_at||'|','|')-1)) IS NULL
  UNION ALL SELECT 1 FROM users_mb WHERE vip_expires_at IS NOT NULL AND julianday(vip_expires_at) IS NULL
);
DROP TABLE migration_time_guard;
CREATE TABLE migration_unlocated_v45 AS SELECT l.* FROM device_account_links_mb l
 WHERE NOT EXISTS (SELECT 1 FROM account_device_ip_stats_mb s JOIN user_devices_mb d ON d.device_id=s.device_id
 WHERE d.id=l.device_row_id AND s.user_uid=l.user_uid);
CREATE TABLE migration_findings_v45 AS SELECT id,user_uid FROM client_security_reports_mb WHERE user_uid IS NOT NULL;
CREATE TABLE migration_reports AS SELECT * FROM client_security_reports_mb;
DROP TABLE client_security_reports_mb;
CREATE TABLE client_security_reports_mb (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  device_id TEXT NOT NULL,
  finding_code TEXT NOT NULL CHECK (length(finding_code) BETWEEN 1 AND 200),
  first_reported_at INTEGER NOT NULL,
  last_reported_at INTEGER NOT NULL,
  report_count INTEGER NOT NULL DEFAULT 1 CHECK (report_count > 0),
  status TEXT NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending', 'dismissed', 'banned')),
  reviewed_at INTEGER,
  UNIQUE (device_id, finding_code)
);

CREATE INDEX idx_client_security_reports_pending_mb
ON client_security_reports_mb(status, last_reported_at DESC, id DESC);

CREATE INDEX idx_client_security_reports_device_status_mb
ON client_security_reports_mb(device_id, status, last_reported_at DESC, id DESC);

CREATE INDEX idx_client_security_reports_finding_device_mb
ON client_security_reports_mb(finding_code, device_id);

INSERT INTO client_security_reports_mb SELECT id,device_id,finding_code,CAST(ROUND((julianday(first_reported_at)-2440587.5)*86400000) AS INTEGER),CAST(ROUND((julianday(last_reported_at)-2440587.5)*86400000) AS INTEGER),report_count,status,CAST(ROUND((julianday(reviewed_at)-2440587.5)*86400000) AS INTEGER) FROM migration_reports;
DROP TABLE migration_reports;
CREATE TABLE migration_ip_aliases(raw TEXT PRIMARY KEY, canonical TEXT NOT NULL);
CREATE TABLE migration_normalized AS
 SELECT s.user_uid,s.device_id,COALESCE(m.canonical,s.ip) ip,
 MIN(CAST(ROUND((julianday(s.first_seen_at)-2440587.5)*86400000) AS INTEGER)) first_seen_at,
 MAX(CAST(ROUND((julianday(s.last_seen_at)-2440587.5)*86400000) AS INTEGER)) last_seen_at,
 SUM(s.request_count) request_count,SUM(s.login_count) login_count,SUM(s.subscription_count) subscription_count
 FROM account_device_ip_stats_mb s LEFT JOIN migration_ip_aliases m ON m.raw=s.ip
 GROUP BY s.user_uid,s.device_id,COALESCE(m.canonical,s.ip);
INSERT INTO ip_addresses_mb(ip,ip_type,first_seen_at,last_seen_at)
 SELECT ip,CASE WHEN instr(ip,':') THEN 6 ELSE 4 END,MIN(first_seen_at),MAX(last_seen_at)
 FROM migration_normalized GROUP BY ip;
INSERT INTO account_device_ip_relations_mb
 SELECT u.id,d.id,a.id,s.first_seen_at,s.last_seen_at,s.request_count,s.login_count,s.subscription_count
 FROM migration_normalized s LEFT JOIN users_mb u ON u.uid=s.user_uid
 LEFT JOIN user_devices_mb d ON d.device_id=s.device_id LEFT JOIN ip_addresses_mb a ON a.ip=s.ip;
CREATE TABLE migration_guard(ok INTEGER CHECK(ok=1));
INSERT INTO migration_guard SELECT (SELECT count(*) FROM app_settings_mb)=1 AND
 (SELECT count(*) FROM migration_normalized)=(SELECT count(*) FROM account_device_ip_relations_mb)
 AND NOT EXISTS (SELECT SUM(request_count),SUM(login_count),SUM(subscription_count) FROM account_device_ip_stats_mb
 EXCEPT SELECT SUM(request_count),SUM(login_count),SUM(subscription_count) FROM account_device_ip_relations_mb);
DROP TABLE migration_normalized;
DROP TABLE migration_ip_aliases;
DROP TABLE migration_guard;
DROP TABLE account_device_ip_stats_mb;
DROP TABLE device_account_links_mb;
DROP TRIGGER trg_user_sessions_revoke_banned_mb;
DROP TRIGGER trg_user_sessions_revoke_password_mb;
DROP TRIGGER trg_user_sessions_revoke_device_ban_mb;
DROP TRIGGER trg_user_sessions_revoke_device_reban_mb;
DROP TRIGGER trg_user_sessions_record_refresh_mb;
DROP TRIGGER trg_user_sessions_replace_device_mb;
CREATE TABLE migration_sessions AS SELECT * FROM user_sessions_mb;
CREATE TABLE migration_refresh AS SELECT * FROM user_session_refresh_history_mb;
DROP TABLE user_session_refresh_history_mb;
DROP TABLE user_sessions_mb;
CREATE TABLE user_sessions_mb (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    device_row_id INTEGER NOT NULL,
    access_token_hash TEXT NOT NULL UNIQUE,
    refresh_token_hash TEXT NOT NULL UNIQUE,
    created_at INTEGER NOT NULL,
    access_expires_at INTEGER NOT NULL,
    refresh_expires_at INTEGER NOT NULL,
    absolute_expires_at INTEGER NOT NULL,
    last_used_at INTEGER NOT NULL,
    revoked_at INTEGER,
    revoke_reason TEXT NOT NULL DEFAULT '',
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE,
    FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE
  );

CREATE INDEX idx_user_sessions_mb_user_active
    ON user_sessions_mb(user_id, revoked_at, device_row_id, absolute_expires_at, refresh_expires_at);

CREATE INDEX idx_user_sessions_mb_device_active
    ON user_sessions_mb(device_row_id, revoked_at, absolute_expires_at);

CREATE INDEX idx_user_sessions_mb_expiry
    ON user_sessions_mb(absolute_expires_at, revoked_at);

CREATE TABLE user_session_refresh_history_mb (
    session_id TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    used_at INTEGER NOT NULL,
    PRIMARY KEY (session_id, token_hash),
    FOREIGN KEY (session_id) REFERENCES user_sessions_mb(id) ON DELETE CASCADE
  );

INSERT INTO user_sessions_mb SELECT id,user_id,device_row_id,access_token_hash,refresh_token_hash,
 CAST(ROUND((julianday(created_at)-2440587.5)*86400000) AS INTEGER),
 CAST(ROUND((julianday(access_expires_at)-2440587.5)*86400000) AS INTEGER),
 CAST(ROUND((julianday(refresh_expires_at)-2440587.5)*86400000) AS INTEGER),
 CAST(ROUND((julianday(absolute_expires_at)-2440587.5)*86400000) AS INTEGER),
 CAST(ROUND((julianday(last_used_at)-2440587.5)*86400000) AS INTEGER),
 CAST(ROUND((julianday(revoked_at)-2440587.5)*86400000) AS INTEGER),revoke_reason FROM migration_sessions;
INSERT INTO user_session_refresh_history_mb SELECT session_id,token_hash,CAST(ROUND((julianday(used_at)-2440587.5)*86400000) AS INTEGER) FROM migration_refresh;
DROP TABLE migration_refresh;
DROP TABLE migration_sessions;
CREATE TRIGGER trg_user_sessions_revoke_banned_mb
   AFTER UPDATE OF status ON users_mb WHEN NEW.status = 'banned'
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'account_banned' ELSE revoke_reason END
     WHERE user_id = NEW.id AND revoked_at IS NULL;
   END;

CREATE TRIGGER trg_user_sessions_revoke_password_mb
   AFTER UPDATE OF password_hash ON users_mb WHEN NEW.password_hash <> OLD.password_hash
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'password_changed' ELSE revoke_reason END
     WHERE user_id = NEW.id AND revoked_at IS NULL;
   END;

CREATE TRIGGER trg_user_sessions_revoke_device_ban_mb
   AFTER INSERT ON device_bans_mb WHEN NEW.lifted_at IS NULL
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'device_banned' ELSE revoke_reason END
     WHERE device_row_id = NEW.device_row_id AND revoked_at IS NULL;
   END;

CREATE TRIGGER trg_user_sessions_revoke_device_reban_mb
   AFTER UPDATE OF lifted_at ON device_bans_mb
   WHEN NEW.lifted_at IS NULL AND OLD.lifted_at IS NOT NULL
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, CAST(ROUND((julianday('now')-2440587.5)*86400000) AS INTEGER)),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'device_banned' ELSE revoke_reason END
     WHERE device_row_id = NEW.device_row_id AND revoked_at IS NULL;
   END;

CREATE INDEX idx_user_sessions_mb_refresh_expiry
    ON user_sessions_mb(refresh_expires_at);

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

CREATE TABLE migration_registration_ip AS SELECT uid,registration_ip FROM users_mb WHERE registration_ip<>'';
ALTER TABLE users_mb DROP COLUMN registration_ip;
DROP INDEX IF EXISTS idx_users_mb_created_day;
DROP INDEX IF EXISTS idx_users_mb_created_at;
ALTER TABLE users_mb DROP COLUMN created_day;
ALTER TABLE users_mb RENAME COLUMN created_at TO old_created_at;
ALTER TABLE users_mb ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0;
ALTER TABLE users_mb RENAME COLUMN vip_expires_at TO old_vip_expires_at;
ALTER TABLE users_mb ADD COLUMN vip_expires_at INTEGER;
UPDATE users_mb SET created_at=CAST(ROUND((julianday(old_created_at)-2440587.5)*86400000) AS INTEGER), vip_expires_at=CAST(ROUND((julianday(old_vip_expires_at)-2440587.5)*86400000) AS INTEGER);
ALTER TABLE users_mb DROP COLUMN old_created_at;
ALTER TABLE users_mb DROP COLUMN old_vip_expires_at;
ALTER TABLE user_devices_mb RENAME COLUMN first_seen_at TO old_first_seen_at;
ALTER TABLE user_devices_mb ADD COLUMN first_seen_at INTEGER NOT NULL DEFAULT 0;
ALTER TABLE user_devices_mb RENAME COLUMN last_seen_at TO old_last_seen_at;
ALTER TABLE user_devices_mb ADD COLUMN last_seen_at INTEGER NOT NULL DEFAULT 0;
ALTER TABLE user_devices_mb RENAME COLUMN last_security_check_at TO old_last_security_check_at;
ALTER TABLE user_devices_mb ADD COLUMN last_security_check_at INTEGER;
UPDATE user_devices_mb SET first_seen_at=CAST(ROUND((julianday(old_first_seen_at)-2440587.5)*86400000) AS INTEGER), last_seen_at=CAST(ROUND((julianday(old_last_seen_at)-2440587.5)*86400000) AS INTEGER), last_security_check_at=CAST(ROUND((julianday(old_last_security_check_at)-2440587.5)*86400000) AS INTEGER);
ALTER TABLE user_devices_mb DROP COLUMN old_first_seen_at;
ALTER TABLE user_devices_mb DROP COLUMN old_last_seen_at;
ALTER TABLE user_devices_mb DROP COLUMN old_last_security_check_at;
ALTER TABLE users_mb ADD COLUMN created_day TEXT GENERATED ALWAYS AS (date(created_at/1000.0,'unixepoch','+8 hours')) VIRTUAL;
CREATE INDEX idx_users_mb_created_at ON users_mb(created_at DESC);
CREATE INDEX idx_users_mb_created_day ON users_mb(created_day);
CREATE TABLE migration_usage AS SELECT * FROM user_usage_mb;
DROP TABLE user_usage_mb;
CREATE TABLE user_usage_mb (
  user_id INTEGER NOT NULL,
  session_id TEXT NOT NULL CHECK (length(session_id) BETWEEN 1 AND 128),
  subscription_group_name TEXT NOT NULL DEFAULT '',
  started_at INTEGER NOT NULL,
  ended_at INTEGER NOT NULL,
  reported_at INTEGER NOT NULL,
  usage_day TEXT GENERATED ALWAYS AS (date(started_at/1000.0,'unixepoch','+8 hours')) VIRTUAL,
  upload_bytes INTEGER NOT NULL DEFAULT 0
    CHECK (upload_bytes BETWEEN 0 AND 1000000000000000),
  download_bytes INTEGER NOT NULL DEFAULT 0
    CHECK (download_bytes BETWEEN 0 AND 1000000000000000),
  PRIMARY KEY (user_id, session_id),
  CHECK (ended_at >= started_at),
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
);

CREATE INDEX idx_user_usage_mb_user_ended
ON user_usage_mb(user_id, ended_at DESC);

CREATE INDEX idx_user_usage_mb_day_user
ON user_usage_mb(usage_day, user_id);

INSERT INTO user_usage_mb(user_id,session_id,subscription_group_name,started_at,ended_at,reported_at,upload_bytes,download_bytes)
 SELECT user_id,session_id,subscription_group_name,CAST(ROUND((julianday(started_at)-2440587.5)*86400000) AS INTEGER),CAST(ROUND((julianday(ended_at)-2440587.5)*86400000) AS INTEGER),CAST(ROUND((julianday(COALESCE(NULLIF(reported_at,''),ended_at))-2440587.5)*86400000) AS INTEGER),upload_bytes,download_bytes FROM migration_usage;
DROP TABLE migration_usage;
CREATE TABLE migration_challenges AS SELECT * FROM login_device_challenges_mb;
DROP TABLE login_device_challenges_mb;
CREATE TABLE login_device_challenges_mb (
    challenge_hash TEXT PRIMARY KEY CHECK (length(challenge_hash) = 64),
    user_id INTEGER NOT NULL,
    device_id TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    used_at INTEGER,
    consumption_id TEXT,
    session_snapshot TEXT NOT NULL DEFAULT '[]',
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  );

CREATE INDEX idx_login_device_challenges_expiry_mb
    ON login_device_challenges_mb(expires_at, used_at);

INSERT INTO login_device_challenges_mb(challenge_hash,user_id,device_id,password_hash,created_at,expires_at,used_at,session_snapshot)
 SELECT challenge_hash,user_id,device_id,password_hash,CAST(ROUND((julianday(created_at)-2440587.5)*86400000) AS INTEGER),CAST(ROUND((julianday(expires_at)-2440587.5)*86400000) AS INTEGER),CAST(ROUND((julianday(substr(used_at,1,instr(used_at||'|','|')-1))-2440587.5)*86400000) AS INTEGER),session_snapshot FROM migration_challenges;
DROP TABLE migration_challenges;
UPDATE app_schema_mb SET version=46, applied_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE component='users' AND version=45;
