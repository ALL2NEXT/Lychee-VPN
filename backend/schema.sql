CREATE TABLE app_schema_mb (
  component TEXT PRIMARY KEY,
  version INTEGER NOT NULL CHECK (version > 0),
  applied_at TEXT NOT NULL
);

CREATE TABLE users_mb (
  id INTEGER PRIMARY KEY,
  uid TEXT NOT NULL UNIQUE,
  nickname TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'active'
    CHECK (status IN ('active', 'banned')),
  identity_type TEXT NOT NULL DEFAULT 'human'
    CHECK (identity_type IN ('human', 'bot')),
  email TEXT NOT NULL COLLATE NOCASE CHECK (trim(email) <> ''),
  password_hash TEXT NOT NULL DEFAULT '',
  vip_expires_at TEXT,
  created_at TEXT NOT NULL,
  registration_ip TEXT NOT NULL DEFAULT '',
  created_day TEXT GENERATED ALWAYS AS (substr(created_at, 1, 10)) VIRTUAL
);

CREATE INDEX idx_users_mb_created_at
ON users_mb(created_at DESC);

CREATE INDEX idx_users_mb_created_day
ON users_mb(created_day);

CREATE UNIQUE INDEX idx_users_mb_email
ON users_mb(email)
WHERE email IS NOT NULL AND email <> '';

CREATE TRIGGER trg_users_require_email_insert_mb
BEFORE INSERT ON users_mb WHEN NEW.email IS NULL OR trim(NEW.email) = ''
BEGIN SELECT RAISE(ABORT, 'user_email_required'); END;

CREATE TRIGGER trg_users_require_email_update_mb
BEFORE UPDATE OF email ON users_mb WHEN NEW.email IS NULL OR trim(NEW.email) = ''
BEGIN SELECT RAISE(ABORT, 'user_email_required'); END;

CREATE TABLE registration_codes_mb (
  id INTEGER PRIMARY KEY,
  code TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL,
  max_uses INTEGER NOT NULL DEFAULT 1 CHECK (max_uses BETWEEN 1 AND 1000),
  use_count INTEGER NOT NULL DEFAULT 0 CHECK (use_count >= 0),
  used_at TEXT,
  used_by_user_id INTEGER,
  used_by_uid TEXT NOT NULL DEFAULT '',
  FOREIGN KEY (used_by_user_id) REFERENCES users_mb(id) ON DELETE SET NULL
);

CREATE INDEX idx_registration_codes_mb_status
ON registration_codes_mb(use_count, max_uses, created_at DESC, id DESC);

CREATE TABLE vip_activation_codes_mb (
  id INTEGER PRIMARY KEY,
  code TEXT NOT NULL UNIQUE,
  duration_days INTEGER NOT NULL CHECK (duration_days BETWEEN 1 AND 36500),
  created_at TEXT NOT NULL,
  used_at TEXT,
  used_by_user_id INTEGER,
  used_by_uid TEXT NOT NULL DEFAULT '',
  FOREIGN KEY (used_by_user_id) REFERENCES users_mb(id) ON DELETE SET NULL
);

CREATE INDEX idx_vip_activation_codes_mb_status
ON vip_activation_codes_mb(used_at, created_at DESC, id DESC);

CREATE TABLE registration_code_usages_mb (
  id INTEGER PRIMARY KEY,
  registration_code_id INTEGER NOT NULL,
  use_number INTEGER NOT NULL CHECK (use_number > 0),
  user_id INTEGER,
  uid TEXT NOT NULL DEFAULT '',
  used_at TEXT NOT NULL,
  UNIQUE (registration_code_id, use_number),
  FOREIGN KEY (registration_code_id) REFERENCES registration_codes_mb(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
);

CREATE INDEX idx_registration_code_usages_mb_code
ON registration_code_usages_mb(registration_code_id, use_number);

CREATE TRIGGER trg_registration_code_usage_validate_mb
BEFORE INSERT ON registration_code_usages_mb
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM registration_codes_mb
     WHERE id = NEW.registration_code_id
       AND use_count < max_uses
       AND NEW.use_number = use_count + 1
  ) THEN RAISE(ABORT, 'registration_code_exhausted') END;
END;

CREATE TRIGGER trg_registration_code_usage_count_mb
AFTER INSERT ON registration_code_usages_mb
BEGIN
  UPDATE registration_codes_mb
     SET use_count = NEW.use_number,
         used_at = NEW.used_at,
         used_by_user_id = NEW.user_id,
         used_by_uid = NEW.uid
   WHERE id = NEW.registration_code_id;
END;

CREATE TABLE user_devices_mb (
  id INTEGER PRIMARY KEY,
  user_id INTEGER,
  device_id TEXT NOT NULL UNIQUE,
  brand TEXT NOT NULL DEFAULT '',
  model TEXT NOT NULL DEFAULT '',
  android_version TEXT NOT NULL DEFAULT '',
  android_sdk INTEGER NOT NULL DEFAULT 0
    CHECK (android_sdk BETWEEN 0 AND 1000),
  app_version TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL,
  last_seen_at TEXT NOT NULL,
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
);

CREATE INDEX idx_user_devices_mb_user_seen
ON user_devices_mb(user_id, last_seen_at DESC, id DESC);

CREATE TABLE device_account_links_mb (
  id INTEGER PRIMARY KEY,
  device_row_id INTEGER NOT NULL,
  user_id INTEGER,
  user_uid TEXT NOT NULL,
  first_bound_at TEXT NOT NULL,
  last_bound_at TEXT NOT NULL,
  UNIQUE (device_row_id, user_uid),
  FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
);

CREATE INDEX idx_device_account_links_mb_user
ON device_account_links_mb(user_id, device_row_id)
WHERE user_id IS NOT NULL;

CREATE TABLE device_bans_mb (
  device_row_id INTEGER NOT NULL,
  source_uid TEXT NOT NULL,
  reason TEXT NOT NULL,
  banned_at TEXT NOT NULL,
  lifted_at TEXT,
  PRIMARY KEY (device_row_id, source_uid, reason),
  FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE
);

CREATE INDEX idx_device_bans_mb_active
ON device_bans_mb(device_row_id)
WHERE lifted_at IS NULL;

CREATE TABLE client_security_reports_mb (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  device_id TEXT NOT NULL,
  finding_code TEXT NOT NULL CHECK (length(finding_code) BETWEEN 1 AND 200),
  first_reported_at TEXT NOT NULL,
  last_reported_at TEXT NOT NULL,
  report_count INTEGER NOT NULL DEFAULT 1 CHECK (report_count > 0),
  status TEXT NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending', 'dismissed', 'banned')),
  reviewed_at TEXT,
  UNIQUE (device_id, finding_code)
);

CREATE INDEX idx_client_security_reports_pending_mb
ON client_security_reports_mb(status, last_reported_at DESC, id DESC);

CREATE TABLE user_usage_mb (
  user_id INTEGER,
  session_id TEXT NOT NULL CHECK (length(session_id) BETWEEN 1 AND 128),
  subscription_group_name TEXT NOT NULL DEFAULT '',
  started_at TEXT NOT NULL,
  ended_at TEXT NOT NULL,
  reported_at TEXT NOT NULL,
  usage_day TEXT GENERATED ALWAYS AS (substr(started_at, 1, 10)) VIRTUAL,
  upload_bytes INTEGER NOT NULL DEFAULT 0
    CHECK (upload_bytes BETWEEN 0 AND 1000000000000000),
  download_bytes INTEGER NOT NULL DEFAULT 0
    CHECK (download_bytes BETWEEN 0 AND 1000000000000000),
  PRIMARY KEY (user_id, session_id),
  CHECK (ended_at >= started_at),
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
);

CREATE INDEX idx_user_usage_mb_user_ended
ON user_usage_mb(user_id, ended_at DESC);

CREATE INDEX idx_user_usage_mb_day_user
ON user_usage_mb(usage_day, user_id);

CREATE TABLE system_logs_mb (
  id INTEGER PRIMARY KEY,
  log_id TEXT NOT NULL DEFAULT '',
  host TEXT NOT NULL DEFAULT '',
  occurred_at TEXT NOT NULL,
  category TEXT NOT NULL CHECK (category IN ('request', 'outbound')),
  request_id TEXT NOT NULL DEFAULT '',
  actor TEXT NOT NULL DEFAULT '',
  method TEXT NOT NULL DEFAULT '',
  path TEXT NOT NULL DEFAULT '',
  status INTEGER,
  duration_ms INTEGER,
  ip TEXT NOT NULL DEFAULT '',
  user_uid TEXT NOT NULL DEFAULT '',
  device_id TEXT NOT NULL DEFAULT '',
  identity_source TEXT NOT NULL DEFAULT '',
  user_agent TEXT NOT NULL DEFAULT '',
  message TEXT NOT NULL,
  details TEXT NOT NULL DEFAULT ''
);

CREATE INDEX idx_system_logs_mb_occurred
ON system_logs_mb(occurred_at DESC, id DESC);

CREATE INDEX idx_system_logs_mb_category_occurred
ON system_logs_mb(category, occurred_at DESC, id DESC);

CREATE INDEX idx_system_logs_mb_request_id
ON system_logs_mb(request_id);

CREATE UNIQUE INDEX idx_system_logs_mb_log_id
ON system_logs_mb(log_id);

CREATE TABLE system_log_payload_parts_mb (
  log_id TEXT NOT NULL,
  occurred_at TEXT NOT NULL,
  part_index INTEGER NOT NULL CHECK (part_index >= 0),
  part_count INTEGER NOT NULL CHECK (part_count > 0),
  content TEXT NOT NULL,
  PRIMARY KEY (log_id, part_index)
);

CREATE INDEX idx_system_log_payload_parts_occurred_mb
ON system_log_payload_parts_mb(occurred_at);

CREATE INDEX idx_system_logs_mb_user_occurred
ON system_logs_mb(user_uid, occurred_at DESC, id DESC) WHERE user_uid <> '';

CREATE TABLE user_ip_links_mb (
  user_uid TEXT NOT NULL,
  ip TEXT NOT NULL,
  user_id INTEGER,
  first_seen_at TEXT NOT NULL,
  last_seen_at TEXT NOT NULL,
  last_device_id TEXT NOT NULL,
  request_count INTEGER NOT NULL DEFAULT 0 CHECK (request_count >= 0),
  subscription_count INTEGER NOT NULL DEFAULT 0 CHECK (subscription_count >= 0),
  login_count INTEGER NOT NULL DEFAULT 0 CHECK (login_count >= 0),
  PRIMARY KEY (user_uid, ip),
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
);

CREATE INDEX idx_user_ip_links_mb_ip_seen
ON user_ip_links_mb(ip, last_seen_at DESC, user_uid);

CREATE INDEX idx_user_ip_links_mb_user_seen
ON user_ip_links_mb(user_uid, last_seen_at DESC, ip);

CREATE INDEX idx_user_ip_links_mb_seen
ON user_ip_links_mb(last_seen_at DESC, user_uid, ip);

CREATE INDEX idx_system_logs_mb_ip_occurred
  ON system_logs_mb(ip, occurred_at DESC)
  WHERE category = 'request' AND user_uid <> '' AND device_id <> '';

CREATE TABLE notifications_mb (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    title TEXT NOT NULL CHECK (length(title) BETWEEN 1 AND 100),
    body TEXT NOT NULL CHECK (length(body) BETWEEN 1 AND 10000),
    level TEXT NOT NULL DEFAULT 'info' CHECK (level IN ('info', 'important')),
    status TEXT NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'published', 'archived')),
    starts_at TEXT,
    expires_at TEXT,
    published_at TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    CHECK (expires_at IS NULL OR starts_at IS NULL OR expires_at > starts_at)
  );

CREATE INDEX idx_notifications_mb_visibility
    ON notifications_mb(status, starts_at, expires_at, published_at DESC, id DESC);

CREATE TABLE notification_reads_mb (
    notification_id INTEGER NOT NULL,
    user_id INTEGER NOT NULL,
    read_at TEXT NOT NULL,
    PRIMARY KEY (notification_id, user_id),
    FOREIGN KEY (notification_id) REFERENCES notifications_mb(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  );

CREATE INDEX idx_notification_reads_mb_user
    ON notification_reads_mb(user_id, notification_id);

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

CREATE INDEX idx_user_sessions_mb_user_active
    ON user_sessions_mb(user_id, revoked_at, absolute_expires_at);

CREATE INDEX idx_user_sessions_mb_device_active
    ON user_sessions_mb(device_row_id, revoked_at, absolute_expires_at);

CREATE INDEX idx_user_sessions_mb_expiry
    ON user_sessions_mb(absolute_expires_at, revoked_at);

CREATE TABLE user_session_refresh_history_mb (
    session_id TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    used_at TEXT NOT NULL,
    PRIMARY KEY (session_id, token_hash),
    FOREIGN KEY (session_id) REFERENCES user_sessions_mb(id) ON DELETE CASCADE
  );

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

CREATE TRIGGER trg_user_sessions_revoke_device_switch_mb
   AFTER UPDATE OF user_id ON user_devices_mb WHEN NEW.user_id IS NOT OLD.user_id
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'device_account_switch' ELSE revoke_reason END
     WHERE device_row_id = NEW.id AND revoked_at IS NULL;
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

CREATE TABLE device_login_policy_mb (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    standard_max_devices INTEGER NOT NULL DEFAULT 3 CHECK (standard_max_devices BETWEEN 1 AND 1000),
    vip_max_devices INTEGER NOT NULL DEFAULT 5 CHECK (vip_max_devices BETWEEN 1 AND 1000),
    updated_at TEXT NOT NULL
  );

INSERT INTO device_login_policy_mb (id, enabled, standard_max_devices, vip_max_devices, updated_at)
VALUES (1, 1, 3, 5, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'));

CREATE TABLE user_device_login_limits_mb (
    user_id INTEGER PRIMARY KEY,
    max_devices INTEGER NOT NULL CHECK (max_devices BETWEEN 1 AND 1000),
    updated_at TEXT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  );

CREATE TABLE login_device_challenges_mb (
    challenge_hash TEXT PRIMARY KEY CHECK (length(challenge_hash) = 64),
    user_id INTEGER NOT NULL,
    device_id TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    used_at TEXT,
    session_snapshot TEXT NOT NULL DEFAULT '[]',
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  );

CREATE INDEX idx_login_device_challenges_expiry_mb
    ON login_device_challenges_mb(expires_at, used_at);

CREATE TABLE api_rate_limits_mb (
    bucket_key TEXT NOT NULL,
    window_start INTEGER NOT NULL,
    hit_count INTEGER NOT NULL CHECK (hit_count > 0),
    expires_at INTEGER NOT NULL,
    PRIMARY KEY (bucket_key, window_start)
  );

CREATE INDEX idx_api_rate_limits_mb_expiry
    ON api_rate_limits_mb(expires_at);

INSERT INTO app_schema_mb (component, version, applied_at)
VALUES ('users', 34, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'));
