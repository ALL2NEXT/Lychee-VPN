-- Migrate USERS_DB v39 to account-attributed client security reports.
ALTER TABLE client_security_reports_mb
  ADD COLUMN user_uid TEXT REFERENCES users_mb(uid) ON DELETE CASCADE;

UPDATE client_security_reports_mb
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
 WHERE user_uid IS NULL;

CREATE INDEX idx_client_security_reports_device_status_mb
  ON client_security_reports_mb(device_id, status, last_reported_at DESC, id DESC);

CREATE INDEX idx_client_security_reports_finding_device_mb
  ON client_security_reports_mb(finding_code, device_id);

UPDATE app_schema_mb
   SET version = 40, applied_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
 WHERE component = 'users' AND version = 39;
