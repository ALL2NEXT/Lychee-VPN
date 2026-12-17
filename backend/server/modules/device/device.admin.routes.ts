import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { listAccountDeviceIpRelations, listDeviceInventory, listDeviceRelations } from "./device-admin.service.ts";

export async function handleAdminDevices(path: string, request: Request, env: Env) {
  if (path === "/api/ip-relations" && request.method === "GET") {
    const url = new URL(request.url);
    try {
      return json(await listAccountDeviceIpRelations(env, {
        ip: url.searchParams.get("ip") || undefined,
        uid: url.searchParams.get("uid") || undefined,
        deviceId: url.searchParams.get("deviceId") || undefined,
        q: url.searchParams.get("q") || undefined,
        direction: url.searchParams.get("direction") || undefined,
        limit: url.searchParams.has("limit") ? Number(url.searchParams.get("limit")) : undefined,
        offset: url.searchParams.has("offset") ? Number(url.searchParams.get("offset")) : undefined,
      }));
    } catch (error) {
      if (error instanceof Error && (
        error.message === "invalid_ip" || error.message === "invalid_uid" || error.message === "invalid_device_id"
      )) {
        return json({ ok: false, error: error.message }, 400);
      }
      throw error;
    }
  }
  if (request.method !== "GET" || (path !== "/api/devices" && path !== "/api/device-relations")) return null;
  const requestedLimit = Number(new URL(request.url).searchParams.get("limit"));
  const limit = Number.isInteger(requestedLimit) ? Math.min(Math.max(requestedLimit, 1), 1000) : 500;
  return json(path === "/api/devices" ? await listDeviceInventory(env, limit) : await listDeviceRelations(env, limit));
}
