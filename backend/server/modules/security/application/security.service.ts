import type { Env } from "../../../infrastructure/runtime/env.ts";
import { usersDb } from "../../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { cleanText } from "../../../shared/values.ts";
import type { AuthContext } from "../../session/index.ts";
import type { OfficialSecurityAssessment, SubscriptionSecurityMode } from "../domain/security.domain.ts";
import type { ClientReportFilters } from "../repository/security.types.ts";
import {
  dismissReport, findReportedDevice, findSecurityReport, readClientReports, readSecurityAccounts,
  readOfficialSourceDeviceState, readSubscriptionSecurityPolicy, reviewDeviceClientReports, recordOfficialSecurityAssessment,
  writeManagedDeviceBans, writeSubscriptionSecurityPolicy,
} from "../repository/security.repository.ts";
import { readUserIpLinks } from "../repository/user-ip.repository.ts";

export { readUserIpLinks };

export async function getSubscriptionSecurityPolicy(env: Env) {
  const settings = await readSubscriptionSecurityPolicy(usersDb(env));
  return { ok: true, ...settings } as const;
}

export async function setSubscriptionSecurityPolicy(env: Env, mode: SubscriptionSecurityMode) {
  const settings = await writeSubscriptionSecurityPolicy(usersDb(env), mode, beijingTimestamp());
  return { ok: true, ...settings } as const;
}

export async function evaluateOfficialSourceAccess(
  env: Env,
  auth: AuthContext,
  assessment: OfficialSecurityAssessment | null,
) {
  const db = usersDb(env);
  const checkedAt = beijingTimestamp();
  if (assessment) {
    const findings = await recordOfficialSecurityAssessment(db, auth.deviceId, assessment, checkedAt);
    if (findings.length) env.securitySignal?.("environment",findings);
  }
  const [policy, device] = await Promise.all([
    readSubscriptionSecurityPolicy(db),
    readOfficialSourceDeviceState(db, auth.deviceId),
  ]);
  if (!device.exists) {
    return {
      allowed: false,
      error: "device_not_found",
      message: "当前设备会话无效，请重新登录后重试。",
      subscriptionSecurityMode: policy.subscriptionSecurityMode,
    } as const;
  }
  if (device.blocked) {
    return {
      allowed: false,
      error: "device_banned",
      message: "当前设备已被拉黑，无法获取官方配置或订阅。",
      subscriptionSecurityMode: policy.subscriptionSecurityMode,
    } as const;
  }

  if (policy.subscriptionSecurityMode === "require_clean") {
    if (!assessment) {
      return {
        allowed: false,
        error: device.hasPendingFindings ? "security_environment_blocked" : "security_check_required",
        message: device.hasPendingFindings
          ? "设备仍有待处理的环境异常，且本次请求未通过安全检测，官方配置和订阅已被拦截。"
          : "需要先完成设备环境安全检测，才能获取官方配置或订阅。",
        subscriptionSecurityMode: policy.subscriptionSecurityMode,
      } as const;
    }
    if (assessment.status !== "clean" && device.hasPendingFindings) {
      return {
        allowed: false,
        error: "security_environment_blocked",
        message: "检测到尚未忽略的设备环境异常，当前安全策略已拦截官方配置和订阅下发。",
        subscriptionSecurityMode: policy.subscriptionSecurityMode,
      } as const;
    }
  }
  return { allowed: true, subscriptionSecurityMode: policy.subscriptionSecurityMode } as const;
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
