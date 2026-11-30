import type { Env } from "../../infrastructure/runtime/env.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { cleanText } from "../../shared/values.ts";
import { readUser } from "../account/index.ts";
import { resolveDeviceIdentity } from "../device/index.ts";
import { normalizeReportTimestamp, reportBytes } from "./traffic.domain.ts";
import { writeTrafficReport } from "./traffic.repository.ts";

export async function reportTraffic(env: Env, deviceId: string, body: Record<string, unknown>) {
  const sessionId = cleanText(body && body.sessionId).slice(0, 128);
  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity || !sessionId) return { ok: false, error: "invalid_report" } as const;

  const user = await readUser(env, identity.userId);
  if (!user) return { ok: false, error: "account_not_found" } as const;
  if (user.accountType === "banned") {
    return { ok: false, error: "account_banned" } as const;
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
    return { ok: false, error: "invalid_report_time" } as const;
  }

  const stored = await writeTrafficReport(usersDb(env), {
    userId: identity.userId,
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
