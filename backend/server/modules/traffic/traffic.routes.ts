import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import type { AuthContext } from "../session/index.ts";
import { reportTraffic } from "./traffic.service.ts";

export async function handleTrafficReport(request: Request, env: Env, auth: AuthContext) {
  const body = await readJsonObject(request);
  const result = await reportTraffic(env, auth, body);
  return json(result, result.ok ? 200 : 400);
}
