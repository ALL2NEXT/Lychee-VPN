import type { Env } from "../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { cleanText } from "../../shared/values.ts";
import { randomCode } from "../../shared/random-code.ts";
import { publicAccount, readUserWithTraffic } from "../account/index.ts";
import { readDeviceContext, resolveDeviceIdentity } from "../device/index.ts";
import { findUnusedCard, insertVipCodes, readActivationAccount, readVipCodes, redeemCard } from "./membership.repository.ts";

export async function activateMembership(env: Env, deviceId: string, code: string) {
  const db = await ensureUserSchema(env);
  const currentDevice = await readDeviceContext(env, deviceId);
  if (!currentDevice || currentDevice.userId <= 0) return { ok: false, error: "account_not_found" } as const;
  if (currentDevice.userStatus === "banned") return { ok: false, error: "account_banned" } as const;
  if (currentDevice.deviceBanned) return { ok: false, error: "device_banned" } as const;
  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity) return { ok: false, error: "account_not_found" } as const;

  const user = await readActivationAccount(db, identity.userId);
  if (!user) return { ok: false, error: "account_not_found" } as const;
  if (cleanText(user.status) !== "active") return { ok: false, error: "account_banned" } as const;
  const card = await findUnusedCard(db, code);
  if (!card) return { ok: false, error: "invalid_or_used_vip_card" } as const;

  const usedAt = beijingTimestamp();
  const addedDays = Number(card.duration_days);
  const [cardUpdate, accountUpdate] = await redeemCard(db, code, identity.userId, identity.uid, addedDays, usedAt);
  if (!cardUpdate.meta || Number(cardUpdate.meta.changes) < 1) {
    return { ok: false, error: "invalid_or_used_vip_card" } as const;
  }
  if (!accountUpdate.meta || Number(accountUpdate.meta.changes) < 1) throw new Error("vip_activation_update_failed");
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, identity.userId)), addedDays } as const;
}

export async function openVipCodes(env: Env) {
  const db = await ensureUserSchema(env);
  return {
    async list(limit: number) {
      const codes = await readVipCodes(db, limit);
      return { ok: true, codes, generatedAt: beijingTimestamp() };
    },
    async issue(count: number, durationDays: number) {
      const codes = new Set<string>();
      while (codes.size < count) codes.add(randomCode("VIP"));
      const createdAt = beijingTimestamp();
      await insertVipCodes(db, codes, durationDays, createdAt);
      return { ok: true, codes: [...codes], durationDays, createdAt };
    },
  };
}
