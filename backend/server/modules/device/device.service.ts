import type { Env } from "../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../infrastructure/runtime/observability.ts";
import type { Database } from "../../infrastructure/storage/contracts.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { cleanText } from "../../shared/values.ts";
import { normalizeDeviceId, normalizeDeviceProfile } from "./device.domain.ts";
import { readAccountDevices, readBindingAccount, readDeviceContextFromDb, writeDeviceBinding } from "./device.repository.ts";
import type { AccountDeviceInfo, DeviceProfile } from "./device.types.ts";

export async function readDeviceContext(env: Env, value: unknown) {
  const deviceId = normalizeDeviceId(value);
  return deviceId ? readDeviceContextFromDb(await ensureUserSchema(env), deviceId) : null;
}

export async function listAccountDevices(
  env: Env,
  userId: number,
  currentDeviceId: string,
): Promise<AccountDeviceInfo[]> {
  return readAccountDevices(await ensureUserSchema(env), userId, currentDeviceId);
}

export async function resolveDeviceIdentity(env: Env, value: unknown) {
  const context = await readDeviceContext(env, value);
  if (!context || context.deviceBanned || !context.registered || context.userStatus !== "active" || context.userId <= 0) {
    return null;
  }
  observeRequestUser(env, context);
  return context;
}

export async function attachDeviceToUser(
  env: Env, userId: number, deviceId: string, profile: DeviceProfile, allowTransfer = false,
) {
  return bindDevice(await ensureUserSchema(env), userId, deviceId, profile, allowTransfer);
}

async function bindDevice(
  db: Database, userId: number, deviceId: string, profile: DeviceProfile, allowTransfer: boolean,
) {
  const normalized = normalizeDeviceProfile(profile);
  const now = beijingTimestamp();
  const existing = await readDeviceContextFromDb(db, deviceId);
  if (existing?.deviceBanned) return false;
  const user = await readBindingAccount(db, userId);
  if (!user || cleanText(user.status) !== "active") return false;
  return writeDeviceBinding(db, userId, deviceId, normalized, now, allowTransfer);
}

export async function syncUserDevice(
  env: Env,
  deviceId: string,
  profile: DeviceProfile,
) {
  const db = await ensureUserSchema(env);
  const existing = await readDeviceContextFromDb(db, deviceId);
  if (existing && (existing.deviceBanned || existing.userStatus === "banned")) {
    return existing;
  }
  if (existing && existing.userId > 0) {
    if (!existing.registered) return null;
    await bindDevice(db, existing.userId, deviceId, profile, false);
    return readDeviceContextFromDb(db, deviceId);
  }

  return null;
}
