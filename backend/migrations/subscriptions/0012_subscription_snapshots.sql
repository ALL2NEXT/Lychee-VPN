CREATE TABLE subscription_catalog (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  revision INTEGER NOT NULL DEFAULT 0 CONSTRAINT subscription_catalog_revision CHECK (revision >= 0),
  updated_at TEXT NOT NULL DEFAULT ''
);
INSERT INTO subscription_catalog (id) VALUES (1);

CREATE TABLE subscription_versions (
  source_id TEXT PRIMARY KEY NOT NULL,
  version INTEGER NOT NULL CHECK (version BETWEEN 0 AND 9007199254740991)
);

CREATE TABLE subscription_bodies (
  source_id TEXT PRIMARY KEY NOT NULL REFERENCES subscription_sources(id) ON DELETE CASCADE,
  content_hash TEXT NOT NULL CHECK (length(content_hash) = 64),
  byte_count INTEGER NOT NULL CHECK (byte_count BETWEEN 0 AND 2097152),
  part_count INTEGER NOT NULL CHECK (part_count BETWEEN 1 AND 3),
  UNIQUE (source_id, content_hash)
);

CREATE TABLE subscription_body_parts (
  source_id TEXT NOT NULL,
  content_hash TEXT NOT NULL,
  part_index INTEGER NOT NULL CHECK (part_index BETWEEN 0 AND 2),
  content TEXT NOT NULL CHECK (length(CAST(content AS BLOB)) <= 1048576),
  PRIMARY KEY (source_id, content_hash, part_index),
  FOREIGN KEY (source_id, content_hash) REFERENCES subscription_bodies(source_id, content_hash) ON DELETE CASCADE
);

CREATE TABLE subscription_refresh_leases (
  source_id TEXT PRIMARY KEY NOT NULL REFERENCES subscription_sources(id) ON DELETE CASCADE,
  owner TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE TRIGGER subscription_source_cache_delete
AFTER DELETE ON subscription_sources
BEGIN
  DELETE FROM subscription_runtime_cache WHERE source_id = OLD.id;
END;
