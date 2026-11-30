import type { Env } from "../../infrastructure/runtime/env.ts";
import {
  authorizeNotificationUser,
  markAllClientNotificationsRead,
  markClientNotificationRead,
  readClientNotifications,
} from "./notification.service.ts";
import { normalizeDeviceId } from "../device/index.ts";
import { json } from "../../infrastructure/http/responses.ts";

export async function handleClientNotifications(path: string, request: Request, env: Env) {
  const requestUrl = new URL(request.url);
  const deviceId = normalizeDeviceId(requestUrl.searchParams.get("deviceId"));
  if (!deviceId) return json({ ok: false, error: "device_id_required" }, 401);

  const access = await authorizeNotificationUser(env, deviceId);
  if (!access.ok) return json(access, 403);

  if (path === "/api/client/notifications" && request.method === "GET") {
    return json(await readClientNotifications(env, access.userId));
  }
  if (path === "/api/client/notifications/read-all" && request.method === "POST") {
    return json(await markAllClientNotificationsRead(env, access.userId));
  }

  const match = /^\/api\/client\/notifications\/(\d+)\/read$/.exec(path);
  if (match && request.method === "POST") {
    const notificationId = Number(match[1]);
    if (!Number.isSafeInteger(notificationId) || notificationId <= 0) {
      return json({ ok: false, error: "invalid_notification_id" }, 400);
    }
    return json(await markClientNotificationRead(env, access.userId, notificationId));
  }

  return json({ ok: false, error: "notification_route_not_found" }, 404);
}
