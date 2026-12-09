import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../../infrastructure/runtime/observability.ts";
import { usersDb } from "../../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { defaultNickname, hashAccountPassword, publicAccount, randomPublicUid, readUserWithTraffic } from "../../account/index.ts";
import { normalizeDeviceProfile, readDeviceStatus, type DeviceProfile } from "../../device/index.ts";
import { prepareSessionIssue } from "../../session/index.ts";
import { readRegistrationPolicy } from "../../configuration/index.ts";
import { emailExists, insertRegistration } from "../repository/registration.repository.ts";

export async function registerAccount(env: Env, input: {
  deviceId: string;
  email: string;
  password: string;
  registrationCode: string;
  registrationIp: string;
  profile: DeviceProfile;
}) {
  const { deviceId, email, password, registrationCode, registrationIp, profile } = input;
  const db = usersDb(env);
  const currentDevice = await readDeviceStatus(env, deviceId);
  if (currentDevice.accountBanned) return { ok: false, error: "account_banned" } as const;
  if (currentDevice.deviceBanned) return { ok: false, error: "device_banned" } as const;
  const settings = await readRegistrationPolicy(env);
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
  const issue = await prepareSessionIssue(db, uid, deviceId);
  let userId;
  try {
    userId = await insertRegistration(db, registration, issue.insert);
  } catch (error) {
    if (await emailExists(db, email)) return { ok: false, error: "email_already_bound" } as const;
    throw error;
  }
  if (!userId) {
    const latestDevice = await readDeviceStatus(env, deviceId);
    if (latestDevice.deviceBanned) return { ok: false, error: "device_banned" } as const;
    if (latestDevice.accountBanned) return { ok: false, error: "account_banned" } as const;
    const latestPolicy = await readRegistrationPolicy(env);
    if (!latestPolicy.registrationEnabled) return { ok: false, error: "registration_disabled" } as const;
    if (latestPolicy.requireAdminRegistrationCode && !registrationCode) return { ok: false, error: "registration_code_required" } as const;
    return { ok: false, error: "invalid_registration_code" } as const;
  }
  observeRequestUser(env, { userId, uid, deviceId }, "registration");
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, userId)), session: issue.tokens } as const;
}
