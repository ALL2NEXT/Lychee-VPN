import type { Env } from "../../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../../infrastructure/http/request.ts";
import { json } from "../../../infrastructure/http/responses.ts";
import type { ClientAuth } from "../../../shared/client-auth.ts";
import { normalizeNickname } from "../domain/account.domain.ts";
import { readPassword } from "../application/password.service.ts";
import { deleteOwnAccount, syncOwnAccount, updateOwnProfile } from "../application/account.service.ts";

export async function handleAccountSync(request: Request, env: Env, auth: ClientAuth) {
  const result = await syncOwnAccount(env, auth, await readJsonObject(request));
  return json(result, result.ok ? 200 : 404);
}

export async function handleAccountDelete(request: Request, env: Env, auth: ClientAuth) {
  const body = await readJsonObject(request);
  const result = await deleteOwnAccount(env, auth, readPassword(body.password));
  return json(result, result.ok ? 200 : result.error === "invalid_account_password" ? 401 : 404);
}

export async function handleAccountProfile(request: Request, env: Env, auth: ClientAuth) {
  const body = await readJsonObject(request);
  const result = await updateOwnProfile(env, auth, normalizeNickname(body.nickname));
  return json(result, result.ok ? 200 : result.error === "invalid_profile" ? 400 : 404);
}
