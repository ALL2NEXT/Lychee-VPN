import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { handleClientTransport } from "../infrastructure/transport/client-transport.ts";
import { pruneSystemLogs } from "../modules/system-log/system-log.repository.ts";
import { observeRequest } from "../middleware/observe-request.ts";
import { dispatchBackendRequest } from "./router.ts";

export async function fetchBackend(
  request: Request,
  env: Env,
  ctx?: BackendExecutionContext,
) {
  return handleClientTransport(request, env, (inner) => observeRequest(inner, env, dispatchBackendRequest, ctx));
}

export function scheduledBackend(env: Env, ctx: BackendExecutionContext) {
  ctx.waitUntil(pruneSystemLogs(env));
}
