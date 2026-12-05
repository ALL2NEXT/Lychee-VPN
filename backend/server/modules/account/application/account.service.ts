import type { Env } from "../../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../../infrastructure/storage/user-schema.ts";
import type { ClientAuth } from "../../../shared/client-auth.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { normalizeDeviceProfile, type DeviceProfile } from "../../device/index.ts";
import { verifyAccountPassword } from "./password.service.ts";
import { publicAccount, readStoredPassword, readUserWithTraffic, updateNickname } from "../repository/account.repository.ts";

export async function syncOwnAccount(env: Env, auth: ClientAuth, profile: DeviceProfile) {
  const db = await ensureUserSchema(env);
  const { brand, model, androidVersion, androidSdk, appVersion } = normalizeDeviceProfile(profile);
  await db.prepare(`UPDATE user_devices_mb SET last_seen_at = ?,
    brand = COALESCE(NULLIF(?, ''), brand), model = COALESCE(NULLIF(?, ''), model),
    android_version = COALESCE(NULLIF(?, ''), android_version), android_sdk = COALESCE(NULLIF(?, 0), android_sdk),
    app_version = COALESCE(NULLIF(?, ''), app_version) WHERE id = ? AND user_id = ?`)
    .bind(beijingTimestamp(), brand, model, androidVersion, androidSdk, appVersion, auth.deviceRowId, auth.userId).run();
  const user = await readUserWithTraffic(env, auth.userId);
  return user ? { ok: true, account: publicAccount(user), deviceBlocked: false } as const
    : { ok: false, error: "account_not_found" } as const;
}

export async function deleteOwnAccount(env: Env, auth: ClientAuth, password: string) {
  const db = await ensureUserSchema(env);
  const stored = await readStoredPassword(db, auth.userId);
  if (!stored || !await verifyAccountPassword(password, stored.password_hash)) {
    return { ok: false, error: "invalid_account_password" } as const;
  }
  const deleted = await db.prepare(`DELETE FROM users_mb WHERE id = ? AND password_hash = ? AND status = 'active'
    AND EXISTS (SELECT 1 FROM user_sessions_mb s WHERE s.id = ? AND s.user_id = users_mb.id AND s.revoked_at IS NULL)
    RETURNING id`).bind(auth.userId, stored.password_hash, auth.sessionId).first();
  return deleted ? { ok: true } as const : { ok: false, error: "account_not_found" } as const;
}

export async function updateOwnProfile(env: Env, auth: ClientAuth, nickname: string) {
  if (!nickname) return { ok: false, error: "invalid_profile" } as const;
  const db = await ensureUserSchema(env);
  if (!await updateNickname(db, auth.userId, nickname)) return { ok: false, error: "account_not_found" } as const;
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, auth.userId)) } as const;
}
