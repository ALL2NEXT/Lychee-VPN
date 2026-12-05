import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import type { ClientAuth } from "../../shared/client-auth.ts";
import { reportTraffic } from "./traffic.service.ts";

export async function handleTrafficReport(request: Request, env: Env, auth: ClientAuth) {
  const body = await readJsonObject(request);
  const result = await reportTraffic(env, auth, body);
  const errorStatuses = { invalid_report: 400, invalid_report_time: 400, account_not_found: 404, account_banned: 403 };
  return json(result, result.ok ? 200 : errorStatuses[result.error]);
}
