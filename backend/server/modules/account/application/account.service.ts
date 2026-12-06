import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../../infrastructure/runtime/observability.ts";
import { ensureUserSchema } from "../../../infrastructure/storage/user-schema.ts";
import { cleanText } from "../../../shared/values.ts";
import { bindLoginDevice, listAccountDevices, readDeviceStatus, syncUserDevice, type DeviceProfile } from "../../device/index.ts";
import { prepareSessionIssue, type AuthContext } from "../../session/index.ts";
import { isFormalAccount, verifyAccountPassword } from "../domain/account.domain.ts";
import {
  deleteAuthenticatedUser, publicAccount, readLoginCredentials, readStoredPassword, readUserWithTraffic, updateNickname,
} from "../repository/account.repository.ts";

export async function loginAccount(env: Env, deviceId: string, email: string, password: string, profile: DeviceProfile) {
  const db = await ensureUserSchema(env);
  const currentDevice = await readDeviceStatus(env, deviceId);
  if (currentDevice.deviceBanned) return { ok: false, error: "device_banned" } as const;
  const row = await readLoginCredentials(db, email);
  if (!row || !(await verifyAccountPassword(password, cleanText(row.password_hash)))) {
    return { ok: false, error: "invalid_login_credentials" } as const;
  }
  if (cleanText(row.status) === "banned") return { ok: false, error: "account_banned" } as const;
  const userId = Number(row.id);
  const issue = await prepareSessionIssue(db, row.uid, deviceId);
  if (!await bindLoginDevice(db, userId, deviceId, profile, row.password_hash, issue.insert)) {
    if ((await readDeviceStatus(env, deviceId)).deviceBanned) return { ok: false, error: "device_banned" } as const;
    if ((await readLoginCredentials(db, email))?.status === "banned") return { ok: false, error: "account_banned" } as const;
    return { ok: false, error: "invalid_login_credentials" } as const;
  }
  observeRequestUser(env, { userId, uid: row.uid, deviceId }, "login");
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, userId)), session: issue.tokens } as const;
}

export async function deleteOwnAccount(env: Env, auth: AuthContext, password: string) {
  const db = await ensureUserSchema(env);
  const stored = await readStoredPassword(db, auth.userId);
  if (!stored || !isFormalAccount(stored) || !(await verifyAccountPassword(password, cleanText(stored.password_hash)))) {
    return { ok: false, error: "invalid_account_password" } as const;
  }
  if (!await deleteAuthenticatedUser(db, auth.userId, stored.password_hash, auth.sessionId)) {
    return { ok: false, error: "session_revoked" } as const;
  }
  return { ok: true } as const;
}

export async function updateOwnProfile(env: Env, auth: AuthContext, nickname: string) {
  if (!nickname) return { ok: false, error: "invalid_profile" } as const;
  const db = await ensureUserSchema(env);
  if (!await updateNickname(db, auth.userId, nickname)) return { ok: false, error: "account_not_found" } as const;
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, auth.userId)) } as const;
}

export async function listOwnAccountDevices(env: Env, auth: AuthContext) {
  const devices = await listAccountDevices(env, auth.userId, auth.deviceRowId);
  if (!devices.some((device) => device.isCurrentDevice)) {
    return { ok: false, error: "session_revoked" } as const;
  }
  return { ok: true, devices } as const;
}

export async function syncAccount(env: Env, auth: AuthContext, profile: DeviceProfile) {
  if (!await syncUserDevice(env, auth.userId, auth.deviceRowId, auth.deviceId, profile)) {
    return { ok: false, error: "session_revoked" } as const;
  }
  const user = await readUserWithTraffic(env, auth.userId);
  if (!user) return { ok: false, error: "session_revoked" } as const;
  return { ok: true, account: publicAccount(user) } as const;
}
