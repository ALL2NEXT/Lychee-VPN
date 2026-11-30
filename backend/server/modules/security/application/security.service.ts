import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../../infrastructure/runtime/observability.ts";
import { ensureUserSchema, usersDb } from "../../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { cleanText } from "../../../shared/values.ts";
import { readAccountAccess } from "../../account/index.ts";
import { readDeviceContext, resolveDeviceIdentity } from "../../device/index.ts";
import { clientAccessError } from "../domain/security.domain.ts";
import {
  banReportedDevice, dismissReport, findReportedDevice, findSecurityReport, liftReportBan,
  readClientReports, readSecurityAccounts, writeClientReport, writeManagedDeviceBans,
} from "../repository/security.repository.ts";
import { readUserIpLinks } from "../repository/user-ip.repository.ts";

export { readUserIpLinks };

export async function authorizeClient(env: Env, deviceId: string) {
  const identity = await readDeviceContext(env, deviceId);
  const account = identity?.registered && identity.userId > 0 ? await readAccountAccess(env, identity.userId) : null;
  if (account && identity) observeRequestUser(env, identity);
  const error = clientAccessError(Boolean(identity?.deviceBanned), account?.accountStatus);
  if (error || !account || !identity) return { ok: false, error: error ?? "account_access_denied" } as const;
  return { ok: true, access: { ...account, appVersion: cleanText(identity.appVersion) } } as const;
}

export async function submitSecurityReport(env: Env, deviceId: string, codes: string[]) {
  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity) return { ok: false, error: "device_not_registered" } as const;
  const reportedAt = beijingTimestamp();
  await writeClientReport(usersDb(env), identity.userId, deviceId, codes, reportedAt);
  return { ok: true, acceptedCount: codes.length, identityType: "bot" } as const;
}

export async function listClientReports(env: Env) {
  const reports = await readClientReports(await ensureUserSchema(env));
  return { ok: true, reports, generatedAt: beijingTimestamp() };
}

export async function listSecurityAccounts(env: Env) {
  const accounts = await readSecurityAccounts(await ensureUserSchema(env));
  return { ok: true, accounts, generatedAt: beijingTimestamp() };
}

export async function reviewSecurityReport(env: Env, reportId: number, action: "ban" | "dismiss" | "unban") {
  const db = await ensureUserSchema(env);
  const report = await findSecurityReport(db, reportId);
  if (!report) return { ok: false, error: "security_report_not_found" } as const;
  const reportStatus = cleanText(report.status);
  const isBlacklistedPackage = cleanText(report.finding_code).startsWith("blacklisted_package:");
  if (action === "unban") {
    if (reportStatus !== "banned") return { ok: false, error: "security_report_not_banned" } as const;
    const device = await findReportedDevice(db, report.device_id);
    if (!device) return { ok: false, error: "reported_device_not_found" } as const;
    await liftReportBan(db, device.id, report.device_id, beijingTimestamp());
    return { ok: true, status: "unbanned" } as const;
  }
  if (reportStatus !== "pending") return { ok: false, error: "security_report_already_reviewed" } as const;
  const reviewedAt = beijingTimestamp();
  if (action === "dismiss") {
    await dismissReport(db, reportId, report.device_id, reviewedAt, isBlacklistedPackage);
    return { ok: true, status: "dismissed" } as const;
  }
  const device = await findReportedDevice(db, report.device_id);
  if (!device) return { ok: false, error: "reported_device_not_found" } as const;
  await banReportedDevice(db, reportId, device.id, report.device_id, reviewedAt, isBlacklistedPackage);
  return { ok: true, status: "banned" } as const;
}

export async function changeManagedDeviceBans(env: Env, deviceIds: string[], action: "ban" | "unban") {
  const db = await ensureUserSchema(env);
  const changedDeviceCount = await writeManagedDeviceBans(db, deviceIds, action, beijingTimestamp());
  return { ok: true, action, requestedDeviceCount: deviceIds.length, changedDeviceCount };
}
