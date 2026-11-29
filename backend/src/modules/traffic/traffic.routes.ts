import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { normalizeAccountId } from "../account/account.domain.ts";
import { reportBytes } from "../../shared/traffic-bytes.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { resolveDeviceIdentity } from "../account/device/device.repository.ts";
import { readUser } from "../account/account.repository.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { cleanText } from "../../shared/values.ts";
import { beijingTimestamp, normalizeReportTimestamp } from "../../shared/time.ts";

export async function handleTrafficReport(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeAccountId(body && body.deviceId);
  const sessionId = cleanText(body && body.sessionId).slice(0, 128);
  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity || !sessionId) return json({ ok: false, error: "invalid_report" }, 400);

  const user = await readUser(env, identity.userId);
  if (!user) return json({ ok: false, error: "account_not_found" }, 404);
  if (user.accountType === "banned") {
    return json({ ok: false, error: "account_banned" }, 403);
  }

  const now = new Date();
  const endedAt = normalizeReportTimestamp(body && body.endedAt, beijingTimestamp(now));
  const startedAt = normalizeReportTimestamp(body && body.startedAt, endedAt);
  if (
    !startedAt ||
    !endedAt ||
    Date.parse(startedAt) > Date.parse(endedAt) ||
    Date.parse(endedAt) > now.getTime() + 5 * 60 * 1000
  ) {
    return json({ ok: false, error: "invalid_report_time" }, 400);
  }

  const db = usersDb(env);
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
    identity.userId,
    sessionId,
    cleanText(body && body.subscriptionGroupName).slice(0, 200),
    startedAt,
    endedAt,
    beijingTimestamp(now),
    reportBytes(body && body.uploadBytes, body && body.uploadMb),
    reportBytes(body && body.downloadBytes, body && body.downloadMb),
  ).run();
  return json({ ok: true, stored: Number(stored.meta && stored.meta.changes) > 0 });
}
