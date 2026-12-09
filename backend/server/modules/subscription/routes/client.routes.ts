import type { Env } from "../../../infrastructure/runtime/env.ts";
import { corsHeaders, json } from "../../../infrastructure/http/responses.ts";
import { evaluateOfficialSourceAccess, parseOfficialSecurityAssessment } from "../../security/index.ts";
import type { AuthContext } from "../../session/index.ts";
import { downloadManagedSubscription } from "../application/subscription-client.service.ts";

const errorStatuses = {
  subscription_not_found: 404,
  account_access_denied: 403,
  app_version_too_low: 403,
  app_version_too_high: 403,
  subscription_update_disabled_cache_missing: 503,
  subscription_fetch_failed: 502,
};

export async function handleManagedSubscription(path: string, request: Request, env: Env, auth: AuthContext) {
  const suffix = path.slice("/api/subscription/".length);
  if (!/^\d+$/.test(suffix)) return json({ error: "subscription_not_found" }, 404);
  const url = new URL(request.url);
  const parsedAssessment = parseOfficialSecurityAssessment(
    url.searchParams.get("securityStatus"),
    url.searchParams.get("securityCodes"),
  );
  if (!parsedAssessment.ok) return json({ ok: false, error: "invalid_security_assessment" }, 400);
  const securityAccess = await evaluateOfficialSourceAccess(env, auth, parsedAssessment.assessment);
  if (!securityAccess.allowed) {
    return json({ ok: false, error: securityAccess.error, message: securityAccess.message }, 403);
  }
  const result = await downloadManagedSubscription(env, suffix, auth);
  if (result.error) return json(result, errorStatuses[result.error]);
  return new Response(result.content, {
    headers: {
      ...corsHeaders(),
      "content-type": "text/plain; charset=utf-8",
      "cache-control": "no-store",
    },
  });
}
