import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { handleClientTransport } from "../infrastructure/transport/client-transport.ts";
import { pruneSystemLogs } from "../modules/system-log/index.ts";
import { pruneAuthData } from "../modules/auth/index.ts";
import { observeRequest } from "../middleware/observe-request.ts";
import { dispatchBackendRequest } from "./router.ts";

export async function fetchBackend(
  request: Request,
  env: Env,
  ctx?: BackendExecutionContext,
) {
  const requestEnv = ctx ? { ...env, defer: (task: Promise<unknown>) => ctx.waitUntil(task) } : env;
  return handleClientTransport(request, requestEnv, (inner) => observeRequest(inner, requestEnv, dispatchBackendRequest, ctx));
}

export function scheduledBackend(env: Env, ctx: BackendExecutionContext) {
  ctx.waitUntil(Promise.all([pruneSystemLogs(env), pruneAuthData(env)]));
}
