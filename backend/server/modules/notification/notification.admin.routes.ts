import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import {
  createAdminNotification,
  listAdminNotifications,
  updateAdminNotification,
} from "./notification.service.ts";
import { normalizeNotificationInput, NotificationError } from "./notification.domain.ts";
import { json } from "../../infrastructure/http/responses.ts";

export async function handleAdminNotifications(path: string, request: Request, env: Env) {
  if (path === "/api/notifications" && request.method === "GET") {
    try {
      return json(await listAdminNotifications(env));
    } catch {
      return json({ ok: false, error: "notifications_read_failed" }, 500);
    }
  }

  if (path === "/api/notifications" && request.method === "POST") {
    try {
      const input = normalizeNotificationInput(await readJsonObject(request));
      return json(await createAdminNotification(env, input, new Date().toISOString()), 201);
    } catch (error) {
      const status = error instanceof NotificationError ? 400 : 500;
      const code = error instanceof NotificationError
        ? error.code
        : "notification_create_failed";
      return json({ ok: false, error: code }, status);
    }
  }

  const match = /^\/api\/notifications\/(\d+)$/.exec(path);
  if (match && request.method === "PUT") {
    const notificationId = Number(match[1]);
    if (!Number.isSafeInteger(notificationId) || notificationId <= 0) {
      return json({ ok: false, error: "invalid_notification_id" }, 400);
    }
    try {
      const input = normalizeNotificationInput(await readJsonObject(request));
      const result = await updateAdminNotification(
        env,
        notificationId,
        input,
        new Date().toISOString(),
      );
      if (!result.changed) return json({ ok: false, error: "notification_not_found" }, 404);
      return json({ ok: true });
    } catch (error) {
      const status = error instanceof NotificationError ? 400 : 500;
      const code = error instanceof NotificationError
        ? error.code
        : "notification_update_failed";
      return json({ ok: false, error: code }, status);
    }
  }

  return undefined;
}
