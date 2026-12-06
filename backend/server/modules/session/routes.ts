import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import type { AuthContext } from "./session.domain.ts";
import { logoutSession, refreshSession } from "./session.service.ts";

export async function handleSessionRefresh(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const result = await refreshSession(env, body.refreshToken);
  if (result.tokens) return json({ ok: true, session: result.tokens });
  const { error } = result;
  return json({ ok: false, error }, error === "device_banned" || error === "account_banned" ? 403 : 401);
}

export async function handleSessionLogout(env: Env, auth: AuthContext) {
  await logoutSession(env, auth.sessionId);
  return json({ ok: true });
}
