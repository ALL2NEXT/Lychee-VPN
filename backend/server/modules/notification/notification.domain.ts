export type NotificationLevel = "info" | "important";
export type NotificationStatus = "draft" | "published" | "archived";

export interface NotificationInput {
  title: string;
  body: string;
  level: NotificationLevel;
  status: NotificationStatus;
  startsAt: string | null;
  expiresAt: string | null;
}

export class NotificationError extends Error {
  constructor(readonly code: string) {
    super(code);
  }
}

function normalizeDate(value: unknown, errorCode: string): string | null {
  if (value == null || String(value).trim() === "") return null;
  const timestamp = Date.parse(String(value));
  if (!Number.isFinite(timestamp)) throw new NotificationError(errorCode);
  return new Date(timestamp).toISOString();
}

export function normalizeNotificationInput(value: Record<string, unknown>): NotificationInput {
  const title = typeof value.title === "string" ? value.title.trim() : "";
  const body = typeof value.body === "string"
    ? value.body.replace(/\r\n?/g, "\n").trim()
    : "";
  const level = value.level === "important" ? "important" : value.level === "info" || value.level == null
    ? "info"
    : null;
  const status = value.status === "draft" || value.status === "published" || value.status === "archived"
    ? value.status
    : value.status == null
      ? "draft"
      : null;
  const startsAt = normalizeDate(value.startsAt, "invalid_notification_start_time");
  const expiresAt = normalizeDate(value.expiresAt, "invalid_notification_expiry_time");

  if (!title || title.length > 100) throw new NotificationError("invalid_notification_title");
  if (!body || body.length > 10000) throw new NotificationError("invalid_notification_body");
  if (!level) throw new NotificationError("invalid_notification_level");
  if (!status) throw new NotificationError("invalid_notification_status");
  if (startsAt && expiresAt && expiresAt <= startsAt) {
    throw new NotificationError("invalid_notification_time_range");
  }
  return { title, body, level, status, startsAt, expiresAt };
}
