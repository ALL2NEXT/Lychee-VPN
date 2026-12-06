import type { Env } from "../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { randomCode } from "../../shared/random-code.ts";
import { publicAccount, readUserWithTraffic } from "../account/index.ts";
import type { AuthContext } from "../session/index.ts";
import { findUnusedCard, insertVipCodes, readVipCodes, redeemCard } from "./membership.repository.ts";

export async function activateMembership(env: Env, auth: AuthContext, code: string) {
  const db = await ensureUserSchema(env);
  const card = await findUnusedCard(db, code);
  if (!card) return { ok: false, error: "invalid_or_used_vip_card" } as const;

  const usedAt = beijingTimestamp();
  const addedDays = Number(card.duration_days);
  const [cardUpdate, accountUpdate] = await redeemCard(db, code, auth.userId, auth.uid, addedDays, usedAt);
  if (!cardUpdate.meta || Number(cardUpdate.meta.changes) < 1) {
    return { ok: false, error: "invalid_or_used_vip_card" } as const;
  }
  if (!accountUpdate.meta || Number(accountUpdate.meta.changes) < 1) throw new Error("vip_activation_update_failed");
  return { ok: true, account: publicAccount(await readUserWithTraffic(env, auth.userId)), addedDays } as const;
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
