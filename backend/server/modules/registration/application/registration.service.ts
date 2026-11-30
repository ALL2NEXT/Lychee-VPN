import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../../infrastructure/runtime/observability.ts";
import { ensureUserSchema } from "../../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { defaultNickname, hashAccountPassword, isFormalAccount, publicAccount, randomPublicUid, readUserWithTraffic } from "../../account/index.ts";
import { normalizeDeviceProfile, readDeviceContext, syncUserDevice, type DeviceProfile } from "../../device/index.ts";
import { readAppSettings } from "../../subscription/index.ts";
import { emailExists, insertRegistration } from "../repository/registration.repository.ts";

export async function syncRegisteredDevice(env: Env, deviceId: string, profile: DeviceProfile) {
  const identity = await syncUserDevice(env, deviceId, profile);
  if (identity?.userStatus === "banned") return { ok: false, error: "account_banned" } as const;
  if (identity?.deviceBanned) return { ok: false, error: "device_banned", deviceBlocked: true } as const;
  if (!identity || identity.userId <= 0) return { ok: false, error: "account_not_found" } as const;
  const user = await readUserWithTraffic(env, identity.userId);
  if (!user || !isFormalAccount(user)) return { ok: false, error: "account_not_found" } as const;
  user.deviceBlocked = identity.deviceBanned;
  observeRequestUser(env, identity);
  return { ok: true, account: publicAccount(user), deviceBlocked: identity.deviceBanned } as const;
}

export async function registerAccount(env: Env, input: {
  deviceId: string;
  email: string;
  password: string;
  registrationCode: string;
  registrationIp: string;
  profile: DeviceProfile;
}) {
  const { deviceId, email, password, registrationCode, registrationIp, profile } = input;
  const db = await ensureUserSchema(env);
  const currentDevice = await readDeviceContext(env, deviceId);
  if (currentDevice?.userStatus === "banned") return { ok: false, error: "account_banned" } as const;
  if (currentDevice?.deviceBanned) return { ok: false, error: "device_banned" } as const;
  const settings = await readAppSettings(env);
  if (!settings.registrationEnabled) return { ok: false, error: "registration_disabled" } as const;
  if (settings.requireAdminRegistrationCode && !registrationCode) return { ok: false, error: "registration_code_required" } as const;
  if (await emailExists(db, email)) return { ok: false, error: "email_already_bound" } as const;

  const uid = randomPublicUid();
  const now = beijingTimestamp();
  const passwordHash = await hashAccountPassword(password);
  const registration = {
    uid, nickname: defaultNickname(uid), email, passwordHash, now, registrationIp, registrationCode, deviceId,
    profile: normalizeDeviceProfile(profile),
  };
  let created;
  try {
    created = await insertRegistration(db, registration);
  } catch (error) {
    if (await emailExists(db, email)) return { ok: false, error: "email_already_bound" } as const;
    throw error;
  }
  if (created < 1) {
    const latestDevice = await readDeviceContext(env, deviceId);
    if (latestDevice?.deviceBanned) return { ok: false, error: "device_banned" } as const;
    if (latestDevice?.userStatus === "banned") return { ok: false, error: "account_banned" } as const;
    return { ok: false, error: "invalid_registration_code" } as const;
  }
  const identity = await readDeviceContext(env, deviceId);
  if (!identity || identity.uid !== uid) throw new Error("account_create_failed");
  observeRequestUser(env, identity);
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, identity.userId)) } as const;
}
