import type { Env } from "../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../infrastructure/runtime/observability.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import type { ClientAuth } from "../../shared/client-auth.ts";
import { digest, isCredential, type DeviceProof } from "./auth-crypto.ts";
import { notifyRefreshReuse } from "./email.ts";
import { consumeAccessProof, createCredentials, findAccessSession, findRefreshSession, listSessions, revokeSessions, rotateRefresh } from "./session.repository.ts";

type ProofVerifier = (expected: { tokenHash: string; thumbprint: string }) => Promise<DeviceProof | null>;

export async function checkAccess(env: Env, token: string | undefined, verify: ProofVerifier): Promise<ClientAuth | "invalid_token" | "invalid_dpop_proof"> {
  if (!isCredential(token)) return "invalid_token";
  const db = await ensureUserSchema(env);
  const tokenHash = await digest(token);
  const session = await findAccessSession(db, tokenHash);
  if (!session) return "invalid_token";
  const proof = await verify({ tokenHash, thumbprint: session.thumbprint });
  if (!proof) return "invalid_dpop_proof";
  const auth = await consumeAccessProof(db, tokenHash, proof);
  if (!auth) return "invalid_dpop_proof";
  observeRequestUser(env, auth);
  return auth;
}

export async function refreshSession(env: Env, refreshToken: unknown, verify: ProofVerifier) {
  if (!isCredential(refreshToken)) return { error: "invalid_refresh_token" } as const;
  const db = await ensureUserSchema(env);
  const tokenHash = await digest(refreshToken);
  const previous = await findRefreshSession(db, tokenHash);
  if (!previous) return { error: "invalid_refresh_token" } as const;
  const proof = await verify({ tokenHash, thumbprint: previous.thumbprint });
  if (!proof) return { error: "invalid_device_proof" } as const;
  const next = await createCredentials(env, previous.absolute_expires_at);
  const result = await rotateRefresh(db, previous, tokenHash, proof, next);
  if (result !== "rotated") {
    if (result === "reused" && previous.email_verified) notifyRefreshReuse(env, db, previous);
    return { error: "invalid_refresh_token" } as const;
  }
  observeRequestUser(env, { userId: previous.user_id, uid: previous.uid, deviceId: previous.device_id });
  return { ok: true, sessionId: previous.id, ...next.tokens } as const;
}

export async function accountSessions(env: Env, auth: ClientAuth) {
  return listSessions(await ensureUserSchema(env), { userId: auth.userId, currentId: auth.sessionId });
}

export async function endAccountSessions(env: Env, auth: ClientAuth, reason: "logout" | "logout_all" | "device_revoked", sessionId?: string) {
  await revokeSessions(await ensureUserSchema(env), { userId: auth.userId, sessionId }, reason);
}
