import { normalizeClientIp } from "../../infrastructure/http/client-ip.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { listActivity, updateActivity } from "./activity.service.ts";

export async function handleActivity(path: string, request: Request, env: Env) {
  const page = /^\/api\/(activity|incidents|rules)$/.exec(path)?.[1];
  if (!page) return null;
  if (request.method === "GET") {
    const query = new URL(request.url).searchParams;
    if (query.get("ip")) query.set("ip",normalizeClientIp(query.get("ip")) || "invalid");
    return json(await listActivity(env,page,query));
  }
  if (request.method !== "PUT" || page === "activity") return null;
  const ok = await updateActivity(env,page,await readJsonObject(request));
  return ok ? json({ok}) : json({error:"invalid_activity_update"},400);
}
