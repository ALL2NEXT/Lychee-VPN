import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { pruneUserIpRelations } from "../modules/device/index.ts";
import { pruneSessionData } from "../modules/session/index.ts";
import { observeRequest } from "../middleware/observe-request.ts";
import { dispatchBackendRequest } from "./router.ts";

export async function fetchBackend(
  request: Request,
  env: Env,
  ctx?: BackendExecutionContext,
) {
  return observeRequest(
    request, env, (received, observed) => dispatchBackendRequest(received, observed, ctx), ctx,
  );
}

export function scheduledBackend(env: Env, ctx: BackendExecutionContext) {
  ctx.waitUntil(pruneUserIpRelations(env));
  ctx.waitUntil(pruneSessionData(env));
}
