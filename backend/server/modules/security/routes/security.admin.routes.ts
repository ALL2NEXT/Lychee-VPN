import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { cleanText } from "../../../shared/values.ts";
import { normalizeDeviceId } from "../../device/index.ts";
import {
  changeManagedDeviceBans, getSubscriptionSecurityPolicy, listClientReports, listSecurityAccounts,
  readUserIpLinks, reviewSecurityDevice, reviewSecurityReport, setSubscriptionSecurityPolicy,
} from "../application/security.service.ts";

export async function handleAdminSecurity(path: string, request: Request, env: Env) {
  if (path === "/api/security/policy" && request.method === "GET") {
    return json(await getSubscriptionSecurityPolicy(env));
  }
  if (path === "/api/security/policy" && request.method === "PUT") {
    const body = await readJsonObject(request);
    const mode = cleanText(body && body.subscriptionSecurityMode);
    if (mode !== "record_only" && mode !== "require_clean") {
      return json({ ok: false, error: "invalid_subscription_security_mode" }, 400);
    }
    return json(await setSubscriptionSecurityPolicy(env, mode));
  }

  if (path === "/api/security/client-reports" && request.method === "GET") {
    const url = new URL(request.url);
    const status = cleanText(url.searchParams.get("status"));
    const findingCode = cleanText(url.searchParams.get("findingCode"));
    const q = cleanText(url.searchParams.get("q"));
    const limit = url.searchParams.has("limit") ? Number(url.searchParams.get("limit")) : 25;
    const offset = url.searchParams.has("offset") ? Number(url.searchParams.get("offset")) : 0;
    if (!Number.isSafeInteger(limit) || limit < 1 || limit > 100 ||
        !Number.isSafeInteger(offset) || offset < 0 || offset > 1_000_000 ||
        (status && status !== "pending" && status !== "banned" && status !== "dismissed") ||
        findingCode.length > 200 || q.length > 200) {
      return json({ ok: false, error: "invalid_client_report_query" }, 400);
    }
    return json(await listClientReports(env, {
      limit,
      offset,
      status: status as "pending" | "banned" | "dismissed" | "",
      findingCode,
      q,
    }));
  }

  const deviceReviewMatch = path.match(/^\/api\/security\/devices\/([^/]+)\/review$/);
  if (deviceReviewMatch && request.method === "POST") {
    let deviceId = "";
    try {
      deviceId = normalizeDeviceId(decodeURIComponent(deviceReviewMatch[1]));
    } catch {
      deviceId = "";
    }
    if (!deviceId) return json({ ok: false, error: "invalid_device_id" }, 400);
    const body = await readJsonObject(request);
    const action = cleanText(body && body.action);
    if (action !== "ban" && action !== "dismiss" && action !== "unban") {
      return json({ ok: false, error: "invalid_security_report_action" }, 400);
    }
    const result = await reviewSecurityDevice(env, deviceId, action);
    const status = result.ok ? 200
      : result.error === "reported_device_not_found" ? 404
        : 409;
    return json(result, status);
  }

  const reportReviewMatch = path.match(/^\/api\/security\/client-reports\/(\d+)\/review$/);
  if (reportReviewMatch && request.method === "POST") {
    const reportId = Number(reportReviewMatch[1]);
    if (!Number.isSafeInteger(reportId) || reportId < 1) {
      return json({ ok: false, error: "invalid_security_report_id" }, 400);
    }
    const body = await readJsonObject(request);
    const action = cleanText(body && body.action);
    if (action !== "ban" && action !== "dismiss" && action !== "unban") {
      return json({ ok: false, error: "invalid_security_report_action" }, 400);
    }

    const result = await reviewSecurityReport(env, reportId, action);
    return json(result, result.ok ? 200 : result.error === "security_report_not_found" ? 404 : 409);
  }

  if (path === "/api/ip-relations" && request.method === "GET") {
    const url = new URL(request.url);
    try {
      return json(await readUserIpLinks(env, {
        ip: url.searchParams.get("ip") || undefined,
        uid: url.searchParams.get("uid") || undefined,
        deviceId: url.searchParams.get("deviceId") || undefined,
        q: url.searchParams.get("q") || undefined,
        direction: url.searchParams.get("direction") || undefined,
        limit: url.searchParams.has("limit") ? Number(url.searchParams.get("limit")) : undefined,
        offset: url.searchParams.has("offset") ? Number(url.searchParams.get("offset")) : undefined,
      }));
    } catch (error) {
      if (error instanceof Error && (
        error.message === "invalid_ip" || error.message === "invalid_uid" || error.message === "invalid_device_id"
      )) {
        return json({ ok: false, error: error.message }, 400);
      }
      throw error;
    }
  }
  if (path === "/api/devices/batch" && request.method === "PATCH") {
    const body = await readJsonObject(request);
    const rawDeviceIds = body && body.deviceIds;
    const action = cleanText(body && body.action);
    if (!Array.isArray(rawDeviceIds) || rawDeviceIds.length === 0 || rawDeviceIds.length > 100 ||
        (action !== "ban" && action !== "unban")) {
      return json({ ok: false, error: "invalid_batch_device_update" }, 400);
    }
    const normalizedDeviceIds = rawDeviceIds.map((value: unknown) => normalizeDeviceId(value));
    if (normalizedDeviceIds.some((deviceId: string) => !deviceId)) {
      return json({ ok: false, error: "invalid_batch_device_update" }, 400);
    }
    const deviceIds = Array.from(new Set(normalizedDeviceIds));
    return json(await changeManagedDeviceBans(env, deviceIds, action));
  }

  if (path === "/api/security/accounts" && request.method === "GET") return json(await listSecurityAccounts(env));
  return null;
}
