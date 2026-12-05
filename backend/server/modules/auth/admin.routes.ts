import { json } from "../../infrastructure/http/responses.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { authSummary, manageAuthSubject } from "./admin-session.service.ts";

export async function handleAdminAuth(path: string, request: Request, env: Env) {
  if (path === "/api/auth/summary" && request.method === "GET") {
    return json({ ok: true, summary: await authSummary(env) });
  }
  const user = /^\/api\/users\/([^/]+)\/auth(?:\/sessions\/([a-f0-9-]{36}))?$/.exec(path);
  const device = /^\/api\/devices\/([^/]+)\/auth$/.exec(path);
  if (!user && !device) return null;
  if (request.method !== "DELETE" && (request.method !== "GET" || user?.[2])) {
    return json({ ok: false, error: "method_not_allowed" }, 405);
  }
  const result = await manageAuthSubject(env, user ? { uid: user[1] } : { deviceId: device![1] },
    request.method === "DELETE" ? { type: "revoke", sessionId: user?.[2] } : { type: "read" });
  return result ? json(result) : json({ ok: false, error: "auth_subject_not_found" }, 404);
}
