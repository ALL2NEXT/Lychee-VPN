import type { Env } from "../../infrastructure/runtime/env.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../shared/time.ts";
import { cleanText } from "../../shared/values.ts";
import { readDeviceInventory, readDeviceRelations } from "./device-admin.repository.ts";
import { readUserIpRelations } from "./user-ip.repository.ts";

export async function listDeviceInventory(env: Env, limit: number) {
  const records = await readDeviceInventory(usersDb(env), limit);
  const devices = records.map(({ activeBansJson, ...device }) => {
    let parsed: unknown = [];
    try {
      parsed = JSON.parse(activeBansJson || "[]");
    } catch {
      parsed = [];
    }
    const activeBans = Array.isArray(parsed) ? parsed.flatMap((value) => {
      if (!value || typeof value !== "object") return [];
      const ban = value as Record<string, unknown>;
      const sourceUid = cleanText(ban.sourceUid);
      const reason = cleanText(ban.reason);
      if (!sourceUid || !reason) return [];
      return [{ sourceUid, reason, bannedAt: cleanText(ban.bannedAt) }];
    }) : [];
    return { ...device, activeBans };
  });
  return { ok: true, devices, generatedAt: beijingTimestamp() };
}

export async function listDeviceRelations(env: Env, limit: number) {
  const relations = await readDeviceRelations(usersDb(env), limit);
  return { ok: true, relations, generatedAt: beijingTimestamp() };
}

export async function listAccountDeviceIpRelations(env: Env, filters: Parameters<typeof readUserIpRelations>[1]) {
  return readUserIpRelations(env, filters);
}
