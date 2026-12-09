import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { normalizeUid } from "../../../shared/identifiers.ts";
import { cleanText } from "../../../shared/values.ts";
import {
  changeUsersStatus, changeUserStatus, listAdminUsers, readAdminUserIpRelations, removeUser, removeUsers, resolveUserIdentity, updateAdminUser,
  readAdminDeviceLoginPolicy, readAdminUserDeviceSessions, revokeAdminUserDevice, revokeAdminUserDevices,
  updateAdminDeviceLoginPolicy, updateAdminUserDeviceLimit,
} from "../application/account-admin.service.ts";

const MAX_BATCH_USER_COUNT = 100;
const ACCOUNT_NOT_FOUND = { ok: false, error: "account_not_found" };

export async function handleAdminUsers(path: string, request: Request, env: Env) {
  if (path === "/api/users" && request.method === "GET") {
    const params = new URL(request.url).searchParams;
    const rawLimit = params.get("limit");
    const limit = rawLimit === null ? 50 : Number(rawLimit);
    const status = params.get("status") || "";
    const identityType = params.get("identityType") || "";
    const q = params.get("q") || "";
    const cursor = params.get("cursor") || "";
    if (!Number.isSafeInteger(limit) || limit < 1 || limit > 100 ||
        (status && status !== "active" && status !== "banned") ||
        (identityType && identityType !== "human" && identityType !== "bot") ||
        q.length > 100 || cursor.length > 180) {
      return json({ ok: false, error: "invalid_user_list_query" }, 400);
    }
    const result = await listAdminUsers(env, {
      limit,
      status: status as "active" | "banned" | "",
      identityType: identityType as "human" | "bot" | "",
      q,
      cursor,
    });
    return json(result, result.ok ? 200 : 400);
  }

  if (path === "/api/device-login-policy" && request.method === "GET") {
    return json(await readAdminDeviceLoginPolicy(env));
  }
  if (path === "/api/device-login-policy" && request.method === "PATCH") {
    const result = await updateAdminDeviceLoginPolicy(env, await readJsonObject(request));
    return json(result, result.ok ? 200 : 400);
  }

  const userSessionsMatch = path.match(/^\/api\/users\/([^/]+)\/device-sessions$/);
  if (userSessionsMatch && request.method === "GET") {
    const result = await readAdminUserDeviceSessions(env, decodeURIComponent(userSessionsMatch[1]));
    return result ? json(result) : json(ACCOUNT_NOT_FOUND, 404);
  }
  const userIpRelationsMatch = path.match(/^\/api\/users\/([^/]+)\/ip-relations$/);
  if (userIpRelationsMatch && request.method === "GET") {
    const result = await readAdminUserIpRelations(env, decodeURIComponent(userIpRelationsMatch[1]));
    return result ? json(result) : json(ACCOUNT_NOT_FOUND, 404);
  }
  if (userSessionsMatch && request.method === "DELETE") {
    const result = await revokeAdminUserDevices(env, decodeURIComponent(userSessionsMatch[1]));
    return result ? json(result) : json(ACCOUNT_NOT_FOUND, 404);
  }
  const deviceSessionMatch = path.match(/^\/api\/users\/([^/]+)\/device-sessions\/(\d+)$/);
  if (deviceSessionMatch && request.method === "DELETE") {
    const deviceRowId = Number(deviceSessionMatch[2]);
    if (!Number.isSafeInteger(deviceRowId) || deviceRowId < 1) {
      return json({ ok: false, error: "invalid_device_id" }, 400);
    }
    const result = await revokeAdminUserDevice(env, decodeURIComponent(deviceSessionMatch[1]), deviceRowId);
    return result ? json(result) : json(ACCOUNT_NOT_FOUND, 404);
  }
  const userLimitMatch = path.match(/^\/api\/users\/([^/]+)\/device-limit$/);
  if (userLimitMatch && (request.method === "PATCH" || request.method === "DELETE")) {
    const reference = decodeURIComponent(userLimitMatch[1]);
    const maxDevices = request.method === "DELETE" ? null : Number((await readJsonObject(request)).maxDevices);
    if (maxDevices !== null && (!Number.isSafeInteger(maxDevices) || maxDevices < 1 || maxDevices > 1000)) {
      return json({ ok: false, error: "invalid_device_limit" }, 400);
    }
    const result = await updateAdminUserDeviceLimit(env, reference, maxDevices);
    return result ? json(result) : json(ACCOUNT_NOT_FOUND, 404);
  }

  if (path === "/api/users/batch" && (request.method === "PATCH" || request.method === "DELETE")) {
    const body = await readJsonObject(request);
    const ids = body.uids || body.accountIds;
    const accountIds = Array.isArray(ids) ? [...new Set(ids.map(normalizeUid).filter(Boolean))] : [];
    const validIds = accountIds.length > 0 && accountIds.length <= MAX_BATCH_USER_COUNT;
    if (request.method === "PATCH") {
      const accountType = cleanText(body.accountType);
      if (!validIds || (accountType !== "banned" && accountType !== "active")) {
        return json({ ok: false, error: "invalid_batch_account_update" }, 400);
      }
      const changed = await changeUsersStatus(env, accountIds, accountType);
      return json({ ok: true, accountIds, accountType, changed });
    }
    if (!validIds) return json({ ok: false, error: "invalid_batch_user_delete" }, 400);
    const changed = await removeUsers(env, accountIds);
    return json({ ok: true, accountIds, changed });
  }

  const banMatch = path.match(/^\/api\/users\/([^/]+)\/ban$/);
  if (banMatch && (request.method === "POST" || request.method === "DELETE")) {
    const status = request.method === "POST" ? "banned" : "active";
    const result = await changeUserStatus(env, decodeURIComponent(banMatch[1]), status);
    return result ? json(result) : json(ACCOUNT_NOT_FOUND, 404);
  }

  const userMatch = path.match(/^\/api\/users\/([^/]+)$/);
  if (userMatch && request.method === "DELETE") {
    const result = await removeUser(env, decodeURIComponent(userMatch[1]));
    return result ? json(result) : json(ACCOUNT_NOT_FOUND, 404);
  }
  if (userMatch && request.method === "PATCH") {
    const identity = await resolveUserIdentity(env, decodeURIComponent(userMatch[1]));
    if (!identity) return json(ACCOUNT_NOT_FOUND, 404);
    const result = await updateAdminUser(env, identity.userId, await readJsonObject(request));
    return json(result, result.ok ? 200 : result.error === "account_not_found" ? 404 : 400);
  }
  return null;
}
