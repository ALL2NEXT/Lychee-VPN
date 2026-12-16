-- Preserve legacy inline data until offline verification of the snapshot import.
CREATE TABLE migration_subscription_content AS SELECT id,content,content_key FROM subscription_sources WHERE content<>'' OR content_key<>'';
ALTER TABLE subscription_sources DROP COLUMN content;
ALTER TABLE subscription_sources DROP COLUMN content_key;
DROP TABLE subscription_store_meta;
