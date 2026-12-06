import type { Env } from "../../infrastructure/runtime/env.ts";
import type { Database, PreparedStatement } from "../../infrastructure/storage/contracts.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { normalizeDeviceProfile } from "./device.domain.ts";
import { readAccountDevices, readDeviceBindingStatus, updateBoundDevice, writeLoginBinding } from "./device.repository.ts";
import type { AccountDeviceInfo, DeviceProfile } from "./device.types.ts";

export async function readDeviceStatus(env: Env, deviceId: string) {
  return readDeviceBindingStatus(await ensureUserSchema(env), deviceId);
}

export async function listAccountDevices(
  env: Env,
  userId: number,
  currentDeviceRowId: number,
): Promise<AccountDeviceInfo[]> {
  return readAccountDevices(await ensureUserSchema(env), userId, currentDeviceRowId);
}

export function bindLoginDevice(
  db: Database, userId: number, deviceId: string, profile: DeviceProfile,
  verifiedPasswordHash: string, sessionInsert: PreparedStatement,
) {
  return writeLoginBinding(db, userId, deviceId, normalizeDeviceProfile(profile), beijingTimestamp(),
    verifiedPasswordHash, sessionInsert);
}

export async function syncUserDevice(
  env: Env,
  userId: number,
  deviceRowId: number,
  deviceId: string,
  profile: DeviceProfile,
) {
  return updateBoundDevice(await ensureUserSchema(env), userId, deviceRowId, deviceId, normalizeDeviceProfile(profile),
    beijingTimestamp());
}
