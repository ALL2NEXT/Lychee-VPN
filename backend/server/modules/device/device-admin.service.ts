import type { Env } from "../../infrastructure/runtime/env.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { readDeviceInventory, readDeviceRelations } from "./device-admin.repository.ts";

export async function listDeviceInventory(env: Env, limit: number) {
  const devices = await readDeviceInventory(usersDb(env), limit);
  return { ok: true, devices, generatedAt: beijingTimestamp() };
}

export async function listDeviceRelations(env: Env, limit: number) {
  const relations = await readDeviceRelations(usersDb(env), limit);
  return { ok: true, relations, generatedAt: beijingTimestamp() };
}
