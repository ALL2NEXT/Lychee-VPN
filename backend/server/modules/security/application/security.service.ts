import type { Env } from "../../../infrastructure/runtime/env.ts";
import { usersDb } from "../../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { cleanText } from "../../../shared/values.ts";
import type { AuthContext } from "../../session/index.ts";
import type { ClientReportFilters } from "../repository/security.types.ts";
import {
  dismissReport, findReportedDevice, findSecurityReport, readClientReports, readSecurityAccounts,
  reviewDeviceClientReports, writeClientReport, writeManagedDeviceBans,
} from "../repository/security.repository.ts";
import { readUserIpLinks } from "../repository/user-ip.repository.ts";

export { readUserIpLinks };

export async function submitSecurityReport(env: Env, auth: AuthContext, codes: string[]) {
  const reportedAt = beijingTimestamp();
  await writeClientReport(usersDb(env), auth.uid, auth.deviceId, codes, reportedAt);
  return { ok: true, acceptedCount: codes.length } as const;
}

export async function listClientReports(env: Env, filters: ClientReportFilters) {
  const result = await readClientReports(usersDb(env), filters);
  const totalPages = Math.ceil(result.totalCount / filters.limit);
  return {
    ok: true,
    devices: result.devices,
    page: Math.floor(filters.offset / filters.limit) + 1,
    limit: filters.limit,
    offset: filters.offset,
    totalCount: result.totalCount,
    totalPages,
    hasPrevious: filters.offset > 0,
    hasNext: filters.offset + filters.limit < result.totalCount,
    generatedAt: beijingTimestamp(),
  };
}

export async function listSecurityAccounts(env: Env) {
  const accounts = await readSecurityAccounts(usersDb(env));
  return { ok: true, accounts, generatedAt: beijingTimestamp() };
}

export async function reviewSecurityReport(env: Env, reportId: number, action: "ban" | "dismiss" | "unban") {
  const db = usersDb(env);
  const report = await findSecurityReport(db, reportId);
  if (!report) return { ok: false, error: "security_report_not_found" } as const;
  const reportStatus = cleanText(report.status);
  if (action === "unban") {
    if (reportStatus !== "banned") return { ok: false, error: "security_report_not_banned" } as const;
    return reviewSecurityDevice(env, report.device_id, "unban");
  }
  if (reportStatus !== "pending") return { ok: false, error: "security_report_already_reviewed" } as const;
  const reviewedAt = beijingTimestamp();
  if (action === "dismiss") {
    const changedReportCount = await dismissReport(db, reportId, reviewedAt);
    if (changedReportCount === 0) return { ok: false, error: "security_report_already_reviewed" } as const;
    return { ok: true, status: "dismissed" } as const;
  }
  return reviewSecurityDevice(env, report.device_id, "ban");
}

export async function reviewSecurityDevice(env: Env, deviceId: string, action: "ban" | "dismiss" | "unban") {
  const db = usersDb(env);
  const device = await findReportedDevice(db, deviceId);
  if (!device) return { ok: false, error: "reported_device_not_found" } as const;
  const result = await reviewDeviceClientReports(db, device.id, deviceId, action, beijingTimestamp());
  if (action === "dismiss" && result.changedReportCount === 0) {
    return { ok: false, error: "security_device_no_pending_reports" } as const;
  }
  if (action === "unban" && result.changedBanCount === 0 && result.changedReportCount === 0) {
    return { ok: false, error: "security_device_not_banned" } as const;
  }
  return {
    ok: true,
    status: action === "ban" ? "banned" : action === "dismiss" ? "dismissed" : "unbanned",
    changedBanCount: result.changedBanCount,
    changedReportCount: result.changedReportCount,
  } as const;
}

export async function changeManagedDeviceBans(env: Env, deviceIds: string[], action: "ban" | "unban") {
  const db = usersDb(env);
  const changedDeviceCount = await writeManagedDeviceBans(db, deviceIds, action, beijingTimestamp());
  return { ok: true, action, requestedDeviceCount: deviceIds.length, changedDeviceCount };
}
