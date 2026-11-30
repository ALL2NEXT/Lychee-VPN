import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import { openRegistrationCodes } from "../application/registration-codes.service.ts";

const MAX_REGISTRATION_CODE_USES = 1000;

export async function handleAdminRegistrationCodes(path: string, request: Request, env: Env) {
  const usageMatch = path.match(/^\/api\/registration-codes\/(\d+)\/usages$/);
  if (path !== "/api/registration-codes" && !usageMatch) return null;
  const codes = await openRegistrationCodes(env);
  if (usageMatch) {
    if (request.method !== "GET") return null;
    const usages = await codes.usages(Number(usageMatch[1]));
    return usages ? json(usages) : json({ ok: false, error: "registration_code_not_found" }, 404);
  }
  if (request.method === "GET") {
    const requestedLimit = Number(new URL(request.url).searchParams.get("limit"));
    const limit = Number.isInteger(requestedLimit) ? Math.min(Math.max(requestedLimit, 1), 500) : 100;
    return json(await codes.list(limit));
  }
  if (request.method !== "POST") return null;

  const body = await readJsonObject(request);
  const requestedCount = Number(body && body.count);
  const requestedMaxUses = body && body.maxUses === undefined
    ? 1
    : Number(body && body.maxUses);
  if (!Number.isInteger(requestedCount) || requestedCount < 1 || requestedCount > 100) {
    return json({ ok: false, error: "invalid_registration_code_count" }, 400);
  }
  if (!Number.isInteger(requestedMaxUses) ||
      requestedMaxUses < 1 || requestedMaxUses > MAX_REGISTRATION_CODE_USES) {
    return json({ ok: false, error: "invalid_registration_code_max_uses" }, 400);
  }

  return json(await codes.issue(requestedCount, requestedMaxUses));
}
