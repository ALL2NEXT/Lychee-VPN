import type { Env } from "../../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp } from "../../../shared/time.ts";
import { randomRegistrationCode } from "../domain/registration.domain.ts";
import { insertCodes, readCodes, readCodeUsages } from "../repository/registration-codes.repository.ts";

export async function openRegistrationCodes(env: Env) {
  const db = await ensureUserSchema(env);
  return {
    async list(limit: number) {
      const codes = await readCodes(db, limit);
      return { ok: true, codes, generatedAt: beijingTimestamp() };
    },
    usages: (codeId: number) => readCodeUsages(db, codeId),
    async issue(count: number, maxUses: number) {
      const codes = new Set<string>();
      while (codes.size < count) codes.add(randomRegistrationCode());
      const createdAt = beijingTimestamp();
      await insertCodes(db, codes, createdAt, maxUses);
      return { ok: true, codes: [...codes], createdAt, maxUses };
    },
  };
}
