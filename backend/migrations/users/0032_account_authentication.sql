-- Users schema 31 to 32. The Worker and Linux entry points apply these statements as one database batch.

-- Existing business rows are preserved. Any session without a stored device key is revoked.

CREATE TABLE IF NOT EXISTS auth_device_keys_mb (
    device_row_id INTEGER PRIMARY KEY REFERENCES user_devices_mb(id) ON DELETE CASCADE,
    thumbprint TEXT NOT NULL UNIQUE,
    public_jwk TEXT NOT NULL,
    bound_at TEXT NOT NULL
  );

CREATE TRIGGER IF NOT EXISTS trg_auth_revoke_key_change_mb
   AFTER UPDATE OF thumbprint ON auth_device_keys_mb WHEN NEW.thumbprint <> OLD.thumbprint
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = NEW.bound_at, revoke_reason = 'device_key_changed'
     WHERE device_row_id = NEW.device_row_id AND revoked_at IS NULL;
     INSERT INTO auth_events_mb (user_id, device_id, event, occurred_at)
     SELECT user_id, device_id, 'device_key_changed', NEW.bound_at FROM user_devices_mb WHERE id = NEW.device_row_id;
   END;

CREATE TRIGGER IF NOT EXISTS trg_auth_revoke_key_delete_mb
   AFTER DELETE ON auth_device_keys_mb
   BEGIN
     UPDATE user_sessions_mb SET revoked_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), revoke_reason = 'device_key_removed'
     WHERE device_row_id = OLD.device_row_id AND revoked_at IS NULL;
   END;

CREATE TABLE IF NOT EXISTS auth_challenges_mb (
    nonce_hash TEXT PRIMARY KEY,
    purpose TEXT NOT NULL CHECK (purpose IN ('login', 'register')),
    email_hash TEXT NOT NULL,
    device_id TEXT NOT NULL,
    expires_at INTEGER NOT NULL
  );

CREATE INDEX IF NOT EXISTS idx_auth_challenges_expiry_mb ON auth_challenges_mb(expires_at);

CREATE TABLE IF NOT EXISTS auth_request_proofs_mb (
    thumbprint TEXT NOT NULL,
    jti TEXT NOT NULL,
    operation_id TEXT NOT NULL,
    expires_at INTEGER NOT NULL,
    PRIMARY KEY (thumbprint, jti)
  );

CREATE INDEX IF NOT EXISTS idx_auth_request_proofs_expiry_mb ON auth_request_proofs_mb(expires_at);

CREATE TABLE IF NOT EXISTS auth_verified_emails_mb (
    user_id INTEGER PRIMARY KEY REFERENCES users_mb(id) ON DELETE CASCADE,
    email TEXT NOT NULL COLLATE NOCASE,
    verified_at TEXT NOT NULL
  );

CREATE TABLE IF NOT EXISTS auth_email_codes_mb (
    email TEXT NOT NULL COLLATE NOCASE,
    purpose TEXT NOT NULL CHECK (purpose IN ('register', 'verify', 'reset')),
    user_id INTEGER REFERENCES users_mb(id) ON DELETE CASCADE,
    code_hash TEXT NOT NULL,
    expires_at INTEGER NOT NULL,
    PRIMARY KEY (email, purpose),
    CHECK ((purpose = 'register' AND user_id IS NULL) OR (purpose <> 'register' AND user_id IS NOT NULL))
  );

CREATE INDEX IF NOT EXISTS idx_auth_email_codes_expiry_mb ON auth_email_codes_mb(expires_at);

CREATE INDEX IF NOT EXISTS idx_auth_email_codes_user_mb ON auth_email_codes_mb(user_id) WHERE user_id IS NOT NULL;

CREATE TRIGGER IF NOT EXISTS trg_auth_clear_password_reset_code_mb
   AFTER UPDATE OF password_hash ON users_mb WHEN NEW.password_hash <> OLD.password_hash
   BEGIN
     DELETE FROM auth_email_codes_mb WHERE email = NEW.email AND purpose = 'reset';
   END;

CREATE TRIGGER IF NOT EXISTS trg_auth_unverify_email_mb
   AFTER UPDATE OF email ON users_mb WHEN NEW.email <> OLD.email COLLATE NOCASE
   BEGIN
     DELETE FROM auth_verified_emails_mb WHERE user_id = NEW.id;
     DELETE FROM auth_email_codes_mb WHERE email = OLD.email OR email = NEW.email;
     UPDATE user_sessions_mb SET revoked_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), revoke_reason = 'email_changed'
     WHERE user_id = NEW.id AND revoked_at IS NULL;
   END;

CREATE TABLE IF NOT EXISTS auth_events_mb (
    id INTEGER PRIMARY KEY,
    user_id INTEGER REFERENCES users_mb(id) ON DELETE SET NULL,
    device_id TEXT NOT NULL DEFAULT '',
    session_id TEXT,
    event TEXT NOT NULL,
    occurred_at TEXT NOT NULL
  );

CREATE INDEX IF NOT EXISTS idx_auth_events_user_mb ON auth_events_mb(user_id, occurred_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_auth_events_device_mb ON auth_events_mb(device_id, occurred_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_auth_events_time_mb ON auth_events_mb(occurred_at);

CREATE TRIGGER IF NOT EXISTS trg_auth_audit_session_revoke_mb
   AFTER UPDATE OF revoked_at ON user_sessions_mb
   WHEN OLD.revoked_at IS NULL AND NEW.revoked_at IS NOT NULL
     AND NEW.revoke_reason NOT IN ('session_replaced', 'unbound_session', 'device_key_changed')
   BEGIN
     INSERT INTO auth_events_mb (user_id, device_id, session_id, event, occurred_at)
     SELECT NEW.user_id, device_id, NEW.id, NEW.revoke_reason, NEW.revoked_at FROM user_devices_mb WHERE id = NEW.device_row_id;
   END;

UPDATE user_sessions_mb
     SET revoked_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), revoke_reason = 'unbound_session'
     WHERE revoked_at IS NULL AND NOT EXISTS (
       SELECT 1 FROM auth_device_keys_mb k WHERE k.device_row_id = user_sessions_mb.device_row_id
     );

UPDATE app_schema_mb SET version = 32, applied_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE component = 'users' AND version = 31;
