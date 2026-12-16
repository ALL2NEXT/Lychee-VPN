CREATE TABLE activity_events_mb (
 id INTEGER PRIMARY KEY, request_id TEXT NOT NULL UNIQUE, uid TEXT, device TEXT, ip TEXT,
 action TEXT NOT NULL, path TEXT NOT NULL, result TEXT NOT NULL, status INTEGER NOT NULL, occurred_at INTEGER NOT NULL
);
CREATE TABLE security_events_mb (
 id INTEGER PRIMARY KEY AUTOINCREMENT, rule_id TEXT NOT NULL, request_id TEXT NOT NULL, uid TEXT, device TEXT, ip TEXT,
 kind TEXT NOT NULL, risk TEXT NOT NULL, path TEXT NOT NULL, strategy TEXT NOT NULL,
 hits INTEGER NOT NULL DEFAULT 1, first_seen_at INTEGER NOT NULL, last_seen_at INTEGER NOT NULL,
 state TEXT NOT NULL DEFAULT 'pending', summary TEXT NOT NULL, bucket TEXT NOT NULL UNIQUE
);
CREATE TABLE security_rules_mb (
 id TEXT PRIMARY KEY, name TEXT NOT NULL, enabled INTEGER NOT NULL CHECK(enabled IN(0,1)),
 risk TEXT NOT NULL CHECK(risk IN('low','medium','high')), dimension TEXT NOT NULL,
 threshold INTEGER NOT NULL CHECK(threshold>0), window_ms INTEGER NOT NULL CHECK(window_ms>0),
 strategy TEXT NOT NULL CHECK(strategy IN('record','limit','reject')),
 parameters TEXT NOT NULL DEFAULT '{}' CHECK(json_valid(parameters)), updated_at INTEGER NOT NULL
);
CREATE INDEX activity_events_mb_time ON activity_events_mb(occurred_at DESC,id DESC);
CREATE INDEX activity_events_mb_uid ON activity_events_mb(uid,occurred_at DESC,id DESC);
CREATE INDEX activity_events_mb_device ON activity_events_mb(device,occurred_at DESC,id DESC);
CREATE INDEX activity_events_mb_ip ON activity_events_mb(ip,occurred_at DESC,id DESC);
CREATE INDEX activity_events_mb_action ON activity_events_mb(action,occurred_at DESC,id DESC);
CREATE INDEX activity_events_mb_result ON activity_events_mb(result,occurred_at DESC,id DESC);
CREATE INDEX security_events_mb_time ON security_events_mb(last_seen_at DESC,id DESC);
CREATE INDEX security_events_mb_uid ON security_events_mb(uid,last_seen_at DESC,id DESC);
CREATE INDEX security_events_mb_device ON security_events_mb(device,last_seen_at DESC,id DESC);
CREATE INDEX security_events_mb_ip ON security_events_mb(ip,last_seen_at DESC,id DESC);
CREATE INDEX security_events_mb_kind ON security_events_mb(kind,last_seen_at DESC,id DESC);
CREATE INDEX security_events_mb_state ON security_events_mb(state,last_seen_at DESC,id DESC);
CREATE INDEX security_events_mb_request_id ON security_events_mb(request_id,last_seen_at DESC,id DESC);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('malformed','非法格式',1,'medium','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('integrity','协议完整性校验失败',1,'high','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('replay','请求重放',1,'high','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('parameter','非法参数',1,'medium','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('device','设备身份异常',1,'medium','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('environment','环境异常',1,'medium','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('banned','封禁访问',1,'high','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('token','令牌无效',1,'medium','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('unauthorized','未授权访问',1,'medium','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('login_failure','高频登录失败',1,'medium','ip_path',5,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('brute_force','疑似暴力破解',1,'high','ip_path',12,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('register','高频注册',1,'medium','ip_path',8,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('frequency','接口高频访问',1,'medium','ip_path',180,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('malicious','异常构造请求',1,'medium','ip_path',1,60000,'record',unixepoch()*1000);
INSERT INTO security_rules_mb(id,name,enabled,risk,dimension,threshold,window_ms,strategy,updated_at) VALUES('rate_limit','触发基础限流',1,'medium','ip_path',1,60000,'record',unixepoch()*1000);
