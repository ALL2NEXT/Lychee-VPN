import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../../infrastructure/runtime/observability.ts";
import { ensureUserSchema } from "../../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { defaultNickname, hashAccountPassword, publicAccount, randomPublicUid, readUserWithTraffic } from "../../account/index.ts";
import { consumeEnrollment, createCredentials } from "../../auth/index.ts";
import { normalizeDeviceProfile, readDeviceContext, type DeviceProfile } from "../../device/index.ts";
import { readAppSettings } from "../../subscription/index.ts";
import { canRegisterDevice, emailCodeAvailable, emailExists, insertRegistration } from "../repository/registration.repository.ts";

export async function registerAccount(env: Env, input: {
  deviceId: string;
  email: string;
  password: string;
  registrationCode: string;
  registrationIp: string;
  profile: DeviceProfile;
  codeHash: string;
  proof: NonNullable<Awaited<ReturnType<typeof consumeEnrollment>>>;
}) {
  const { deviceId, email, password, registrationCode, registrationIp, profile, codeHash, proof } = input;
  const db = await ensureUserSchema(env);
  const currentDevice = await readDeviceContext(env, deviceId);
  if (currentDevice?.userStatus === "banned") return { ok: false, error: "account_banned" } as const;
  if (currentDevice?.deviceBanned) return { ok: false, error: "device_banned" } as const;
  const settings = await readAppSettings(env);
  if (!settings.registrationEnabled) return { ok: false, error: "registration_disabled" } as const;
  if (settings.requireAdminRegistrationCode && !registrationCode) return { ok: false, error: "registration_code_required" } as const;
  if (!await emailCodeAvailable(db, email, codeHash) || await emailExists(db, email)) {
    return { ok: false, error: "invalid_email_code" } as const;
  }
  if (!await canRegisterDevice(db, deviceId, proof.thumbprint)) {
    return { ok: false, error: "device_binding_conflict" } as const;
  }

  const uid = randomPublicUid();
  const now = beijingTimestamp();
  const sessionId = crypto.randomUUID();
  const [passwordHash, credentials] = await Promise.all([hashAccountPassword(password), createCredentials(env)]);
  const registration = {
    uid, nickname: defaultNickname(uid), email, passwordHash, now, registrationIp, registrationCode, deviceId,
    codeHash, proof, sessionId, credentials,
    profile: normalizeDeviceProfile(profile),
  };
  let created;
  try {
    created = await insertRegistration(db, registration);
  } catch (error) {
    if (await emailExists(db, email)) return { ok: false, error: "invalid_email_code" } as const;
    throw error;
  }
  if (created < 1) {
    const latestDevice = await readDeviceContext(env, deviceId);
    if (latestDevice?.deviceBanned) return { ok: false, error: "device_banned" } as const;
    if (latestDevice?.userStatus === "banned") return { ok: false, error: "account_banned" } as const;
    if (!await emailCodeAvailable(db, email, codeHash)) return { ok: false, error: "invalid_email_code" } as const;
    if (!await canRegisterDevice(db, deviceId, proof.thumbprint)) return { ok: false, error: "device_binding_conflict" } as const;
    return { ok: false, error: "invalid_registration_code" } as const;
  }
  const user = await db.prepare("SELECT id FROM users_mb WHERE uid = ?").bind(uid).first<{ id: number }>();
  if (!user) throw new Error("account_create_failed");
  observeRequestUser(env, { userId: user.id, uid, deviceId });
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, user.id)), sessionId, ...credentials.tokens } as const;
}
