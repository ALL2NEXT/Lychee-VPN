import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observeRequestUser } from "../../../infrastructure/runtime/observability.ts";
import { usersDb } from "../../../infrastructure/storage/user-schema.ts";
import { cleanText } from "../../../shared/values.ts";
import { isFutureTimestamp } from "../../../shared/time.ts";
import {
  bindLoginDevice, completeLoginFromDeviceChallenge, listAccountDevices, readDeviceSessions,
  readDeviceStatus, readLoginQuota, revokeOwnDeviceSessions, revokeOwnOtherDeviceSessions,
  syncUserDevice, type DeviceProfile,
} from "../../device/index.ts";
import {
  prepareLoginDeviceChallenge, prepareSessionIssue, readLoginDeviceChallenge, refreshLoginDeviceChallenge,
  type AuthContext,
} from "../../session/index.ts";
import { hashAccountPassword, isFormalAccount, verifyAccountPassword } from "../domain/account.domain.ts";
import {
  replacePassword, deleteAuthenticatedUser, publicAccount, readLoginCredentials, readLoginCredentialsById, readStoredPassword,
  readUserWithTraffic, updateNickname,
} from "../repository/account.repository.ts";

async function deviceLimitResponse(
  env: Env,
  userId: number,
  deviceId: string,
  challengeToken: string,
  expiresAt: string,
) {
  const [quota, devices] = await Promise.all([
    readLoginQuota(env, userId, deviceId),
    readDeviceSessions(env, userId, 0, deviceId),
  ]);
  return { ok: false, error: "device_limit_reached", challengeToken, expiresAt, quota, devices } as const;
}

async function createDeviceLimitChallenge(
  env: Env,
  db: ReturnType<typeof usersDb>,
  userId: number,
  uid: string,
  deviceId: string,
  passwordHash: string,
) {
  const challenge = await prepareLoginDeviceChallenge(db, userId, deviceId, passwordHash);
  const [inserted] = await db.batch([challenge.insert]);
  if (inserted.results.length !== 1) {
    const current = await readLoginCredentialsById(db, userId);
    if (current?.status === "banned") return { ok: false, error: "account_banned" } as const;
    if (!current || current.password_hash !== passwordHash) {
      return { ok: false, error: "invalid_login_credentials" } as const;
    }
    if ((await readDeviceStatus(env, deviceId)).deviceBanned) return { ok: false, error: "device_banned" } as const;
    return { ok: false, error: "invalid_login_credentials" } as const;
  }
  return deviceLimitResponse(env, userId, deviceId, challenge.token, challenge.expiresAt);
}

export async function loginAccount(env: Env, deviceId: string, email: string, password: string, profile: DeviceProfile) {
  const db = usersDb(env);
  const row = await readLoginCredentials(db, email);
  if (!row || !(await verifyAccountPassword(password, cleanText(row.password_hash)))) {
    return { ok: false, error: "invalid_login_credentials" } as const;
  }
  if (cleanText(row.status) === "banned") return { ok: false, error: "account_banned" } as const;
  if ((await readDeviceStatus(env, deviceId)).deviceBanned) return { ok: false, error: "device_banned" } as const;
  const userId = Number(row.id);
  const quota = await readLoginQuota(env, userId, deviceId);
  if (quota.requiredSignOutCount > 0) {
    return createDeviceLimitChallenge(env, db, userId, row.uid, deviceId, row.password_hash);
  }
  const issue = await prepareSessionIssue(db, row.uid, deviceId);
  if (!await bindLoginDevice(db, userId, deviceId, profile, row.password_hash, issue.insert)) {
    if ((await readDeviceStatus(env, deviceId)).deviceBanned) return { ok: false, error: "device_banned" } as const;
    const current = await readLoginCredentials(db, email);
    if (current?.status === "banned") return { ok: false, error: "account_banned" } as const;
    if (!current || current.password_hash !== row.password_hash) {
      return { ok: false, error: "invalid_login_credentials" } as const;
    }
    const latestQuota = await readLoginQuota(env, userId, deviceId);
    if (latestQuota.requiredSignOutCount > 0) {
      return createDeviceLimitChallenge(env, db, userId, row.uid, deviceId, row.password_hash);
    }
    return { ok: false, error: "invalid_login_credentials" } as const;
  }
  observeRequestUser(env, { userId, uid: row.uid, deviceId, sessionId: issue.sessionId }, "login");
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, userId)), session: issue.tokens } as const;
}

export async function completeLoginWithDeviceSelection(
  env: Env,
  challengeToken: unknown,
  selectedDeviceRowIds: number[],
  profile: DeviceProfile,
) {
  const db = usersDb(env);
  const challenge = await readLoginDeviceChallenge(db, challengeToken);
  const now = Date.now();
  if (!challenge || challenge.used_at || !isFutureTimestamp(challenge.expires_at, now)) {
    return { ok: false, error: "login_challenge_expired" } as const;
  }
  const current = await readLoginCredentialsById(db, Number(challenge.user_id));
  if (!current || current.password_hash !== challenge.password_hash) {
    return { ok: false, error: "login_challenge_expired" } as const;
  }
  if (current.status === "banned") return { ok: false, error: "account_banned" } as const;
  if ((await readDeviceStatus(env, challenge.device_id)).deviceBanned) {
    return { ok: false, error: "device_banned" } as const;
  }

  const userId = Number(challenge.user_id);
  const quota = await readLoginQuota(env, userId, challenge.device_id);
  const devices = await readDeviceSessions(env, userId, 0, challenge.device_id);
  const availableIds = new Set(devices.map((device) => device.id));
  if (selectedDeviceRowIds.length < quota.requiredSignOutCount) {
    return {
      ok: false,
      error: "device_limit_reached",
      challengeToken,
      expiresAt: challenge.expires_at,
      quota,
      devices,
    } as const;
  }
  if (selectedDeviceRowIds.some((deviceRowId) => !availableIds.has(deviceRowId))) {
    const refreshed = await refreshLoginDeviceChallenge(db, challenge);
    if (!refreshed) return { ok: false, error: "login_challenge_expired" } as const;
    return deviceLimitResponse(env, userId, challenge.device_id, refreshed.token, refreshed.expiresAt);
  }

  const issue = await prepareSessionIssue(db, current.uid, challenge.device_id);
  const transactionNow = new Date().toISOString();
  const issued = await completeLoginFromDeviceChallenge(db, {
    userId,
    deviceId: challenge.device_id,
    profile,
    passwordHash: challenge.password_hash,
    sessionInsert: issue.insert,
    challengeHash: challenge.challenge_hash,
    selectedDeviceRowIds,
    now: transactionNow,
  });
  if (!issued) {
    const latest = await readLoginDeviceChallenge(db, challengeToken);
    if (!latest || latest.used_at || !isFutureTimestamp(latest.expires_at)) {
      return { ok: false, error: "login_challenge_expired" } as const;
    }
    const latestUser = await readLoginCredentialsById(db, userId);
    if (latestUser?.status === "banned") return { ok: false, error: "account_banned" } as const;
    if (!latestUser || latestUser.password_hash !== latest.password_hash) {
      return { ok: false, error: "login_challenge_expired" } as const;
    }
    if ((await readDeviceStatus(env, challenge.device_id)).deviceBanned) {
      return { ok: false, error: "device_banned" } as const;
    }
    const refreshed = await refreshLoginDeviceChallenge(db, latest);
    if (!refreshed) return { ok: false, error: "login_challenge_expired" } as const;
    return deviceLimitResponse(env, userId, challenge.device_id, refreshed.token, refreshed.expiresAt);
  }
  observeRequestUser(env, { userId, uid: current.uid, deviceId: challenge.device_id, sessionId: issue.sessionId }, "login");
  return {
    ok: true,
    account: publicAccount(await readUserWithTraffic(env, userId)),
    session: issue.tokens,
  } as const;
}

export async function changePassword(env: Env, auth: AuthContext, password: string, next: string) {
  const db = usersDb(env);
  const stored = await readStoredPassword(db, auth.userId);
  if (!stored || !isFormalAccount(stored) || !await verifyAccountPassword(password, stored.password_hash)) return false;
  return replacePassword(db, auth.userId, auth.sessionId, stored.password_hash, await hashAccountPassword(next));
}

export async function deleteOwnAccount(env: Env, auth: AuthContext, password: string) {
  const db = usersDb(env);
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
  const db = usersDb(env);
  if (!await updateNickname(db, auth.userId, nickname)) return { ok: false, error: "account_not_found" } as const;
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, auth.userId)) } as const;
}

export async function listOwnAccountDevices(env: Env, auth: AuthContext) {
  const [devices, quota] = await Promise.all([
    listAccountDevices(env, auth.userId, auth.deviceRowId),
    readLoginQuota(env, auth.userId, auth.deviceId),
  ]);
  if (!devices.some((device) => device.isCurrentDevice)) {
    return { ok: false, error: "session_revoked" } as const;
  }
  const publicDevices = devices.map(({ deviceId: _deviceId, ...device }) => device);
  return { ok: true, devices: publicDevices, quota } as const;
}

export async function readOwnAccountDeviceQuota(env: Env, auth: AuthContext) {
  return { ok: true, quota: await readLoginQuota(env, auth.userId, auth.deviceId) } as const;
}

export async function revokeOwnAccountDevice(env: Env, auth: AuthContext, deviceRowId: number) {
  if (!Number.isSafeInteger(deviceRowId) || deviceRowId < 1) {
    return { ok: false, error: "invalid_device_id" } as const;
  }
  if (deviceRowId === auth.deviceRowId) return { ok: false, error: "current_device_cannot_be_revoked" } as const;
  const revokedSessions = await revokeOwnDeviceSessions(env, auth.userId, deviceRowId);
  return { ok: true, revokedSessions } as const;
}

export async function revokeOwnOtherAccountDevices(env: Env, auth: AuthContext) {
  const revokedSessions = await revokeOwnOtherDeviceSessions(env, auth.userId, auth.deviceRowId);
  return { ok: true, revokedSessions } as const;
}

export async function syncAccount(env: Env, auth: AuthContext, profile: DeviceProfile) {
  if (!await syncUserDevice(env, auth.userId, auth.deviceRowId, auth.deviceId, profile)) {
    return { ok: false, error: "session_revoked" } as const;
  }
  const user = await readUserWithTraffic(env, auth.userId);
  if (!user) return { ok: false, error: "session_revoked" } as const;
  return { ok: true, account: publicAccount(user) } as const;
}
