import { isoTime } from "../../shared/time.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import type { Database } from "../../infrastructure/storage/contracts.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import {
  hashSecret, isOpaqueToken, issueOpaqueSecret, issueTokens, LAST_USE_INTERVAL_MS, SESSION_TTL_MS,
  type AuthContext,
} from "./session.domain.ts";
import {
  findLoginDeviceChallenge, findRefreshHistory, findSession, insertLoginDeviceChallenge,
  invalidateLoginDeviceChallenge, pruneSessions,
  recordRateLimit, revoke, rotateSession, sessionInsert, touchLastUse, type SessionRow,
} from "./session.repository.ts";

export const LOGIN_DEVICE_CHALLENGE_TTL_MS = 5 * 60 * 1_000;

export async function prepareSessionIssue(db: Database, uid: string, deviceId: string) {
  const now = Date.now();
  const issue = await issueTokens(now, new Date(now + SESSION_TTL_MS).toISOString());
  const sessionId = crypto.randomUUID();
  return {
    tokens: issue.tokens, sessionId,
    insert: sessionInsert(db, sessionId, uid, deviceId, new Date(now).toISOString(), issue),
  };
}

export async function prepareLoginDeviceChallenge(
  db: Database,
  userId: number,
  deviceId: string,
  passwordHash: string,
  now = Date.now(),
) {
  const token = issueOpaqueSecret();
  const hash = await hashSecret(token);
  const createdAt = new Date(now).toISOString();
  const expiresAt = new Date(now + LOGIN_DEVICE_CHALLENGE_TTL_MS).toISOString();
  return {
    token,
    hash,
    expiresAt,
    insert: insertLoginDeviceChallenge(db, hash, userId, deviceId, passwordHash, createdAt, expiresAt),
  };
}

export async function refreshLoginDeviceChallenge(
  db: Database,
  previous: NonNullable<Awaited<ReturnType<typeof readLoginDeviceChallenge>>>,
) {
  if (previous.used_at) return null;
  const token = issueOpaqueSecret();
  const hash = await hashSecret(token);
  const now = new Date().toISOString();
  const consumptionId = crypto.randomUUID();
  const [invalidated, inserted] = await db.batch([
    invalidateLoginDeviceChallenge(
      db, previous.challenge_hash, Number(previous.user_id), previous.device_id,
      previous.password_hash, now, consumptionId,
    ),
    insertLoginDeviceChallenge(
      db, hash, Number(previous.user_id), previous.device_id, previous.password_hash,
      previous.created_at, previous.expires_at, true, now,
    ),
  ]);
  if (invalidated.results.length !== 1 || inserted.results.length !== 1) return null;
  return { token, expiresAt: previous.expires_at };
}

export async function readLoginDeviceChallenge(db: Database, token: unknown) {
  if (!isOpaqueToken(token)) return null;
  const row = await findLoginDeviceChallenge(db, await hashSecret(token));
  return row;
}

function sessionError(row: SessionRow, now: number) {
  if (row.device_banned) return "device_banned";
  if (row.status !== "active") return "account_banned";
  if (row.revoked_at) return "session_revoked";
  if (row.absolute_expires_at <= now) return "session_expired";
  return null;
}

export async function authenticateAccessToken(env: Env, token: string) {
  if (!isOpaqueToken(token)) return { error: "invalid_access_token" } as const;
  const db = usersDb(env);
  const row = await findSession(db, "access", await hashSecret(token));
  if (!row) return { error: "invalid_access_token" } as const;
  const now = Date.now();
  const timestamp = new Date(now).toISOString();
  const error = sessionError(row, now);
  if (error) return { error } as const;
  if (row.refresh_expires_at <= now) return { error: "session_expired" } as const;
  if (row.access_expires_at <= now) return { error: "access_token_expired" } as const;

  const oldest = new Date(now - LAST_USE_INTERVAL_MS).toISOString();
  if (row.last_used_at <= now - LAST_USE_INTERVAL_MS) {
    await touchLastUse(db, row.id, timestamp, oldest);
  }
  const auth: AuthContext = {
    sessionId: row.id, userId: row.user_id, uid: row.uid, deviceRowId: row.device_row_id,
    deviceId: row.device_id, appVersion: row.app_version, identityType: row.identity_type,
    vipExpiresAt: isoTime(row.vip_expires_at) || null,
  };
  return { auth } as const;
}

export async function refreshSession(env: Env, token: unknown) {
  if (!isOpaqueToken(token)) return { error: "invalid_refresh_token" } as const;
  const db = usersDb(env);
  const hash = await hashSecret(token);
  const row = await findSession(db, "refresh", hash);
  if (!row) return detectRefreshReplay(db, hash, env);
  const now = Date.now();
  const error = sessionError(row, now);
  if (error) return { error } as const;
  if (row.refresh_expires_at <= now) return { error: "refresh_token_expired" } as const;

  const issue = await issueTokens(now, new Date(row.absolute_expires_at).toISOString());
  if (await rotateSession(db, row.id, hash, new Date().toISOString(), issue)) {
    env.__requestUserSink?.({ userId: row.user_id, uid: row.uid, deviceId: row.device_id, sessionId: row.id, source: "session" });
    return { tokens: issue.tokens } as const;
  }
  // Another refresh, a revocation, or a binding change committed first.
  const current = await findSession(db, "refresh", hash);
  if (!current) return detectRefreshReplay(db, hash, env);
  return { error: sessionError(current, Date.now()) ?? "refresh_token_expired" } as const;
}

async function detectRefreshReplay(db: Database, hash: string, env: Env) {
  const id = await findRefreshHistory(db, hash);
  if (!id) return { error: "invalid_refresh_token" } as const;
  env.securitySignal?.("replay");
  await revoke(db, id, new Date().toISOString(), "refresh_token_replay");
  return { error: "session_revoked" } as const;
}

export async function logoutSession(env: Env, id: string) {
  await revoke(usersDb(env), id, new Date().toISOString(), "logout");
}

export async function rateLimitAuth(env: Env, path: string, ip: string, limit: number, windowMs = 60_000) {
  const now = Date.now();
  const start = Math.floor(now / windowMs) * windowMs;
  const end = start + windowMs;
  const key = `${path}:${await hashSecret(ip || "unknown")}`;
  const allowed = await recordRateLimit(usersDb(env), key, start, end, limit);
  return allowed ? 0 : Math.ceil((end - now) / 1_000);
}

export async function pruneSessionData(env: Env) {
  if (env.USERS_DB) await pruneSessions(usersDb(env), Date.now());
}
