import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
const db = new DatabaseSync(":memory:");
db.exec(readFileSync("schema.sql","utf8"));
db.exec(readFileSync("migrations/activity/0002_activity.sql","utf8"));
db.exec(`PRAGMA foreign_keys=OFF;
  WITH RECURSIVE n(i) AS (VALUES(0) UNION ALL SELECT i+1 FROM n WHERE i<49999)
  INSERT INTO account_device_ip_relations_mb SELECT i%500,(i/500)%10,i%997,0,i,1,1,0 FROM n;
  ANALYZE account_device_ip_relations_mb;
  PRAGMA foreign_keys=ON;`);
const plans = [
  "SELECT * FROM account_device_ip_relations_mb WHERE user_id=1 AND device_id=2",
  "SELECT * FROM account_device_ip_relations_mb WHERE device_id=2 AND ip_id=3",
  "SELECT * FROM account_device_ip_relations_mb WHERE ip_id=3 AND user_id=1",
  "SELECT * FROM relation_details WHERE ip='192.0.2.1'",
  "SELECT count(DISTINCT device_row_id) FROM user_sessions_mb WHERE user_id=1 AND revoked_at IS NULL AND absolute_expires_at>0 AND refresh_expires_at>0",
  "DELETE FROM user_sessions_mb WHERE refresh_expires_at<=1 OR absolute_expires_at<=1",
  "SELECT * FROM activity_events_mb WHERE uid='a' AND occurred_at>=0 ORDER BY occurred_at DESC,id DESC LIMIT 51",
  "SELECT * FROM security_events_mb WHERE state='pending' ORDER BY last_seen_at DESC,id DESC LIMIT 51",
  "SELECT 1 FROM security_events_mb WHERE bucket='b'",
  "DELETE FROM activity_events_mb WHERE occurred_at<1",
  "DELETE FROM security_events_mb WHERE last_seen_at<1",
  "DELETE FROM account_device_ip_relations_mb WHERE last_seen_at<1",
  "SELECT * FROM security_rules_mb WHERE enabled=1",
];
for (const sql of plans) {
  console.log(sql);
  for (const {detail} of db.prepare("EXPLAIN QUERY PLAN "+sql).all()) console.log("  "+detail);
}
db.close();
