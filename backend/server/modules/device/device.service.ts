import type { Env } from "../../infrastructure/runtime/env.ts";
import type { Database, PreparedStatement } from "../../infrastructure/storage/contracts.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { normalizeDeviceLoginPolicy, normalizeDeviceProfile } from "./device.domain.ts";
import { readDeviceBindingStatus, updateBoundDevice, writeLoginBinding } from "./device.repository.ts";
import {
  consumeLoginDeviceChallenge, readActiveSessionDevices, readDeviceLoginPolicy as readPolicy,
  readDeviceLoginQuota as readQuota, revokeDeviceSessions as revokeDeviceSessionsFromDb,
  revokeOtherDeviceSessions as revokeOtherDeviceSessionsFromDb, revokeSelectedChallengeDevices,
  readUserDeviceLimitOverride, writeDeviceLoginPolicy as writePolicy, writeUserDeviceLimitOverride,
} from "./device-login.repository.ts";
import type { AccountDeviceInfo, DeviceProfile } from "./device.types.ts";

export async function readDeviceStatus(env: Env, deviceId: string) {
  return readDeviceBindingStatus(await ensureUserSchema(env), deviceId);
}

export async function listAccountDevices(
  env: Env,
  userId: number,
  currentDeviceRowId: number,
): Promise<AccountDeviceInfo[]> {
  return readActiveSessionDevices(
    await ensureUserSchema(env), userId, currentDeviceRowId, new Date().toISOString(),
  );
}

export function bindLoginDevice(
  db: Database,
  userId: number,
  deviceId: string,
  profile: DeviceProfile,
  verifiedPasswordHash: string,
  sessionInsert: PreparedStatement,
  options: { beforeStatements?: PreparedStatement[]; challengeGuard?: { hash: string; usedAt: string } } = {},
) {
  return writeLoginBinding(
    db, userId, deviceId, normalizeDeviceProfile(profile), beijingTimestamp(), verifiedPasswordHash,
    sessionInsert, options,
  );
}

export async function readLoginQuota(env: Env, userId: number, deviceId: string) {
  return readQuota(await ensureUserSchema(env), userId, deviceId, new Date().toISOString());
}

export async function readDeviceSessions(
  env: Env, userId: number, currentDeviceRowId = 0, excludedDeviceId = "",
) {
  return readActiveSessionDevices(
    await ensureUserSchema(env), userId, currentDeviceRowId, new Date().toISOString(), excludedDeviceId,
  );
}

export async function getDeviceLoginPolicy(env: Env) {
  return readPolicy(await ensureUserSchema(env));
}

export async function saveDeviceLoginPolicy(env: Env, value: unknown) {
  const policy = normalizeDeviceLoginPolicy(value);
  if (!policy) return false;
  return writePolicy(await ensureUserSchema(env), policy, new Date().toISOString());
}

export async function saveUserDeviceLimit(env: Env, userId: number, maxDevices: number | null) {
  return writeUserDeviceLimitOverride(await ensureUserSchema(env), userId, maxDevices, new Date().toISOString());
}

export async function getUserDeviceLimitOverride(env: Env, userId: number) {
  return readUserDeviceLimitOverride(await ensureUserSchema(env), userId);
}

export async function revokeUserDeviceSessions(env: Env, userId: number, deviceRowId: number, reason = "admin_revoke") {
  return revokeDeviceSessionsFromDb(
    await ensureUserSchema(env), userId, deviceRowId, new Date().toISOString(), reason,
  );
}

export async function revokeUserSessions(env: Env, userId: number, reason = "admin_revoke") {
  return revokeOtherDeviceSessionsFromDb(
    await ensureUserSchema(env), userId, 0, new Date().toISOString(), reason,
  );
}

export async function revokeOwnDeviceSessions(env: Env, userId: number, deviceRowId: number) {
  return revokeDeviceSessionsFromDb(
    await ensureUserSchema(env), userId, deviceRowId, new Date().toISOString(), "remote_logout",
  );
}

export async function revokeOwnOtherDeviceSessions(env: Env, userId: number, currentDeviceRowId: number) {
  return revokeOtherDeviceSessionsFromDb(
    await ensureUserSchema(env), userId, currentDeviceRowId, new Date().toISOString(), "remote_logout",
  );
}

export async function completeLoginFromDeviceChallenge(
  db: Database,
  input: {
    userId: number;
    deviceId: string;
    profile: DeviceProfile;
    passwordHash: string;
    sessionInsert: PreparedStatement;
    challengeHash: string;
    selectedDeviceRowIds: number[];
    now: string;
  },
) {
  const usedAt = `${input.now}|${crypto.randomUUID()}`;
  const consume = consumeLoginDeviceChallenge(db, { ...input, usedAt });
  const revoke = revokeSelectedChallengeDevices(db, {
    userId: input.userId,
    selectedDeviceRowIds: input.selectedDeviceRowIds,
    challengeHash: input.challengeHash,
    now: input.now,
    usedAt,
  });
  return writeLoginBinding(
    db,
    input.userId,
    input.deviceId,
    normalizeDeviceProfile(input.profile),
    input.now,
    input.passwordHash,
    input.sessionInsert,
    { beforeStatements: [consume, revoke], challengeGuard: { hash: input.challengeHash, usedAt } },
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
    await ensureUserSchema(env), userId, deviceRowId, deviceId, normalizeDeviceProfile(profile), beijingTimestamp(),
  );
}
