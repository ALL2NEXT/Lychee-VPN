import { ADMIN_STATE_PATH } from "../../contracts/admin-api.ts";
import type { Env } from "../infrastructure/runtime/env.ts";
import { json } from "../infrastructure/http/responses.ts";
import { readAdminState, saveAdminState } from "../modules/subscription/index.ts";

export async function handleAdminState(path: string, request: Request, env: Env) {
  if (path !== ADMIN_STATE_PATH) return null;
  if (request.method === "GET") return json(await readAdminState(env));
  if (request.method !== "PUT") return null;
  const incoming: unknown = await request.json();
  try {
    const state = await saveAdminState(env, incoming);
    return json({ ok: true, state });
  } catch (error) {
    return json({ ok: false, error: error instanceof Error ? error.message : String(error) }, 400);
  }
}
