import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../../infrastructure/runtime/observability.ts";
import { ensureUserSchema } from "../../../infrastructure/storage/user-schema.ts";
import { cleanText } from "../../../shared/values.ts";
import { attachDeviceToUser, listAccountDevices, readDeviceContext, resolveDeviceIdentity, type DeviceProfile } from "../../device/index.ts";
import { isFormalAccount, verifyAccountPassword } from "../domain/account.domain.ts";
import {
  deleteUser, publicAccount, readLoginCredentials, readStoredPassword, readUser, readUserWithTraffic, updateNickname,
} from "../repository/account.repository.ts";

export async function loginAccount(env: Env, deviceId: string, email: string, password: string, profile: DeviceProfile) {
  const db = await ensureUserSchema(env);
  const currentDevice = await readDeviceContext(env, deviceId);
  if (currentDevice?.deviceBanned) return { ok: false, error: "device_banned" } as const;
  const row = await readLoginCredentials(db, email);
  if (!row || !(await verifyAccountPassword(password, cleanText(row.password_hash)))) {
    return { ok: false, error: "invalid_login_credentials" } as const;
  }
  if (cleanText(row.status) === "banned") return { ok: false, error: "account_banned" } as const;
  const userId = Number(row.id);
  if (!await attachDeviceToUser(env, userId, deviceId, profile, true)) {
    return { ok: false, error: "device_banned" } as const;
  }
  observeRequestUser(env, { userId, uid: row.uid, deviceId }, "login");
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, userId)) } as const;
}

export async function deleteOwnAccount(env: Env, deviceId: string, requestedUid: string, password: string) {
  const db = await ensureUserSchema(env);
  const identity = await readDeviceContext(env, deviceId);
  if (!identity || (requestedUid && requestedUid !== identity.uid)) {
    return { ok: false, error: "account_not_found" } as const;
  }
  if (identity.userStatus === "banned") return { ok: false, error: "account_banned" } as const;
  if (identity.deviceBanned) return { ok: false, error: "device_banned" } as const;
  const user = await readUser(env, identity.userId);
  if (!user) return { ok: false, error: "account_not_found" } as const;
  if (user.accountType === "banned") return { ok: false, error: "account_banned" } as const;
  const stored = await readStoredPassword(db, identity.userId);
  if (!stored || !isFormalAccount(stored) || !(await verifyAccountPassword(password, cleanText(stored.password_hash)))) {
    return { ok: false, error: "invalid_account_password" } as const;
  }
  if (!await deleteUser(db, identity.userId)) return { ok: false, error: "account_not_found" } as const;
  return { ok: true } as const;
}

export async function updateOwnProfile(env: Env, deviceId: string, nickname: string) {
  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity || !nickname) return { ok: false, error: "invalid_profile" } as const;
  const db = await ensureUserSchema(env);
  if (!await updateNickname(db, identity.userId, nickname)) return { ok: false, error: "account_not_found" } as const;
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, identity.userId)) } as const;
}

export async function listOwnAccountDevices(env: Env, deviceId: string) {
  // deviceId is the existing client identity credential. Resolve ownership from
  // its active binding; never accept a caller-supplied UID or device selector.
  const identity = await readDeviceContext(env, deviceId);
  if (!identity || !identity.registered || identity.deviceBanned ||
      identity.userStatus !== "active" || identity.userId <= 0) {
    return { ok: false, error: "account_access_denied" } as const;
  }

  const devices = await listAccountDevices(env, identity.userId, identity.deviceId);
  if (!devices.some((device) => device.isCurrentDevice)) {
    return { ok: false, error: "account_access_denied" } as const;
  }
  return { ok: true, devices } as const;
}
