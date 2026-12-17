import type { BackendExecutionContext, Env } from "../infrastructure/runtime/env.ts";
import { normalizeClientIp } from "../infrastructure/http/client-ip.ts";
import { handleClientTransport } from "../infrastructure/transport/client-transport.ts";
import { recordUserIpRelation } from "../modules/device/index.ts";
import type { RequestUserIdentity } from "../shared/observability.ts";

export async function observeRequest(
  request: Request, env: Env, dispatch: (request: Request, env: Env) => Promise<Response>,
  execution?: BackendExecutionContext,
) {
  const requestTime = Date.now();
  const ip = normalizeClientIp(request.headers.get("cf-connecting-ip"));
  let user: RequestUserIdentity | null = null;
  let isSubscription = false;
  const observed: Env = { ...env };
  observed.__requestUserSink = identity => { user = identity; };
  observed.requestIp = ip;
  let result: Response | undefined;
  try {
    result = await handleClientTransport(request, observed, async inner => {
      isSubscription = new URL(inner.url).pathname.startsWith("/api/subscription/");
      return dispatch(inner, observed);
    });
    return result;
  } finally {
    const persist = recordUserIpRelation(env, user, {
      ip,
      isSubscription,
      status: result?.status ?? 500,
      occurredAt: new Date(requestTime).toISOString(),
    });
    if (execution) execution.waitUntil(persist);
    else await persist;
  }
}
