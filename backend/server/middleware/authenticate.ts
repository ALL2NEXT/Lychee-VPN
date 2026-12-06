import type { Env } from "../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../infrastructure/runtime/observability.ts";
import { json } from "../infrastructure/http/responses.ts";
import { authenticateAccessToken } from "../modules/session/index.ts";

export async function authenticate(request: Request, env: Env) {
  const header = request.headers.get("authorization");
  if (!header) return json({ ok: false, error: "access_token_required" }, 401);
  const token = /^Bearer (\S+)$/i.exec(header)?.[1];
  if (!token) return json({ ok: false, error: "invalid_access_token" }, 401);
  const result = await authenticateAccessToken(env, token);
  if (result.auth) {
    observeRequestUser(env, result.auth, "session");
    return result.auth;
  }
  const { error } = result;
  return json({ ok: false, error }, error === "account_banned" || error === "device_banned" ? 403 : 401);
}
