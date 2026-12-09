import type { Env } from "../../../infrastructure/runtime/env.ts";
import { usersDb } from "../../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import {
  getDeviceLoginPolicy, getUserDeviceLimitOverride, normalizeDeviceProfile, readDeviceSessions, readLoginQuota,
  revokeUserDeviceSessions, revokeUserSessions, saveDeviceLoginPolicy, saveUserDeviceLimit,
} from "../../device/index.ts";
import { normalizeNickname, normalizeUserIdentityType } from "../domain/account.domain.ts";
import { deleteUser, publicAccount, readUser, resolveUserIdentity } from "../repository/account.repository.ts";
import {
  deleteUsers, readAdminUserIpRelations as readIpRelations, readAdminUserList, updateUserStatus,
  updateUsersStatus, writeUserAndDevicePatch,
} from "../repository/account-admin.repository.ts";
import type { AdminUserListCursor } from "../repository/account-admin.repository.ts";

export { resolveUserIdentity };

export async function listAdminUsers(
  env: Env,
  filters: { limit: number; status: "active" | "banned" | ""; identityType: "human" | "bot" | ""; q: string; cursor: string },
) {
  let cursor: AdminUserListCursor | null = null;
  if (filters.cursor) {
    const separator = filters.cursor.lastIndexOf("~");
    const createdAt = separator > 0 ? filters.cursor.slice(0, separator) : "";
    const id = Number(separator > 0 ? filters.cursor.slice(separator + 1) : NaN);
    if (!createdAt || !Number.isFinite(Date.parse(createdAt)) || !Number.isSafeInteger(id) || id < 1) {
      return { ok: false, error: "invalid_cursor" } as const;
    }
    cursor = { createdAt, id };
  }
  const page = await readAdminUserList(usersDb(env), {
    ...filters,
    cursor,
    now: new Date().toISOString(),
  });
  const last = page.last;
  return {
    ok: true,
    limit: filters.limit,
    totalCount: page.totalCount,
    users: page.users,
    nextCursor: page.hasMore && last ? `${last.createdAt}~${last.id}` : null,
    generatedAt: beijingTimestamp(),
  } as const;
}

export async function readAdminUserIpRelations(env: Env, reference: string) {
  const identity = await resolveUserIdentity(env, reference);
  if (!identity) return null;
  const relations = await readIpRelations(usersDb(env), identity.uid);
  return { ok: true, uid: identity.uid, relations };
}

export async function changeUsersStatus(env: Env, accountIds: string[], status: string) {
  return updateUsersStatus(usersDb(env), accountIds, status);
}

export async function removeUsers(env: Env, accountIds: string[]) {
  return deleteUsers(usersDb(env), accountIds);
}

export async function changeUserStatus(env: Env, reference: string, status: "active" | "banned") {
  const identity = await resolveUserIdentity(env, reference);
  if (!identity || !await updateUserStatus(usersDb(env), identity.userId, status)) return null;
  return { ok: true, uid: identity.uid, status };
}

export async function removeUser(env: Env, reference: string) {
  const identity = await resolveUserIdentity(env, reference);
  if (!identity || !await deleteUser(usersDb(env), identity.userId)) return null;
  return { ok: true, uid: identity.uid };
}

export async function updateAdminUser(env: Env, userId: number, body: Record<string, unknown>) {
  const db = usersDb(env);
  const user: { nickname?: string; identityType?: string } = {};
  if (Object.hasOwn(body, "nickname")) {
    const nickname = normalizeNickname(body.nickname);
    if (!nickname) return { ok: false, error: "invalid_nickname" } as const;
    user.nickname = nickname;
  }
  if (Object.hasOwn(body, "identityType")) {
    const identityType = normalizeUserIdentityType(body.identityType);
    if (identityType !== body.identityType) return { ok: false, error: "invalid_user_identity_type" } as const;
    user.identityType = identityType;
  }
  const { brand, model, androidVersion, appVersion } = body;
  const normalized = normalizeDeviceProfile({ brand, model, androidVersion, appVersion });
  const device: { brand?: string; model?: string; androidVersion?: string; appVersion?: string } = {};
  for (const field of ["brand", "model", "androidVersion", "appVersion"] as const) {
    if (Object.hasOwn(body, field)) device[field] = normalized[field];
  }
  if (!Object.keys(user).length && !Object.keys(device).length) return { ok: false, error: "no_user_changes" } as const;
  const changed = await writeUserAndDevicePatch(db, userId, user, device);
  if (changed < 1) return { ok: false, error: "account_not_found" } as const;
  return { ok: true, user: publicAccount(await readUser(env, userId)) } as const;
}

export async function readAdminDeviceLoginPolicy(env: Env) {
  return { ok: true, policy: await getDeviceLoginPolicy(env) };
}

export async function updateAdminDeviceLoginPolicy(env: Env, value: unknown) {
  if (!await saveDeviceLoginPolicy(env, value)) return { ok: false, error: "invalid_device_login_policy" } as const;
  return { ok: true, policy: await getDeviceLoginPolicy(env) } as const;
}

export async function readAdminUserDeviceSessions(env: Env, reference: string) {
  const identity = await resolveUserIdentity(env, reference);
  if (!identity) return null;
  const [devices, quota, userMaxDevices] = await Promise.all([
    readDeviceSessions(env, identity.userId),
    readLoginQuota(env, identity.userId, ""),
    getUserDeviceLimitOverride(env, identity.userId),
  ]);
  return { ok: true, uid: identity.uid, devices, quota, userMaxDevices };
}

export async function updateAdminUserDeviceLimit(env: Env, reference: string, maxDevices: number | null) {
  const identity = await resolveUserIdentity(env, reference);
  if (!identity) return null;
  await saveUserDeviceLimit(env, identity.userId, maxDevices);
  return readAdminUserDeviceSessions(env, identity.uid);
}

export async function revokeAdminUserDevice(env: Env, reference: string, deviceRowId: number) {
  const identity = await resolveUserIdentity(env, reference);
  if (!identity) return null;
  const revokedSessions = await revokeUserDeviceSessions(env, identity.userId, deviceRowId);
  return { ok: true, uid: identity.uid, revokedSessions };
}

export async function revokeAdminUserDevices(env: Env, reference: string) {
  const identity = await resolveUserIdentity(env, reference);
  if (!identity) return null;
  const revokedSessions = await revokeUserSessions(env, identity.userId);
  return { ok: true, uid: identity.uid, revokedSessions };
}
