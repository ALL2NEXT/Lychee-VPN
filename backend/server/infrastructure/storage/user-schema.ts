import type { Env } from "../runtime/env.ts";
import type { Database } from "./contracts.ts";
import { CONFIGURATION_SCHEMA_STATEMENTS } from "./configuration-schema.ts";

import { beijingTimestamp } from "../../shared/time.ts";

const REGISTRATION_CODE_USAGE_SCHEMA = `CREATE TABLE IF NOT EXISTS registration_code_usages_mb (
  id INTEGER PRIMARY KEY,
  registration_code_id INTEGER NOT NULL,
  use_number INTEGER NOT NULL CHECK (use_number > 0),
  user_id INTEGER,
  uid TEXT NOT NULL DEFAULT '',
  used_at TEXT NOT NULL,
  UNIQUE (registration_code_id, use_number),
  FOREIGN KEY (registration_code_id) REFERENCES registration_codes_mb(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE SET NULL
)`;
const REGISTRATION_CODE_USAGE_INDEX = `CREATE INDEX IF NOT EXISTS idx_registration_code_usages_mb_code
  ON registration_code_usages_mb(registration_code_id, use_number)`;
const REGISTRATION_CODE_USAGE_VALIDATE_TRIGGER = `CREATE TRIGGER IF NOT EXISTS trg_registration_code_usage_validate_mb
BEFORE INSERT ON registration_code_usages_mb
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM registration_codes_mb
     WHERE id = NEW.registration_code_id
       AND use_count < max_uses
       AND NEW.use_number = use_count + 1
  ) THEN RAISE(ABORT, 'registration_code_exhausted') END;
END`;
const REGISTRATION_CODE_USAGE_COUNT_TRIGGER = `CREATE TRIGGER IF NOT EXISTS trg_registration_code_usage_count_mb
AFTER INSERT ON registration_code_usages_mb
BEGIN
  UPDATE registration_codes_mb
     SET use_count = NEW.use_number,
         used_at = NEW.used_at,
         used_by_user_id = NEW.user_id,
         used_by_uid = NEW.uid
   WHERE id = NEW.registration_code_id;
END`;
const VIP_ACTIVATION_CODE_SCHEMA = `CREATE TABLE IF NOT EXISTS vip_activation_codes_mb (
  id INTEGER PRIMARY KEY,
  code TEXT NOT NULL UNIQUE,
  duration_days INTEGER NOT NULL CHECK (duration_days BETWEEN 1 AND 36500),
  created_at TEXT NOT NULL,
  used_at TEXT,
  used_by_user_id INTEGER,
  used_by_uid TEXT NOT NULL DEFAULT '',
  FOREIGN KEY (used_by_user_id) REFERENCES users_mb(id) ON DELETE SET NULL
)`;
const VIP_ACTIVATION_CODE_INDEX = `CREATE INDEX IF NOT EXISTS idx_vip_activation_codes_mb_status
  ON vip_activation_codes_mb(used_at, created_at DESC, id DESC)`;
const SYSTEM_LOG_PAYLOADS_SCHEMA_LEGACY = `CREATE TABLE IF NOT EXISTS system_log_payload_parts_mb (
  request_id TEXT NOT NULL,
  occurred_at TEXT NOT NULL,
  part_index INTEGER NOT NULL CHECK (part_index >= 0),
  part_count INTEGER NOT NULL CHECK (part_count > 0),
  content TEXT NOT NULL,
  PRIMARY KEY (request_id, part_index)
)`;
const SYSTEM_LOG_PAYLOADS_INDEX = `CREATE INDEX IF NOT EXISTS idx_system_log_payload_parts_occurred_mb
  ON system_log_payload_parts_mb(occurred_at)`;

const USER_IP_LINKS_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS user_ip_links_mb (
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
  )`,
  `CREATE INDEX IF NOT EXISTS idx_user_ip_links_mb_ip_seen
    ON user_ip_links_mb(ip, last_seen_at DESC, user_uid)`,
  `CREATE INDEX IF NOT EXISTS idx_user_ip_links_mb_user_seen
    ON user_ip_links_mb(user_uid, last_seen_at DESC, ip)`,
  `CREATE INDEX IF NOT EXISTS idx_user_ip_links_mb_seen
    ON user_ip_links_mb(last_seen_at DESC, user_uid, ip)`,
];
const ACCOUNT_DEVICE_IP_STATS_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS account_device_ip_stats_mb (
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
  )`,
  `CREATE INDEX IF NOT EXISTS idx_account_device_ip_stats_ip
    ON account_device_ip_stats_mb(ip, last_seen_at DESC)`,
  `CREATE INDEX IF NOT EXISTS idx_account_device_ip_stats_device
    ON account_device_ip_stats_mb(device_id, last_seen_at DESC)`,
  `CREATE INDEX IF NOT EXISTS idx_account_device_ip_stats_user
    ON account_device_ip_stats_mb(user_uid, last_seen_at DESC)`,
];
const SYSTEM_LOG_USER_INDEX = `CREATE INDEX IF NOT EXISTS idx_system_logs_mb_user_occurred
  ON system_logs_mb(user_uid, occurred_at DESC, id DESC) WHERE user_uid <> ''`;
const SYSTEM_LOG_REQUEST_INDEX = `CREATE INDEX IF NOT EXISTS idx_system_logs_mb_request_id
  ON system_logs_mb(request_id)`;
const SYSTEM_LOG_LOG_ID_INDEX = `CREATE UNIQUE INDEX IF NOT EXISTS idx_system_logs_mb_log_id
  ON system_logs_mb(log_id)`;
const SYSTEM_LOG_IP_INDEX = `CREATE INDEX IF NOT EXISTS idx_system_logs_mb_ip_occurred
  ON system_logs_mb(ip, occurred_at DESC)
  WHERE category = 'request' AND user_uid <> '' AND device_id <> ''`;
const NOTIFICATION_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS notifications_mb (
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
  )`,
  `CREATE INDEX IF NOT EXISTS idx_notifications_mb_visibility
    ON notifications_mb(status, starts_at, expires_at, published_at DESC, id DESC)`,
  `CREATE TABLE IF NOT EXISTS notification_reads_mb (
    notification_id INTEGER NOT NULL,
    user_id INTEGER NOT NULL,
    read_at TEXT NOT NULL,
    PRIMARY KEY (notification_id, user_id),
    FOREIGN KEY (notification_id) REFERENCES notifications_mb(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  )`,
  `CREATE INDEX IF NOT EXISTS idx_notification_reads_mb_user
    ON notification_reads_mb(user_id, notification_id)`,
];

const CLIENT_SECURITY_REPORTS_SCHEMA = `CREATE TABLE IF NOT EXISTS client_security_reports_mb (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  device_id TEXT NOT NULL,
  user_uid TEXT REFERENCES users_mb(uid) ON DELETE CASCADE,
  finding_code TEXT NOT NULL CHECK (length(finding_code) BETWEEN 1 AND 200),
  first_reported_at TEXT NOT NULL,
  last_reported_at TEXT NOT NULL,
  report_count INTEGER NOT NULL DEFAULT 1 CHECK (report_count > 0),
  status TEXT NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending', 'dismissed', 'banned')),
  reviewed_at TEXT,
  UNIQUE (device_id, finding_code)
)`;
const CLIENT_SECURITY_REPORTS_INDEX = `CREATE INDEX IF NOT EXISTS idx_client_security_reports_pending_mb
  ON client_security_reports_mb(status, last_reported_at DESC, id DESC)`;
const CLIENT_SECURITY_REPORTS_DEVICE_INDEX = `CREATE INDEX IF NOT EXISTS idx_client_security_reports_device_status_mb
  ON client_security_reports_mb(device_id, status, last_reported_at DESC, id DESC)`;
const CLIENT_SECURITY_REPORTS_FINDING_INDEX = `CREATE INDEX IF NOT EXISTS idx_client_security_reports_finding_device_mb
  ON client_security_reports_mb(finding_code, device_id)`;
const SECURITY_POLICY_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS security_policy_settings_mb (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    subscription_security_mode TEXT NOT NULL DEFAULT 'record_only'
      CHECK (subscription_security_mode IN ('record_only', 'require_clean')),
    updated_at TEXT NOT NULL
  )`,
  `INSERT OR IGNORE INTO security_policy_settings_mb (id, subscription_security_mode, updated_at)
    VALUES (1, 'record_only', strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))`,
];

const USER_EMAIL_REQUIRED_TRIGGERS = [
  `CREATE TRIGGER IF NOT EXISTS trg_users_require_email_insert_mb
   BEFORE INSERT ON users_mb WHEN NEW.email IS NULL OR trim(NEW.email) = ''
   BEGIN SELECT RAISE(ABORT, 'user_email_required'); END`,
  `CREATE TRIGGER IF NOT EXISTS trg_users_require_email_update_mb
   BEFORE UPDATE OF email ON users_mb WHEN NEW.email IS NULL OR trim(NEW.email) = ''
   BEGIN SELECT RAISE(ABORT, 'user_email_required'); END`,
];

export const USER_SCHEMA_VERSION = 45;
const LEGACY_APP_UPDATE_SETTINGS_SCHEMA = `CREATE TABLE IF NOT EXISTS app_update_settings (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  latest_app_version TEXT NOT NULL DEFAULT '',
  app_download_url TEXT NOT NULL DEFAULT '',
  updated_at TEXT NOT NULL DEFAULT '',
  CHECK ((latest_app_version = '') = (app_download_url = ''))
)`;
const APP_UPDATE_SETTINGS_V42_SCHEMA = `CREATE TABLE IF NOT EXISTS app_update_settings (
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
)`;
const APP_UPDATE_SETTINGS_V43_SCHEMA = `CREATE TABLE IF NOT EXISTS app_update_settings (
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
)`;
const LEGACY_CONFIGURATION_SCHEMA_STATEMENTS = CONFIGURATION_SCHEMA_STATEMENTS
  .filter((statement) => !statement.includes("download_proxy_authorizations"))
  .map((statement) => statement.includes("CREATE TABLE IF NOT EXISTS app_update_settings")
    ? LEGACY_APP_UPDATE_SETTINGS_SCHEMA
    : statement);
const CLIENT_TRANSPORT_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS client_transport_nonces (id TEXT PRIMARY KEY, expires_at INTEGER NOT NULL)`,
  `CREATE INDEX IF NOT EXISTS idx_client_transport_nonces_expiry ON client_transport_nonces(expires_at)`,
];
const DEVICE_LOGIN_LIMIT_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS device_login_policy_mb (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    standard_max_devices INTEGER NOT NULL DEFAULT 3 CHECK (standard_max_devices BETWEEN 1 AND 1000),
    vip_max_devices INTEGER NOT NULL DEFAULT 5 CHECK (vip_max_devices BETWEEN 1 AND 1000),
    updated_at TEXT NOT NULL
  )`,
  `INSERT OR IGNORE INTO device_login_policy_mb (id, enabled, standard_max_devices, vip_max_devices, updated_at)
    VALUES (1, 1, 3, 5, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))`,
  `CREATE TABLE IF NOT EXISTS user_device_login_limits_mb (
    user_id INTEGER PRIMARY KEY,
    max_devices INTEGER NOT NULL CHECK (max_devices BETWEEN 1 AND 1000),
    updated_at TEXT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  )`,
  `CREATE TABLE IF NOT EXISTS login_device_challenges_mb (
    challenge_hash TEXT PRIMARY KEY CHECK (length(challenge_hash) = 64),
    user_id INTEGER NOT NULL,
    device_id TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    used_at TEXT,
    session_snapshot TEXT NOT NULL DEFAULT '[]',
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  )`,
  `CREATE INDEX IF NOT EXISTS idx_login_device_challenges_expiry_mb
    ON login_device_challenges_mb(expires_at, used_at)`,
];
const USER_SESSIONS_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS user_sessions_mb (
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
  )`,
  `CREATE INDEX IF NOT EXISTS idx_user_sessions_mb_user_active
    ON user_sessions_mb(user_id, revoked_at, absolute_expires_at)`,
  `CREATE INDEX IF NOT EXISTS idx_user_sessions_mb_device_active
    ON user_sessions_mb(device_row_id, revoked_at, absolute_expires_at)`,
  `CREATE INDEX IF NOT EXISTS idx_user_sessions_mb_expiry
    ON user_sessions_mb(absolute_expires_at, revoked_at)`,
  `CREATE TABLE IF NOT EXISTS user_session_refresh_history_mb (
    session_id TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    used_at TEXT NOT NULL,
    PRIMARY KEY (session_id, token_hash),
    FOREIGN KEY (session_id) REFERENCES user_sessions_mb(id) ON DELETE CASCADE
  )`,
  `CREATE TRIGGER IF NOT EXISTS trg_user_sessions_revoke_banned_mb
   AFTER UPDATE OF status ON users_mb WHEN NEW.status = 'banned'
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'account_banned' ELSE revoke_reason END
     WHERE user_id = NEW.id AND revoked_at IS NULL;
   END`,
  `CREATE TRIGGER IF NOT EXISTS trg_user_sessions_revoke_password_mb
   AFTER UPDATE OF password_hash ON users_mb WHEN NEW.password_hash <> OLD.password_hash
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'password_changed' ELSE revoke_reason END
     WHERE user_id = NEW.id AND revoked_at IS NULL;
   END`,
  `CREATE TRIGGER IF NOT EXISTS trg_user_sessions_revoke_device_ban_mb
   AFTER INSERT ON device_bans_mb WHEN NEW.lifted_at IS NULL
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'device_banned' ELSE revoke_reason END
     WHERE device_row_id = NEW.device_row_id AND revoked_at IS NULL;
   END`,
  `CREATE TRIGGER IF NOT EXISTS trg_user_sessions_revoke_device_reban_mb
   AFTER UPDATE OF lifted_at ON device_bans_mb
   WHEN NEW.lifted_at IS NULL AND OLD.lifted_at IS NOT NULL
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = COALESCE(revoked_at, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
       revoke_reason = CASE WHEN revoked_at IS NULL THEN 'device_banned' ELSE revoke_reason END
     WHERE device_row_id = NEW.device_row_id AND revoked_at IS NULL;
   END`,
];
const USER_SESSION_LIFECYCLE_STATEMENTS = [
  `CREATE INDEX IF NOT EXISTS idx_user_sessions_mb_refresh_expiry
    ON user_sessions_mb(refresh_expires_at)`,
  `CREATE TRIGGER IF NOT EXISTS trg_user_sessions_record_refresh_mb
   AFTER UPDATE OF refresh_token_hash ON user_sessions_mb
   WHEN NEW.refresh_token_hash <> OLD.refresh_token_hash
   BEGIN
     INSERT INTO user_session_refresh_history_mb (session_id, token_hash, used_at)
       VALUES (OLD.id, OLD.refresh_token_hash, NEW.last_used_at);
   END`,
  `CREATE TRIGGER IF NOT EXISTS trg_user_sessions_replace_device_mb
   AFTER INSERT ON user_sessions_mb
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = NEW.created_at, revoke_reason = 'new_login'
       WHERE device_row_id = NEW.device_row_id AND id <> NEW.id AND revoked_at IS NULL;
   END`,
];
const API_RATE_LIMIT_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS api_rate_limits_mb (
    bucket_key TEXT NOT NULL,
    window_start INTEGER NOT NULL,
    hit_count INTEGER NOT NULL CHECK (hit_count > 0),
    expires_at INTEGER NOT NULL,
    PRIMARY KEY (bucket_key, window_start)
  )`,
  `CREATE INDEX IF NOT EXISTS idx_api_rate_limits_mb_expiry
    ON api_rate_limits_mb(expires_at)`,
];
export const USER_SCHEMA_STATEMENTS = [
  `CREATE TABLE IF NOT EXISTS app_schema_mb (
    component TEXT PRIMARY KEY,
    version INTEGER NOT NULL CHECK (version > 0),
    applied_at TEXT NOT NULL
  )`,
  `CREATE TABLE IF NOT EXISTS users_mb (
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
  )`,
  `CREATE INDEX IF NOT EXISTS idx_users_mb_created_at
    ON users_mb(created_at DESC)`,
  `CREATE INDEX IF NOT EXISTS idx_users_mb_created_day
    ON users_mb(created_day)`,
  `CREATE UNIQUE INDEX IF NOT EXISTS idx_users_mb_email
    ON users_mb(email)
    WHERE email IS NOT NULL AND email <> ''`,
  ...USER_EMAIL_REQUIRED_TRIGGERS,
  `CREATE TABLE IF NOT EXISTS registration_codes_mb (
    id INTEGER PRIMARY KEY,
    code TEXT NOT NULL UNIQUE,
    created_at TEXT NOT NULL,
    max_uses INTEGER NOT NULL DEFAULT 1 CHECK (max_uses BETWEEN 1 AND 1000),
    use_count INTEGER NOT NULL DEFAULT 0 CHECK (use_count >= 0),
    used_at TEXT,
    used_by_user_id INTEGER,
    used_by_uid TEXT NOT NULL DEFAULT '',
    FOREIGN KEY (used_by_user_id) REFERENCES users_mb(id) ON DELETE SET NULL
  )`,
  `CREATE INDEX IF NOT EXISTS idx_registration_codes_mb_status
    ON registration_codes_mb(use_count, max_uses, created_at DESC, id DESC)`,
  VIP_ACTIVATION_CODE_SCHEMA,
  VIP_ACTIVATION_CODE_INDEX,
  REGISTRATION_CODE_USAGE_SCHEMA,
  REGISTRATION_CODE_USAGE_INDEX,
  REGISTRATION_CODE_USAGE_VALIDATE_TRIGGER,
  REGISTRATION_CODE_USAGE_COUNT_TRIGGER,
  `CREATE TABLE IF NOT EXISTS user_devices_mb (
    id INTEGER PRIMARY KEY,
    device_id TEXT NOT NULL UNIQUE,
    brand TEXT NOT NULL DEFAULT '',
    model TEXT NOT NULL DEFAULT '',
    android_version TEXT NOT NULL DEFAULT '',
    android_sdk INTEGER NOT NULL DEFAULT 0
      CHECK (android_sdk BETWEEN 0 AND 1000),
    app_version TEXT NOT NULL DEFAULT '',
    first_seen_at TEXT NOT NULL,
    last_seen_at TEXT NOT NULL,
    last_security_status TEXT NOT NULL DEFAULT 'unknown'
      CHECK (last_security_status IN ('unknown', 'clean', 'flagged')),
    last_security_check_at TEXT
  )`,
  `CREATE TABLE IF NOT EXISTS device_account_links_mb (
    id INTEGER PRIMARY KEY,
    device_row_id INTEGER NOT NULL,
    user_id INTEGER,
    user_uid TEXT NOT NULL,
    first_bound_at TEXT NOT NULL,
    last_bound_at TEXT NOT NULL,
    UNIQUE (device_row_id, user_uid),
    FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  )`,
  `CREATE INDEX IF NOT EXISTS idx_device_account_links_mb_user
    ON device_account_links_mb(user_id, device_row_id)
    WHERE user_id IS NOT NULL`,
  `CREATE INDEX IF NOT EXISTS idx_device_account_links_last_bound
    ON device_account_links_mb(last_bound_at DESC, device_row_id DESC)`,
  `CREATE TABLE IF NOT EXISTS device_bans_mb (
    device_row_id INTEGER NOT NULL,
    source_uid TEXT NOT NULL,
    reason TEXT NOT NULL,
    banned_at TEXT NOT NULL,
    lifted_at TEXT,
    PRIMARY KEY (device_row_id, source_uid, reason),
    FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE
  )`,
  `CREATE INDEX IF NOT EXISTS idx_device_bans_mb_active
    ON device_bans_mb(device_row_id)
    WHERE lifted_at IS NULL`,
  `CREATE TABLE IF NOT EXISTS user_usage_mb (
    user_id INTEGER NOT NULL,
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
    FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
  )`,
  `CREATE INDEX IF NOT EXISTS idx_user_usage_mb_user_ended
    ON user_usage_mb(user_id, ended_at DESC)`,
  `CREATE INDEX IF NOT EXISTS idx_user_usage_mb_day_user
    ON user_usage_mb(usage_day, user_id)`,
  ...NOTIFICATION_SCHEMA_STATEMENTS,
  ...ACCOUNT_DEVICE_IP_STATS_SCHEMA_STATEMENTS,
  CLIENT_SECURITY_REPORTS_SCHEMA,
  CLIENT_SECURITY_REPORTS_INDEX,
  CLIENT_SECURITY_REPORTS_DEVICE_INDEX,
  CLIENT_SECURITY_REPORTS_FINDING_INDEX,
  ...SECURITY_POLICY_SCHEMA_STATEMENTS,
  ...USER_SESSIONS_SCHEMA_STATEMENTS,
  ...USER_SESSION_LIFECYCLE_STATEMENTS,
  ...API_RATE_LIMIT_SCHEMA_STATEMENTS,
  ...DEVICE_LOGIN_LIMIT_SCHEMA_STATEMENTS,
  ...CONFIGURATION_SCHEMA_STATEMENTS,
  ...CLIENT_TRANSPORT_SCHEMA_STATEMENTS,
  `INSERT OR IGNORE INTO app_schema_mb (component, version, applied_at)
    VALUES ('users', ${USER_SCHEMA_VERSION}, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))`,
];
export const USER_SCHEMA_MIGRATIONS: Record<number, string[]> = {
  2: [],
  3: [],
  4: [
    `DROP TRIGGER IF EXISTS trg_user_usage_daily_insert_mb`,
    `DROP TRIGGER IF EXISTS trg_user_usage_daily_update_mb`,
    `DROP TABLE IF EXISTS user_usage_daily_mb`,
    `CREATE INDEX IF NOT EXISTS idx_user_usage_mb_day_user
      ON user_usage_mb(usage_day, user_id)`,
  ],
  5: [],
  6: [],
  7: [
    `DROP INDEX IF EXISTS idx_user_usage_mb_user_ended`,
    `DROP INDEX IF EXISTS idx_user_usage_mb_day_user`,
    `ALTER TABLE user_usage_mb RENAME TO user_usage_mb_legacy`,
    `CREATE TABLE user_usage_mb_new (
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
    )`,
    `INSERT INTO user_usage_mb_new (
      user_id, session_id, subscription_group_name, started_at, ended_at,
      reported_at, upload_bytes, download_bytes
    )
    SELECT
      user_id, session_id, subscription_group_name, started_at, ended_at,
      reported_at, upload_bytes, download_bytes
    FROM user_usage_mb_legacy`,
    `DROP TABLE user_usage_mb_legacy`,
    `ALTER TABLE user_usage_mb_new RENAME TO user_usage_mb`,
    `CREATE INDEX IF NOT EXISTS idx_user_usage_mb_user_ended
      ON user_usage_mb(user_id, ended_at DESC)`,
    `CREATE INDEX IF NOT EXISTS idx_user_usage_mb_day_user
      ON user_usage_mb(usage_day, user_id)`,
  ],
  8: [],
  9: [
    `CREATE TABLE IF NOT EXISTS registration_codes_mb (
      id INTEGER PRIMARY KEY,
      code TEXT NOT NULL UNIQUE,
      created_at TEXT NOT NULL,
      used_at TEXT,
      used_by_user_id INTEGER,
      used_by_uid TEXT NOT NULL DEFAULT '',
      FOREIGN KEY (used_by_user_id) REFERENCES users_mb(id) ON DELETE SET NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_registration_codes_mb_status
      ON registration_codes_mb(used_at, created_at DESC, id DESC)`,
  ],
  10: [
    `DROP INDEX IF EXISTS idx_speed_share_results_mb_reported`,
    `DROP TABLE IF EXISTS speed_share_results_mb`,
  ],
  11: [
    `DROP TRIGGER IF EXISTS trg_user_reward_claim_award_mb`,
    `DROP TRIGGER IF EXISTS trg_user_experience_award_mb`,
    `DROP TABLE IF EXISTS user_reward_claims_mb`,
    `DROP TABLE IF EXISTS user_experience_awards_mb`,
    `ALTER TABLE users_mb DROP COLUMN experience_total`,
  ],
  12: [
    `PRAGMA defer_foreign_keys = ON`,
    `DROP TABLE IF EXISTS users_mb_new`,
    `CREATE TABLE users_mb_new (
      id INTEGER PRIMARY KEY,
      uid TEXT NOT NULL UNIQUE,
      nickname TEXT NOT NULL,
      status TEXT NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'banned')),
      email TEXT COLLATE NOCASE,
      password_hash TEXT NOT NULL DEFAULT '',
      created_at TEXT NOT NULL,
      created_day TEXT GENERATED ALWAYS AS (substr(created_at, 1, 10)) VIRTUAL
    )`,
    `INSERT INTO users_mb_new (
      id, uid, nickname, status, email, password_hash, created_at
    )
    SELECT
      id, uid, nickname, status, email, password_hash, created_at
    FROM users_mb`,
    `DROP TABLE users_mb`,
    `ALTER TABLE users_mb_new RENAME TO users_mb`,
    `CREATE INDEX IF NOT EXISTS idx_users_mb_created_at
      ON users_mb(created_at DESC)`,
    `CREATE INDEX IF NOT EXISTS idx_users_mb_created_day
      ON users_mb(created_day)`,
    `CREATE UNIQUE INDEX IF NOT EXISTS idx_users_mb_email
      ON users_mb(email)
      WHERE email IS NOT NULL AND email <> ''`,
    `PRAGMA defer_foreign_keys = OFF`,
  ],
  13: [
    `CREATE TABLE IF NOT EXISTS subscription_group_assignments_mb (
      group_id TEXT NOT NULL,
      user_id INTEGER NOT NULL,
      source_id TEXT NOT NULL,
      source_key TEXT NOT NULL,
      assigned_at INTEGER NOT NULL CHECK (assigned_at > 0),
      PRIMARY KEY (group_id, user_id),
      FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
    )`,
    `CREATE INDEX IF NOT EXISTS idx_subscription_group_assignments_capacity_mb
      ON subscription_group_assignments_mb(group_id, source_key, assigned_at)`,
  ],
  14: [
    `CREATE TABLE IF NOT EXISTS system_logs_mb (
      id INTEGER PRIMARY KEY,
      occurred_at TEXT NOT NULL,
      category TEXT NOT NULL CHECK (category IN ('request', 'outbound')),
      level TEXT NOT NULL CHECK (level IN ('info', 'warning', 'error')),
      request_id TEXT NOT NULL DEFAULT '',
      actor TEXT NOT NULL DEFAULT '',
      method TEXT NOT NULL DEFAULT '',
      path TEXT NOT NULL DEFAULT '',
      status INTEGER,
      duration_ms INTEGER,
      ip TEXT NOT NULL DEFAULT '',
      user_agent TEXT NOT NULL DEFAULT '',
      message TEXT NOT NULL,
      details TEXT NOT NULL DEFAULT ''
    )`,
    `CREATE INDEX IF NOT EXISTS idx_system_logs_mb_occurred
      ON system_logs_mb(occurred_at DESC, id DESC)`,
    `CREATE INDEX IF NOT EXISTS idx_system_logs_mb_category_occurred
      ON system_logs_mb(category, occurred_at DESC, id DESC)`,
  ],
  15: [
    `ALTER TABLE registration_codes_mb
      ADD COLUMN max_uses INTEGER NOT NULL DEFAULT 1 CHECK (max_uses BETWEEN 1 AND 1000)`,
    `ALTER TABLE registration_codes_mb
      ADD COLUMN use_count INTEGER NOT NULL DEFAULT 0 CHECK (use_count >= 0)`,
    REGISTRATION_CODE_USAGE_SCHEMA,
    REGISTRATION_CODE_USAGE_INDEX,
    REGISTRATION_CODE_USAGE_VALIDATE_TRIGGER,
    REGISTRATION_CODE_USAGE_COUNT_TRIGGER,
    // 旧版只保存 used_at，将历史已用注册码回填为第 1 次使用记录。
    `INSERT INTO registration_code_usages_mb (
      registration_code_id, use_number, user_id, uid, used_at
    )
    SELECT
      codes.id,
      1,
      codes.used_by_user_id,
      COALESCE(NULLIF(codes.used_by_uid, ''), users.uid, ''),
      codes.used_at
    FROM registration_codes_mb AS codes
    LEFT JOIN users_mb AS users ON users.id = codes.used_by_user_id
    WHERE codes.used_at IS NOT NULL`,
    `DROP INDEX IF EXISTS idx_registration_codes_mb_status`,
    `CREATE INDEX IF NOT EXISTS idx_registration_codes_mb_status
      ON registration_codes_mb(use_count, max_uses, created_at DESC, id DESC)`,
  ],
  16: [
    SYSTEM_LOG_PAYLOADS_SCHEMA_LEGACY,
    SYSTEM_LOG_PAYLOADS_INDEX,
  ],
  17: [
    `ALTER TABLE users_mb ADD COLUMN vip_expires_at TEXT`,
    VIP_ACTIVATION_CODE_SCHEMA,
    VIP_ACTIVATION_CODE_INDEX,
  ],
  18: [
    `ALTER TABLE users_mb ADD COLUMN identity_type TEXT NOT NULL DEFAULT 'unknown'
      CHECK (identity_type IN ('human', 'bot', 'unknown'))`,
  ],
  19: [
    `UPDATE users_mb SET identity_type = 'human'
      WHERE identity_type NOT IN ('human', 'bot')`,
  ],
  20: [
    ...USER_IP_LINKS_SCHEMA_STATEMENTS,
    `ALTER TABLE system_logs_mb ADD COLUMN user_uid TEXT NOT NULL DEFAULT ''`,
    `ALTER TABLE system_logs_mb ADD COLUMN device_id TEXT NOT NULL DEFAULT ''`,
    `ALTER TABLE system_logs_mb ADD COLUMN identity_source TEXT NOT NULL DEFAULT ''`,
    SYSTEM_LOG_USER_INDEX,
  ],
  21: [
    `ALTER TABLE system_logs_mb DROP COLUMN level`,
  ],
  22: [
    SYSTEM_LOG_REQUEST_INDEX,
  ],
  23: NOTIFICATION_SCHEMA_STATEMENTS,
  24: [SYSTEM_LOG_IP_INDEX],
  25: [CLIENT_SECURITY_REPORTS_SCHEMA, CLIENT_SECURITY_REPORTS_INDEX],
  26: [
    `ALTER TABLE users_mb ADD COLUMN registration_ip TEXT NOT NULL DEFAULT ''`,
  ],
  27: [
    `DROP TRIGGER IF EXISTS trg_users_ban_devices_mb`,
    `DROP TRIGGER IF EXISTS trg_users_unban_devices_mb`,
    `UPDATE device_bans_mb
       SET lifted_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
     WHERE reason = 'account_banned' AND lifted_at IS NULL`,
  ],
  28: [
    // Preserve device and ban records; remove data that belongs exclusively to guests.
    `DELETE FROM user_usage_mb WHERE user_id IN (SELECT id FROM users_mb WHERE email IS NULL OR trim(email) = '')`,
    `DELETE FROM user_ip_links_mb WHERE user_uid IN (SELECT uid FROM users_mb WHERE email IS NULL OR trim(email) = '')`,
    `DELETE FROM device_account_links_mb WHERE user_uid IN (SELECT uid FROM users_mb WHERE email IS NULL OR trim(email) = '')`,
    `DELETE FROM users_mb WHERE email IS NULL OR trim(email) = ''`,
    ...USER_EMAIL_REQUIRED_TRIGGERS,
  ],
  29: [
    `DROP INDEX IF EXISTS idx_subscription_group_assignments_capacity_mb`,
    `DROP TABLE IF EXISTS subscription_group_assignments_mb`,
  ],
  30: [
    // 删除已停用的蜜罐路径命中表及其索引。
    `DROP INDEX IF EXISTS idx_security_risk_rule_hits_mb_rule_time`,
    `DROP INDEX IF EXISTS idx_security_risk_rule_hits_mb_ip_time`,
    `DROP TABLE IF EXISTS security_risk_rule_hits_mb`,
  ],
  31: [...USER_SESSIONS_SCHEMA_STATEMENTS, ...API_RATE_LIMIT_SCHEMA_STATEMENTS],
  32: [
    ...USER_SESSION_LIFECYCLE_STATEMENTS,
    `DROP INDEX IF EXISTS idx_user_session_refresh_history_used`,
    SYSTEM_LOG_PAYLOADS_SCHEMA_LEGACY,
    SYSTEM_LOG_PAYLOADS_INDEX,
  ],
  // v33 保持原始挑战表结构，Session 快照列由 v34 迁移添加。
  33: [
    ...DEVICE_LOGIN_LIMIT_SCHEMA_STATEMENTS.slice(0, 3),
    `CREATE TABLE IF NOT EXISTS login_device_challenges_mb (
      challenge_hash TEXT PRIMARY KEY CHECK (length(challenge_hash) = 64),
      user_id INTEGER NOT NULL,
      device_id TEXT NOT NULL,
      password_hash TEXT NOT NULL,
      created_at TEXT NOT NULL,
      expires_at TEXT NOT NULL,
      used_at TEXT,
      FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
    )`,
    DEVICE_LOGIN_LIMIT_SCHEMA_STATEMENTS[4],
  ],
  34: [
    `ALTER TABLE login_device_challenges_mb ADD COLUMN session_snapshot TEXT NOT NULL DEFAULT '[]'`,
  ],
  35: [
    `ALTER TABLE system_logs_mb ADD COLUMN log_id TEXT NOT NULL DEFAULT ''`,
    `UPDATE system_logs_mb SET log_id = 'legacy-' || id WHERE log_id = ''`,
    `ALTER TABLE system_logs_mb ADD COLUMN host TEXT NOT NULL DEFAULT ''`,
    SYSTEM_LOG_LOG_ID_INDEX,
    // 旧详情仍按 request_id 保存，由独立迁移工具核实关联关系。
  ],
  37: [...LEGACY_CONFIGURATION_SCHEMA_STATEMENTS, ...CLIENT_TRANSPORT_SCHEMA_STATEMENTS],
  38: [
    // Historical two-part totals cannot be assigned to a device without inventing data.
    `DROP TABLE IF EXISTS user_ip_links_mb`,
    ...ACCOUNT_DEVICE_IP_STATS_SCHEMA_STATEMENTS,
    `CREATE INDEX IF NOT EXISTS idx_device_account_links_last_bound
      ON device_account_links_mb(last_bound_at DESC, device_row_id DESC)`,
    `DROP INDEX IF EXISTS idx_user_usage_mb_user_ended`,
    `DROP INDEX IF EXISTS idx_user_usage_mb_day_user`,
    `ALTER TABLE user_usage_mb RENAME TO user_usage_mb_v37`,
    `CREATE TABLE user_usage_mb (
      user_id INTEGER NOT NULL,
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
      FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
    )`,
    `INSERT INTO user_usage_mb (
      user_id, session_id, subscription_group_name, started_at, ended_at,
      reported_at, upload_bytes, download_bytes
    )
    SELECT user_id, session_id, subscription_group_name, started_at, ended_at,
      reported_at, upload_bytes, download_bytes
    FROM user_usage_mb_v37 WHERE user_id IS NOT NULL`,
    `DROP TABLE user_usage_mb_v37`,
    `CREATE INDEX IF NOT EXISTS idx_user_usage_mb_user_ended
      ON user_usage_mb(user_id, ended_at DESC)`,
    `CREATE INDEX IF NOT EXISTS idx_user_usage_mb_day_user
      ON user_usage_mb(usage_day, user_id)`,
  ],
  39: [
    `PRAGMA defer_foreign_keys = ON`,
    `DELETE FROM account_device_ip_stats_mb
      WHERE user_uid NOT IN (SELECT uid FROM users_mb)
         OR device_id NOT IN (SELECT device_id FROM user_devices_mb)`,
    `DELETE FROM device_account_links_mb
      WHERE user_uid NOT IN (SELECT uid FROM users_mb)`,
    `DROP TRIGGER IF EXISTS trg_user_sessions_revoke_device_switch_mb`,
    `DROP TRIGGER IF EXISTS trg_user_sessions_revoke_banned_mb`,
    `DROP TRIGGER IF EXISTS trg_user_sessions_revoke_password_mb`,
    `DROP TRIGGER IF EXISTS trg_user_sessions_revoke_device_ban_mb`,
    `DROP TRIGGER IF EXISTS trg_user_sessions_revoke_device_reban_mb`,
    `DROP TRIGGER IF EXISTS trg_user_sessions_record_refresh_mb`,
    `DROP TRIGGER IF EXISTS trg_user_sessions_replace_device_mb`,
    `DROP INDEX IF EXISTS idx_user_devices_mb_user_seen`,
    `DROP INDEX IF EXISTS idx_device_account_links_mb_user`,
    `DROP INDEX IF EXISTS idx_device_account_links_last_bound`,
    `DROP INDEX IF EXISTS idx_device_bans_mb_active`,
    `DROP INDEX IF EXISTS idx_account_device_ip_stats_ip`,
    `DROP INDEX IF EXISTS idx_account_device_ip_stats_device`,
    `DROP INDEX IF EXISTS idx_account_device_ip_stats_user`,
    `DROP INDEX IF EXISTS idx_user_sessions_mb_user_active`,
    `DROP INDEX IF EXISTS idx_user_sessions_mb_device_active`,
    `DROP INDEX IF EXISTS idx_user_sessions_mb_expiry`,
    `DROP INDEX IF EXISTS idx_user_sessions_mb_refresh_expiry`,
    `ALTER TABLE user_devices_mb RENAME TO user_devices_mb_v38`,
    `CREATE TABLE user_devices_mb (
      id INTEGER PRIMARY KEY,
      device_id TEXT NOT NULL UNIQUE,
      brand TEXT NOT NULL DEFAULT '',
      model TEXT NOT NULL DEFAULT '',
      android_version TEXT NOT NULL DEFAULT '',
      android_sdk INTEGER NOT NULL DEFAULT 0 CHECK (android_sdk BETWEEN 0 AND 1000),
      app_version TEXT NOT NULL DEFAULT '',
      first_seen_at TEXT NOT NULL,
      last_seen_at TEXT NOT NULL
    )`,
    `INSERT INTO user_devices_mb (
      id, device_id, brand, model, android_version, android_sdk, app_version, first_seen_at, last_seen_at
    ) SELECT id, device_id, brand, model, android_version, android_sdk, app_version, created_at, last_seen_at
      FROM user_devices_mb_v38`,
    `ALTER TABLE device_account_links_mb RENAME TO device_account_links_mb_v38`,
    `CREATE TABLE device_account_links_mb (
      id INTEGER PRIMARY KEY,
      device_row_id INTEGER NOT NULL,
      user_id INTEGER,
      user_uid TEXT NOT NULL,
      first_bound_at TEXT NOT NULL,
      last_bound_at TEXT NOT NULL,
      UNIQUE (device_row_id, user_uid),
      FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE,
      FOREIGN KEY (user_id) REFERENCES users_mb(id) ON DELETE CASCADE
    )`,
    `INSERT INTO device_account_links_mb (id, device_row_id, user_id, user_uid, first_bound_at, last_bound_at)
      SELECT l.id, l.device_row_id, u.id, l.user_uid, l.first_bound_at, l.last_bound_at
      FROM device_account_links_mb_v38 l
      JOIN users_mb u ON u.uid = l.user_uid
      JOIN user_devices_mb d ON d.id = l.device_row_id`,
    `DROP TABLE device_account_links_mb_v38`,
    `ALTER TABLE device_bans_mb RENAME TO device_bans_mb_v38`,
    `CREATE TABLE device_bans_mb (
      device_row_id INTEGER NOT NULL,
      source_uid TEXT NOT NULL,
      reason TEXT NOT NULL,
      banned_at TEXT NOT NULL,
      lifted_at TEXT,
      PRIMARY KEY (device_row_id, source_uid, reason),
      FOREIGN KEY (device_row_id) REFERENCES user_devices_mb(id) ON DELETE CASCADE
    )`,
    `INSERT INTO device_bans_mb SELECT * FROM device_bans_mb_v38`,
    `DROP TABLE device_bans_mb_v38`,
    `ALTER TABLE account_device_ip_stats_mb RENAME TO account_device_ip_stats_mb_v38`,
    `CREATE TABLE account_device_ip_stats_mb (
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
    )`,
    `INSERT INTO account_device_ip_stats_mb
      SELECT s.user_uid, s.device_id, s.ip, s.request_count, s.subscription_count,
        s.login_count, s.first_seen_at, s.last_seen_at
      FROM account_device_ip_stats_mb_v38 s
      JOIN users_mb u ON u.uid = s.user_uid
      JOIN user_devices_mb d ON d.device_id = s.device_id`,
    `DROP TABLE account_device_ip_stats_mb_v38`,
    `ALTER TABLE user_session_refresh_history_mb RENAME TO user_session_refresh_history_mb_v38`,
    `ALTER TABLE user_sessions_mb RENAME TO user_sessions_mb_v38`,
    `CREATE TABLE user_sessions_mb (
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
    )`,
    `INSERT INTO user_sessions_mb SELECT * FROM user_sessions_mb_v38`,
    `CREATE TABLE user_session_refresh_history_mb (
      session_id TEXT NOT NULL,
      token_hash TEXT NOT NULL UNIQUE,
      used_at TEXT NOT NULL,
      PRIMARY KEY (session_id, token_hash),
      FOREIGN KEY (session_id) REFERENCES user_sessions_mb(id) ON DELETE CASCADE
    )`,
    `INSERT INTO user_session_refresh_history_mb SELECT * FROM user_session_refresh_history_mb_v38`,
    `DROP TABLE user_session_refresh_history_mb_v38`,
    `DROP TABLE user_sessions_mb_v38`,
    `DROP TABLE user_devices_mb_v38`,
    `CREATE INDEX IF NOT EXISTS idx_device_account_links_mb_user
      ON device_account_links_mb(user_id, device_row_id) WHERE user_id IS NOT NULL`,
    `CREATE INDEX IF NOT EXISTS idx_device_account_links_last_bound
      ON device_account_links_mb(last_bound_at DESC, device_row_id DESC)`,
    `CREATE INDEX IF NOT EXISTS idx_device_bans_mb_active
      ON device_bans_mb(device_row_id) WHERE lifted_at IS NULL`,
    ...ACCOUNT_DEVICE_IP_STATS_SCHEMA_STATEMENTS.slice(1),
    ...USER_SESSIONS_SCHEMA_STATEMENTS,
    ...USER_SESSION_LIFECYCLE_STATEMENTS,
  ],
  40: [
    `ALTER TABLE client_security_reports_mb
      ADD COLUMN user_uid TEXT REFERENCES users_mb(uid) ON DELETE CASCADE`,
    `UPDATE client_security_reports_mb
        SET user_uid = COALESCE(
          (
            SELECT u.uid
              FROM user_devices_mb d
              JOIN user_sessions_mb s ON s.device_row_id = d.id
              JOIN users_mb u ON u.id = s.user_id
             WHERE d.device_id = client_security_reports_mb.device_id
             ORDER BY CASE WHEN s.revoked_at IS NULL
                                AND julianday(s.refresh_expires_at) > julianday('now')
                                AND julianday(s.absolute_expires_at) > julianday('now')
                           THEN 0 ELSE 1 END,
                      s.last_used_at DESC, s.id DESC
             LIMIT 1
          ),
          (
            SELECT l.user_uid
              FROM device_account_links_mb l
              JOIN user_devices_mb d ON d.id = l.device_row_id
             WHERE d.device_id = client_security_reports_mb.device_id
             ORDER BY l.last_bound_at DESC, l.id DESC
             LIMIT 1
          )
        )
      WHERE user_uid IS NULL`,
    CLIENT_SECURITY_REPORTS_DEVICE_INDEX,
    CLIENT_SECURITY_REPORTS_FINDING_INDEX,
  ],
  41: [
    `ALTER TABLE user_devices_mb
      ADD COLUMN last_security_status TEXT NOT NULL DEFAULT 'unknown'
        CHECK (last_security_status IN ('unknown', 'clean', 'flagged'))`,
    `ALTER TABLE user_devices_mb ADD COLUMN last_security_check_at TEXT`,
    ...SECURITY_POLICY_SCHEMA_STATEMENTS,
  ],
  42: [
    `ALTER TABLE app_update_settings RENAME TO app_update_settings_v41`,
    APP_UPDATE_SETTINGS_V42_SCHEMA,
    `INSERT INTO app_update_settings (
      id, latest_app_version, download_mode, direct_url, cdn_source_url,
      r2_base_url, local_file_base_url, cdn_proxy_sync_key, updated_at
    )
    SELECT id, latest_app_version, 'direct_url', app_download_url, '', '', '', '', updated_at
      FROM app_update_settings_v41`,
    `DROP TABLE app_update_settings_v41`,
  ],
  43: [
    `ALTER TABLE app_update_settings RENAME TO app_update_settings_v42`,
    APP_UPDATE_SETTINGS_V43_SCHEMA,
    `INSERT INTO app_update_settings (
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
      FROM app_update_settings_v42`,
    `DROP TABLE app_update_settings_v42`,
    `CREATE TABLE IF NOT EXISTS download_proxy_authorizations (
      id INTEGER PRIMARY KEY CHECK (id = 1),
      enabled INTEGER NOT NULL DEFAULT 0 CHECK (enabled IN (0, 1)),
      latest_app_version TEXT NOT NULL DEFAULT '',
      remote_source_url TEXT NOT NULL DEFAULT '',
      resource_id TEXT NOT NULL DEFAULT '',
      sync_key TEXT NOT NULL DEFAULT '',
      updated_at TEXT NOT NULL DEFAULT ''
    )`,
    `INSERT OR IGNORE INTO download_proxy_authorizations (id) VALUES (1)`,
  ],
  44: [
    "ALTER TABLE app_update_settings ADD COLUMN remote_app_version TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE app_update_settings ADD COLUMN cdn_proxy_pending_sync_key TEXT NOT NULL DEFAULT ''",
    "UPDATE app_update_settings SET remote_app_version = latest_app_version WHERE resource_mode = 'remote'",
  ],
  45: [
    `ALTER TABLE app_update_settings ADD COLUMN resource_source TEXT
       CHECK (resource_source IS NULL OR resource_source IN ('remote_url', 'r2', 'local_file'))`,
    `ALTER TABLE app_update_settings ADD COLUMN distribution_strategy TEXT NOT NULL DEFAULT 'direct'
       CHECK (distribution_strategy IN ('direct', 'cdn_proxy'))`,
    "ALTER TABLE app_update_settings ADD COLUMN managed_object_identity TEXT NOT NULL DEFAULT ''",
    `UPDATE app_update_settings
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
              WHEN resource_mode = 'remote' AND cdn_enabled = 1 THEN 'cdn_proxy' ELSE 'direct' END,
            migration_status = CASE
              WHEN resource_mode = 'managed' AND NOT (
                COALESCE(json_extract(CASE WHEN json_valid(migration_legacy_json) THEN migration_legacy_json ELSE '{}' END,
                  '$.downloadMode'), '') IN ('r2', 'local_file')
              ) THEN 'resource_source_migration_pending'
              ELSE migration_status END`,
    `ALTER TABLE download_proxy_authorizations ADD COLUMN resource_source TEXT NOT NULL DEFAULT 'remote_url'
       CHECK (resource_source IN ('remote_url', 'r2', 'local_file'))`,
    "ALTER TABLE download_proxy_authorizations ADD COLUMN resource_identity TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE download_proxy_authorizations ADD COLUMN resource_sha256 TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE download_proxy_authorizations ADD COLUMN source_etag TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE download_proxy_authorizations ADD COLUMN source_last_modified TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE download_proxy_authorizations ADD COLUMN source_size INTEGER NOT NULL DEFAULT 0",
  ],
};

export function usersDb(env: Env) {
  if (!env.USERS_DB) throw new Error("Missing database USERS_DB");
  return env.USERS_DB;
}

export async function readUserSchemaVersion(db: Database) {
  try {
    const schema = await db.prepare(
      "SELECT version FROM app_schema_mb WHERE component = 'users'",
    ).first<{ version: number }>();
    return schema?.version ?? null;
  } catch (error) {
    const message = String(error instanceof Error ? error.message : error);
    if (!/no such table[^]*app_schema_mb/i.test(message)) throw error;
    return null;
  }
}

export async function initializeUserSchemaDatabase(db: Database) {
  await restoreUsageCompatibilityColumns(db);

  const currentVersion = await readUserSchemaVersion(db);
  if (currentVersion !== null) {
    let version = Number(currentVersion);
    if (!Number.isInteger(version) || version < 1 || version > USER_SCHEMA_VERSION) {
      throw new Error("users_db_schema_version_mismatch");
    }
    for (let nextVersion = version + 1; nextVersion <= USER_SCHEMA_VERSION; nextVersion += 1) {
      let statements = USER_SCHEMA_MIGRATIONS[nextVersion] || [];
      if (nextVersion === 42) {
        const table = await db.prepare("PRAGMA table_info(app_update_settings)").all<{ name: string }>();
        const columns = new Set((table.results || []).map((row) => String(row.name || "")));
        // A database initialized from a newer schema snapshot can carry an older marker.
        if (columns.has("resource_source") || columns.has("resource_mode") || columns.has("download_mode")) statements = [];
        else if (!columns.has("app_download_url")) throw new Error("app_update_settings_schema_invalid");
      }
      if (nextVersion === 43) {
        const table = await db.prepare("PRAGMA table_info(app_update_settings)").all<{ name: string }>();
        const columns = new Set((table.results || []).map((row) => String(row.name || "")));
        if (columns.has("resource_source") || columns.has("resource_mode")) statements = [
          `CREATE TABLE IF NOT EXISTS download_proxy_authorizations (
            id INTEGER PRIMARY KEY CHECK (id = 1),
            enabled INTEGER NOT NULL DEFAULT 0 CHECK (enabled IN (0, 1)),
            latest_app_version TEXT NOT NULL DEFAULT '',
            remote_source_url TEXT NOT NULL DEFAULT '',
            resource_id TEXT NOT NULL DEFAULT '',
            sync_key TEXT NOT NULL DEFAULT '',
            updated_at TEXT NOT NULL DEFAULT ''
          )`,
          "INSERT OR IGNORE INTO download_proxy_authorizations (id) VALUES (1)",
        ];
        else if (!columns.has("download_mode")) throw new Error("app_update_settings_schema_invalid");
      }
      if (nextVersion === 44) {
        const table = await db.prepare("PRAGMA table_info(app_update_settings)").all<{ name: string }>();
        const columns = new Set((table.results || []).map((row) => row.name));
        // Earlier schema.sql snapshots could label a fresh database with an older version.
        statements = statements.filter((statement) => {
          if (statement.startsWith("UPDATE app_update_settings") && !columns.has("resource_mode")) return false;
          const addedColumn = /ADD COLUMN (\w+)/.exec(statement)?.[1];
          return !addedColumn || !columns.has(addedColumn);
        });
      }
      if (nextVersion === 45) {
        const updateTable = await db.prepare("PRAGMA table_info(app_update_settings)").all<{ name: string }>();
        const updateColumns = new Set((updateTable.results || []).map((row) => row.name));
        const proxyTable = await db.prepare("PRAGMA table_info(download_proxy_authorizations)").all<{ name: string }>();
        const proxyColumns = new Set((proxyTable.results || []).map((row) => row.name));
        statements = statements.filter((statement) => {
          if (statement.startsWith("UPDATE app_update_settings") && !updateColumns.has("resource_mode")) return false;
          const table = statement.includes("download_proxy_authorizations") ? proxyColumns : updateColumns;
          const addedColumn = /ADD COLUMN (\w+)/.exec(statement)?.[1];
          return !addedColumn || !table.has(addedColumn);
        });
      }
      await db.batch([
        ...statements.map((statement) => db.prepare(statement)),
        db.prepare("UPDATE app_schema_mb SET version = ?, applied_at = ? WHERE component = 'users' AND version = ?")
          .bind(nextVersion, beijingTimestamp(), version),
      ]);
      version = nextVersion;
    }
    return version;
  }

  const existing = await db.prepare(
    `SELECT name FROM sqlite_schema
     WHERE type = 'table' AND name IN (
       'users_mb',
       'user_devices_mb',
       'device_account_links_mb',
       'device_bans_mb',
       'user_usage_mb'
     )
     LIMIT 1`,
  ).first<{ name: string }>();
  if (existing) {
    throw new Error("users_db_unversioned_schema_detected");
  }

  await db.batch(
    USER_SCHEMA_STATEMENTS.map((statement) => db.prepare(statement)),
  );
  const initialized = await db.prepare(
    "SELECT version FROM app_schema_mb WHERE component = 'users'",
  ).first<{ version: number }>();
  if (!initialized || Number(initialized.version) !== USER_SCHEMA_VERSION) {
    throw new Error("users_db_initialization_failed");
  }
  return Number(initialized.version);
}

async function restoreUsageCompatibilityColumns(db: Database) {
  const tableInfo = await db.prepare("PRAGMA table_info(user_usage_mb)").all<{ name: string }>();
  const columns = new Set((tableInfo.results || []).map((row) => String(row.name || "")));
  if (columns.size === 0) return;

  const statements = [];
  if (!columns.has("subscription_group_name")) {
    statements.push(
      "ALTER TABLE user_usage_mb ADD COLUMN subscription_group_name TEXT NOT NULL DEFAULT ''",
    );
  }
  if (!columns.has("reported_at")) {
    statements.push(
      "ALTER TABLE user_usage_mb ADD COLUMN reported_at TEXT NOT NULL DEFAULT ''",
    );
  }
  if (statements.length > 0) {
    await db.batch(statements.map((statement) => db.prepare(statement)));
  }
}
