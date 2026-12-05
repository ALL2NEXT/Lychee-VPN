import { json } from "../../infrastructure/http/responses.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import type { ClientAuth } from "../../shared/client-auth.ts";
import { verifyDeviceProof } from "./auth-crypto.ts";
import { authError, handleChallenge, handleLogin, readAuthInput, throttled } from "./enrollment.ts";
import { changePassword, resetPassword, sendEmailCode, verifyEmail } from "./recovery.service.ts";
import { accountSessions, checkAccess, endAccountSessions, refreshSession } from "./session.service.ts";

export async function authenticateClient(request: Request, env: Env): Promise<ClientAuth | Response> {
  const token = /^DPoP ([A-Za-z0-9_-]+)$/i.exec(request.headers.get("authorization") || "")?.[1];
  const auth = await checkAccess(env, token, (expected) => verifyDeviceProof(request, expected));
  if (typeof auth !== "string") return auth;
  const response = authError(auth, 401);
  response.headers.set("www-authenticate", 'DPoP error="' + auth + '"');
  return response;
}

function recoveryResponse(result: { status: number; error?: string; retryAfter?: number }) {
  if (result.retryAfter) return throttled(result.retryAfter);
  if (result.error) return authError(result.error, result.status);
  return json(result.status === 202 ? { ok: true, accepted: true } : { ok: true }, result.status);
}

export async function handlePublicAuth(path: string, request: Request, env: Env) {
  if (request.method !== "POST") return null;
  if (path === "/api/account/login") return handleLogin(request, env);
  if (path === "/api/auth/challenge") return handleChallenge(request, env);
  if (path === "/api/auth/refresh") {
    const body = await readAuthInput(request.clone());
    const result = await refreshSession(env, body.refreshToken, (expected) => verifyDeviceProof(request, expected));
    return result.error ? authError(result.error, 401) : json(result);
  }
  const address = request.headers.get("CF-Connecting-IP");
  if (path === "/api/auth/email/send-code") return recoveryResponse(await sendEmailCode(address, env, await readAuthInput(request)));
  if (path === "/api/auth/password/reset") return recoveryResponse(await resetPassword(address, env, await readAuthInput(request)));
  return null;
}

export async function handleClientAuth(path: string, request: Request, env: Env, auth: ClientAuth) {
  if (request.method === "GET" && path === "/api/auth/sessions") {
    return json({ ok: true, emailVerified: auth.emailVerified, sessions: await accountSessions(env, auth) });
  }
  if (request.method === "POST" && path === "/api/auth/logout") {
    await endAccountSessions(env, auth, "logout", auth.sessionId);
    return json({ ok: true });
  }
  if (request.method === "POST" && path === "/api/auth/logout-all") {
    await endAccountSessions(env, auth, "logout_all");
    return json({ ok: true });
  }
  const target = /^\/api\/auth\/sessions\/([a-f0-9-]{36})$/.exec(path);
  if (target && request.method === "DELETE") {
    await endAccountSessions(env, auth, "device_revoked", target[1]);
    return json({ ok: true });
  }
  const address = request.headers.get("CF-Connecting-IP");
  if (request.method === "POST" && path === "/api/auth/email/verification-code") return recoveryResponse(await sendEmailCode(address, env, {}, auth));
  if (request.method === "POST" && path === "/api/auth/email/verify") return recoveryResponse(await verifyEmail(address, env, await readAuthInput(request), auth));
  if (request.method === "POST" && path === "/api/auth/password/change") return recoveryResponse(await changePassword(address, env, await readAuthInput(request), auth));
  return authError("auth_route_not_found", 404);
}
