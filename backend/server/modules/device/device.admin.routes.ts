import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { listDeviceInventory, listDeviceRelations } from "./device-admin.service.ts";

export async function handleAdminDevices(path: string, request: Request, env: Env) {
  if (request.method !== "GET" || (path !== "/api/devices" && path !== "/api/device-relations")) return null;
  const requestedLimit = Number(new URL(request.url).searchParams.get("limit"));
  const limit = Number.isInteger(requestedLimit) ? Math.min(Math.max(requestedLimit, 1), 1000) : 500;
  return json(path === "/api/devices" ? await listDeviceInventory(env, limit) : await listDeviceRelations(env, limit));
}
