import type { Env } from "../../infrastructure/runtime/env.ts";
import type { Database, PreparedStatement } from "../../infrastructure/storage/contracts.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { normalizeDeviceProfile } from "./device.domain.ts";
import { readDeviceBindingStatus, updateBoundDevice, writeLoginBinding } from "./device.repository.ts";
import {
  readActiveSessionDevices,
  revokeDeviceSessions as revokeDeviceSessionsFromDb,
  revokeAccountSessions,
} from "./device-login.repository.ts";
import type { DeviceProfile } from "./device.types.ts";

export async function readDeviceStatus(env: Env, deviceId: string) {
  return readDeviceBindingStatus(usersDb(env), deviceId);
}

export function bindLoginDevice(
  db: Database,
  userId: number,
  deviceId: string,
  profile: DeviceProfile,
  verifiedPasswordHash: string,
  sessionInsert: PreparedStatement,
) {
  return writeLoginBinding(
    db, userId, deviceId, normalizeDeviceProfile(profile), beijingTimestamp(), verifiedPasswordHash,
    sessionInsert,
  );
}

export async function readDeviceSessions(
  env: Env, userId: number, currentDeviceRowId = 0,
) {
  return readActiveSessionDevices(
    usersDb(env), userId, currentDeviceRowId, new Date().toISOString(),
  );
}

export async function revokeUserDeviceSessions(env: Env, userId: number, deviceRowId: number, reason = "admin_revoke") {
  return revokeDeviceSessionsFromDb(
    usersDb(env), userId, deviceRowId, new Date().toISOString(), reason,
  );
}

export async function revokeUserSessions(env: Env, userId: number, reason = "admin_revoke") {
  return revokeAccountSessions(
    usersDb(env), userId, new Date().toISOString(), reason,
  );
}

export async function syncUserDevice(
  env: Env,
  userId: number,
  deviceRowId: number,
  deviceId: string,
  profile: DeviceProfile,
) {
  return updateBoundDevice(
    usersDb(env), userId, deviceRowId, deviceId, normalizeDeviceProfile(profile), beijingTimestamp(),
  );
}
