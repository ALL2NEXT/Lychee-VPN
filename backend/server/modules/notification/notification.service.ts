import type { Env } from "../../infrastructure/runtime/env.ts";
import { resolveDeviceIdentity } from "../device/index.ts";
import { authorizeClient } from "../security/index.ts";

export {
  createAdminNotification, listAdminNotifications, updateAdminNotification,
  readClientNotifications, markClientNotificationRead, markAllClientNotificationsRead,
} from "./notification.repository.ts";

export async function authorizeNotificationUser(env: Env, deviceId: string) {
  const result = await authorizeClient(env, deviceId);
  if (!result.ok) return result;
  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity || identity.userId <= 0) return { ok: false, error: "account_access_denied" } as const;
  return { ok: true, userId: identity.userId } as const;
}
