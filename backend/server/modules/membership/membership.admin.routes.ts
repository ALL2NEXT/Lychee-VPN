import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { openVipCodes } from "./membership.service.ts";

const MAX_VIP_CODE_COUNT = 100;
const MAX_VIP_DURATION_DAYS = 36500;

export async function handleAdminVipCodes(path: string, request: Request, env: Env) {
  if (path !== "/api/vip-codes") return null;
  const codes = await openVipCodes(env);
  if (request.method === "GET") {
    const requestedLimit = Number(new URL(request.url).searchParams.get("limit"));
    const limit = Number.isInteger(requestedLimit) ? Math.min(Math.max(requestedLimit, 1), 500) : 200;
    return json(await codes.list(limit));
  }
  if (request.method !== "POST") return null;

  const body = await readJsonObject(request);
  const count = Number(body && body.count);
  const durationDays = Number(body && body.durationDays);
  if (!Number.isInteger(count) || count < 1 || count > MAX_VIP_CODE_COUNT) {
    return json({ ok: false, error: "invalid_vip_code_count" }, 400);
  }
  if (!Number.isInteger(durationDays) || durationDays < 1 || durationDays > MAX_VIP_DURATION_DAYS) {
    return json({ ok: false, error: "invalid_vip_duration_days" }, 400);
  }

  return json(await codes.issue(count, durationDays));
}
