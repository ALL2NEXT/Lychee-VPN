import type { Env } from "../../infrastructure/runtime/env.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { cleanText } from "../../shared/values.ts";
import type { AuthContext } from "../session/index.ts";
import { normalizeReportTimestamp, reportBytes } from "./traffic.domain.ts";
import { writeTrafficReport } from "./traffic.repository.ts";

export async function reportTraffic(env: Env, auth: AuthContext, body: Record<string, unknown>) {
  const sessionId = cleanText(body && body.sessionId).slice(0, 128);
  if (!sessionId) return { ok: false, error: "invalid_report" } as const;

  const now = new Date();
  const endedAt = normalizeReportTimestamp(body && body.endedAt, beijingTimestamp(now));
  const startedAt = normalizeReportTimestamp(body && body.startedAt, endedAt);
  if (
    !startedAt ||
    !endedAt ||
    Date.parse(startedAt) > Date.parse(endedAt) ||
    Date.parse(endedAt) > now.getTime() + 5 * 60 * 1000
  ) {
    return { ok: false, error: "invalid_report_time" } as const;
  }

  const stored = await writeTrafficReport(usersDb(env), {
    userId: auth.userId,
    sessionId,
    groupName: cleanText(body.subscriptionGroupName).slice(0, 200),
    startedAt,
    endedAt,
    reportedAt: beijingTimestamp(now),
    uploadBytes: reportBytes(body.uploadBytes, body.uploadMb),
    downloadBytes: reportBytes(body.downloadBytes, body.downloadMb),
  });
  return { ok: true, stored } as const;
}
