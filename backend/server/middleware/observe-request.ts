import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { normalizeClientIp } from "../infrastructure/http/client-ip.ts";
import { json, responseErrors } from "../infrastructure/http/responses.ts";
import { handleClientTransport } from "../infrastructure/transport/client-transport.ts";
import { writeUserIpLink } from "../modules/security/index.ts";
import { activeRules, checkActivity, saveActivity, type Activity, type Rule } from "../modules/activity/index.ts";

function template(request: Request) {
  const path = new URL(request.url).pathname.replace(/\/+$/, "");
  if (path.startsWith("/api/subscription/")) return "/api/subscription/:id";
  if (path.startsWith("/api/client/notifications/")) return "/api/client/notifications/:id";
  if (/^\/api\/(?:app\/(?:update|proxy-packages|registration)|client(?:\/notifications)?|transport(?:\/key)?|account\/(?:login(?:\/complete)?|register|refresh|sync|logout|activate-vip|delete|profile|devices(?:\/revoke(?:-others)?)?|device-quota|report|password))$/.test(path)) return path;
  return "/api/unknown";
}

function classify(ctx: Activity, response: Response) {
  const error = responseErrors.get(response) || "";
  if (response.status >= 500 || response.ok || ctx.blocked || ctx.signals.has("replay")) return;
  if (error === "invalid_login_credentials" && response.status === 401) {
    ctx.signals.add("login_failure").add("brute_force");
  } else if (error.endsWith("_banned")) ctx.signals.add("banned");
  else if (error === "invalid_encrypted_request" && !ctx.signals.has("integrity") && !ctx.signals.has("replay")) ctx.signals.add("malformed");
  else if (error === "invalid_json" || response.status === 426) ctx.signals.add("malformed");
  else if (error.includes("device") && error.startsWith("invalid_")) ctx.signals.add("device");
  else if (error.startsWith("invalid_") && error.includes("token")) ctx.signals.add("token");
  else if (response.status === 401) ctx.signals.add("unauthorized");
  else if (response.status === 429) ctx.signals.add("rate_limit");
  else if (response.status === 400 && error.startsWith("invalid_") && error !== "invalid_registration_code") ctx.signals.add("parameter");
}

export async function observeRequest(
  request: Request, env: Env, dispatch: (request: Request, env: Env) => Promise<Response>,
  execution?: BackendExecutionContext,
) {
  const path = new URL(request.url).pathname;
  const admin = env.ADMIN_PATH?.replace(/^\/+|\/+$/g,"");
  const isAdmin = !!admin && path.startsWith("/"+admin+"/api/");
  if ((!path.startsWith("/api/") && !isAdmin) || request.method === "OPTIONS") return dispatch(request,env);
  const ctx: Activity = { requestId: crypto.randomUUID(), time: Date.now(), path: template(request),
    ip: normalizeClientIp(request.headers.get("cf-connecting-ip")), user: null, signals: new Set() };
  const observed: Env = { ...env };
  observed.__requestUserSink = identity => { ctx.user = identity; };
  observed.requestIp = ctx.ip;
  observed.securitySignal = (signal, findings) => {
    ctx.signals.add(signal);
    if (findings) ctx.findings = findings;
  };
  let rules: Rule[] = [];
  try { if (!isAdmin) rules = await activeRules(env); } catch (error) { console.error("activity_rules", error); }
  let result: Response | undefined;
  try {
    const outer = await handleClientTransport(request, observed, async inner => {
      ctx.path = isAdmin ? "/api/admin/:operation" : template(inner);
      if (ctx.path === "/api/unknown" && /%00|%2f|%5c/i.test(new URL(inner.url).pathname)) ctx.signals.add("malicious");
      try { if (!isAdmin) await checkActivity(env,ctx,rules); } catch (error) { console.error("activity_check", error); }
      result = ctx.blocked ? json({error:"security_policy"},ctx.blocked.strategy === "limit" ? 429 : 403)
        : await dispatch(inner,observed);
      return result;
    });
    result ??= outer;
    return outer;
  } finally {
    if (result) classify(ctx,result);
    if (isAdmin && result?.status === 401) rules = await activeRules(env).catch(() => []);
    const status = result?.status ?? 500;
    const persist = Promise.all([
      isAdmin && status !== 401 ? undefined : saveActivity(env,ctx,status,rules).catch(error => console.error("activity_write",error)),
      writeUserIpLink(env,ctx.user,{ ip:ctx.ip,path:ctx.path,status,occurredAt:new Date(ctx.time).toISOString() }),
    ]);
    if (execution) execution.waitUntil(persist);
    else await persist;
  }
}
