import type { Env } from "../../infrastructure/runtime/env.ts";
import type { ClientAuth } from "../../shared/client-auth.ts";
import {
  markAllClientNotificationsRead,
  markClientNotificationRead,
  readClientNotifications,
} from "./notification.service.ts";
import { json } from "../../infrastructure/http/responses.ts";

export async function handleClientNotifications(path: string, request: Request, env: Env, auth: ClientAuth) {
  if (path === "/api/client/notifications" && request.method === "GET") {
    return json(await readClientNotifications(env, auth.userId));
  }
  if (path === "/api/client/notifications/read-all" && request.method === "POST") {
    return json(await markAllClientNotificationsRead(env, auth.userId));
  }

  const match = /^\/api\/client\/notifications\/(\d+)\/read$/.exec(path);
  if (match && request.method === "POST") {
    const notificationId = Number(match[1]);
    if (!Number.isSafeInteger(notificationId) || notificationId <= 0) {
      return json({ ok: false, error: "invalid_notification_id" }, 400);
    }
    return json(await markClientNotificationRead(env, auth.userId, notificationId));
  }

  return json({ ok: false, error: "notification_route_not_found" }, 404);
}
