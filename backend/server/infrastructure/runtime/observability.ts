import type { Env } from "./env.ts";
import type { RequestUserIdentity } from "../../shared/observability.ts";

// Capture the resolved identity before a later request can rebind the device.
export function observeRequestUser(
  env: Env,
  identity: Pick<RequestUserIdentity, "userId" | "uid" | "deviceId" | "sessionId">,
  source: RequestUserIdentity["source"],
) {
  env.__requestUserSink?.({
    userId: identity.userId,
    uid: identity.uid,
    sessionId: identity.sessionId,
    deviceId: identity.deviceId,
    source,
  });
}
