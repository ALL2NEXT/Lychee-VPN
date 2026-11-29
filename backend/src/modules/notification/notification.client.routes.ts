import type { Env } from "../../infrastructure/runtime/env.ts";
import {
  markAllClientNotificationsRead,
  markClientNotificationRead,
  readClientNotifications,
} from "./notification.service.ts";
import { resolveAccountAccess, resolveDeviceIdentity } from "../account/device/device.repository.ts";
import { normalizeAccountId } from "../account/account.domain.ts";
import { json } from "../../infrastructure/http/responses.ts";

export async function handleClientNotifications(path: string, request: Request, env: Env) {
  const requestUrl = new URL(request.url);
  const deviceId = normalizeAccountId(requestUrl.searchParams.get("deviceId"));
  if (!deviceId) return json({ ok: false, error: "device_id_required" }, 401);

  const access = await resolveAccountAccess(env, deviceId);
  if (access.deviceBlocked) return json({ ok: false, error: "device_banned" }, 403);
  if (!access.registered) return json({ ok: false, error: "account_access_denied" }, 403);
  if (access.accountStatus === "banned") return json({ ok: false, error: "account_banned" }, 403);
  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity || identity.userId <= 0) {
    return json({ ok: false, error: "account_access_denied" }, 403);
  }

  if (path === "/api/client/notifications" && request.method === "GET") {
    return json(await readClientNotifications(env, identity.userId));
  }
  if (path === "/api/client/notifications/read-all" && request.method === "POST") {
    return json(await markAllClientNotificationsRead(env, identity.userId));
  }

  const match = /^\/api\/client\/notifications\/(\d+)\/read$/.exec(path);
  if (match && request.method === "POST") {
    const notificationId = Number(match[1]);
    if (!Number.isSafeInteger(notificationId) || notificationId <= 0) {
      return json({ ok: false, error: "invalid_notification_id" }, 400);
    }
    return json(await markClientNotificationRead(env, identity.userId, notificationId));
  }

  return json({ ok: false, error: "notification_route_not_found" }, 404);
}
