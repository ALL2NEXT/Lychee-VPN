import type { Env } from "../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { normalizeDeviceId } from "./device.domain.ts";
import { readDeviceContextFromDb } from "./device.repository.ts";

export async function readDeviceContext(env: Env, value: unknown) {
  const deviceId = normalizeDeviceId(value);
  return deviceId ? readDeviceContextFromDb(await ensureUserSchema(env), deviceId) : null;
}
