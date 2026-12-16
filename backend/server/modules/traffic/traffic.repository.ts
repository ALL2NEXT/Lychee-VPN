import type { Database } from "../../infrastructure/storage/contracts.ts";

export async function writeTrafficReport(db: Database, report: {
  userId: number;
  sessionId: string;
  groupName: string;
  startedAt: string;
  endedAt: string;
  reportedAt: string;
  uploadBytes: number;
  downloadBytes: number;
}) {
  const stored = await db.prepare(
    `INSERT INTO user_usage_mb
         (user_id, session_id, subscription_group_name, started_at, ended_at,
          reported_at, upload_bytes, download_bytes)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(user_id, session_id) DO UPDATE SET
           subscription_group_name = CASE
             WHEN excluded.subscription_group_name <> ''
             THEN excluded.subscription_group_name
             ELSE user_usage_mb.subscription_group_name END,
           ended_at = MAX(user_usage_mb.ended_at, excluded.ended_at),
           reported_at = excluded.reported_at,
           upload_bytes = MAX(user_usage_mb.upload_bytes, excluded.upload_bytes),
           download_bytes = MAX(user_usage_mb.download_bytes, excluded.download_bytes)`,
  ).bind(
    report.userId, report.sessionId, report.groupName, Date.parse(report.startedAt), Date.parse(report.endedAt),
    Date.parse(report.reportedAt), report.uploadBytes, report.downloadBytes,
  ).run();
  return Number(stored.meta?.changes) > 0;
}
