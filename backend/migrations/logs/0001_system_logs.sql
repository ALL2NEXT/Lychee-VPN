CREATE TABLE system_logs_mb (
  id INTEGER PRIMARY KEY,
  log_id TEXT NOT NULL UNIQUE CHECK (log_id <> ''),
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

CREATE INDEX idx_system_logs_mb_occurred ON system_logs_mb(occurred_at DESC, id DESC);
CREATE INDEX idx_system_logs_mb_category_occurred ON system_logs_mb(category, occurred_at DESC, id DESC);
CREATE INDEX idx_system_logs_mb_request_id ON system_logs_mb(request_id);
CREATE INDEX idx_system_logs_mb_user_occurred ON system_logs_mb(user_uid, occurred_at DESC, id DESC) WHERE user_uid <> '';
CREATE INDEX idx_system_logs_mb_endpoint_occurred ON system_logs_mb(category, path, method, occurred_at DESC);

CREATE TABLE system_log_payload_parts_mb (
  log_id TEXT NOT NULL REFERENCES system_logs_mb(log_id) ON DELETE CASCADE,
  occurred_at TEXT NOT NULL,
  part_index INTEGER NOT NULL CHECK (part_index >= 0),
  part_count INTEGER NOT NULL CHECK (part_count > part_index),
  content TEXT NOT NULL,
  PRIMARY KEY (log_id, part_index)
);

CREATE TABLE system_log_settings_mb (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  recording_enabled INTEGER NOT NULL DEFAULT 1 CHECK (recording_enabled IN (0, 1)),
  details_enabled INTEGER NOT NULL DEFAULT 1 CHECK (details_enabled IN (0, 1)),
  schedule_enabled INTEGER NOT NULL DEFAULT 0 CHECK (schedule_enabled IN (0, 1)),
  start_time TEXT NOT NULL DEFAULT '00:00',
  end_time TEXT NOT NULL DEFAULT '23:59',
  retention_days INTEGER NOT NULL DEFAULT 30 CHECK (retention_days > 0),
  CHECK (schedule_enabled = 0 OR start_time <> end_time)
);
INSERT INTO system_log_settings_mb (id) VALUES (1);

CREATE TABLE system_log_categories_mb (
  category TEXT PRIMARY KEY NOT NULL CHECK (category IN ('request', 'outbound')),
  enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
  request_url INTEGER NOT NULL DEFAULT 0 CHECK (request_url IN (0, 1)),
  request_headers INTEGER NOT NULL DEFAULT 0 CHECK (request_headers IN (0, 1)),
  request_body INTEGER NOT NULL DEFAULT 0 CHECK (request_body IN (0, 1)),
  response_headers INTEGER NOT NULL DEFAULT 0 CHECK (response_headers IN (0, 1)),
  response_body INTEGER NOT NULL DEFAULT 0 CHECK (response_body IN (0, 1))
);
INSERT INTO system_log_categories_mb (category) VALUES ('request'), ('outbound');

CREATE TABLE system_log_endpoint_rules_mb (
  rule_key TEXT PRIMARY KEY NOT NULL,
  category TEXT NOT NULL REFERENCES system_log_categories_mb(category),
  enabled INTEGER NOT NULL CHECK (enabled IN (0, 1)),
  template_segments INTEGER CHECK (template_segments > 0),
  rule_order INTEGER NOT NULL CHECK (rule_order >= 0)
);
CREATE INDEX idx_system_log_rules_category ON system_log_endpoint_rules_mb(category, template_segments);
CREATE INDEX idx_system_log_rules_order ON system_log_endpoint_rules_mb(rule_order);
