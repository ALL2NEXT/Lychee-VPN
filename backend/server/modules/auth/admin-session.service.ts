import type { Env } from "../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { normalizeStoredUid } from "../../shared/identifiers.ts";
import { normalizeDeviceId } from "../device/index.ts";
import { listSessions, revokeSessions } from "./session.repository.ts";

export async function authSummary(env: Env) {
  const db = await ensureUserSchema(env);
  const now = new Date().toISOString();
  const since = new Date(Date.now() - 86_400_000).toISOString();
  const summary = await db.prepare(`SELECT
    (SELECT count(*) FROM users_mb) AS accounts,
    (SELECT count(*) FROM auth_verified_emails_mb v JOIN users_mb u ON u.id = v.user_id AND u.email = v.email) AS verifiedAccounts,
    (SELECT count(*) FROM user_sessions_mb WHERE revoked_at IS NULL AND refresh_expires_at > ? AND absolute_expires_at > ?) AS activeSessions,
    (SELECT count(*) FROM auth_device_keys_mb) AS boundDevices,
    (SELECT count(*) FROM auth_events_mb WHERE event = 'login_failed' AND occurred_at >= ?) AS loginFailures24h,
    (SELECT count(*) FROM auth_events_mb WHERE event = 'refresh_reuse' AND occurred_at >= ?) AS refreshReuses24h`)
    .bind(now, now, since, since).first();
  return summary;
}

export async function manageAuthSubject(env: Env, subject: { uid: string } | { deviceId: string },
  operation: { type: "read" } | { type: "revoke"; sessionId?: string }) {
  const db = await ensureUserSchema(env);
  const user = "uid" in subject;
  const uid = user ? normalizeStoredUid(subject.uid) : "";
  const deviceId = "deviceId" in subject ? normalizeDeviceId(subject.deviceId) : "";
  const identity = user
    ? uid && await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(uid).first<{ id: number }>()
    : deviceId && await db.prepare("SELECT id FROM user_devices_mb WHERE device_id = ?").bind(deviceId).first<{ id: number }>();
  if (!identity) return null;
  const filter = user ? { userId: identity.id } : { deviceId };
  if (operation.type === "revoke") {
    await revokeSessions(db, { ...filter, sessionId: operation.sessionId }, "admin_revoked");
    return { ok: true };
  }
  const [sessions, events, bindings, verification] = await Promise.all([
    listSessions(db, filter),
    db.prepare(`SELECT event, device_id AS deviceId, occurred_at AS occurredAt FROM auth_events_mb
      WHERE ${user ? "user_id" : "device_id"} = ? ORDER BY occurred_at DESC, id DESC LIMIT 50`)
      .bind(user ? identity.id : deviceId).all(),
    db.prepare(`SELECT d.device_id AS deviceId, d.brand, d.model, k.bound_at AS keyBoundAt
      FROM user_devices_mb d LEFT JOIN auth_device_keys_mb k ON k.device_row_id = d.id
      WHERE ${user ? "d.user_id" : "d.id"} = ? ORDER BY d.last_seen_at DESC LIMIT 100`)
      .bind(identity.id).all(),
    user ? db.prepare(`SELECT v.verified_at AS verifiedAt FROM auth_verified_emails_mb v
      JOIN users_mb u ON u.id = v.user_id AND u.email = v.email WHERE u.id = ?`).bind(identity.id).first() : null,
  ]);
  return { ok: true, sessions, events: events.results, devices: bindings.results, verification };
}
