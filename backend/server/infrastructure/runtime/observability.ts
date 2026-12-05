import type { Env } from "./env.ts";
import type { SystemLogDraft, RequestUserIdentity } from "../../shared/observability.ts";

export function truncate(value: unknown, maximum: number) {
  return String(value == null ? "" : value).replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f]/g, " ").trim().slice(0, maximum);
}

export function formatError(error: unknown) {
  const name = error instanceof Error ? error.name : "Error";
  const message = error instanceof Error ? error.message : String(error);
  return truncate(`${name}: ${message}`, 300);
}

export function createObservedEnv(
  env: Env,
  sink: (entry: SystemLogDraft) => void,
  userSink?: (identity: RequestUserIdentity) => void,
): Env {
  return new Proxy(env, {
    get(target, property, receiver) {
      if (property === "__systemLogSink") return sink;
      if (property === "__requestUserSink" && userSink) return userSink;
      return Reflect.get(target, property, receiver);
    },
  });
}

function outboundHost(input: RequestInfo | URL) {
  try {
    const rawUrl = input instanceof Request ? input.url : String(input);
    return new URL(rawUrl).hostname.toLowerCase().slice(0, 160);
  } catch {
    return "unknown-host";
  }
}

export async function observedFetch(
  env: Env | undefined,
  input: RequestInfo | URL,
  init?: RequestInit,
) {
  const startedAt = performance.now();
  const method = truncate(init?.method || (input instanceof Request ? input.method : "GET"), 16).toUpperCase();
  const host = outboundHost(input);
  try {
    const response = await fetch(input, init);
    const durationMs = Math.round(performance.now() - startedAt);
    env?.__systemLogSink?.({
      category: "outbound",
      method,
      path: host,
      status: response.status,
      durationMs,
      message: `${method} ${host} 返回 HTTP ${response.status}`,
    });
    return response;
  } catch (error) {
    const durationMs = Math.round(performance.now() - startedAt);
    env?.__systemLogSink?.({
      category: "outbound",
      method,
      path: host,
      durationMs,
      message: `${method} ${host} 请求失败`,
      details: formatError(error),
    });
    throw error;
  }
}

// Capture the resolved identity before a later request can rebind the device.
export function observeRequestUser(
  env: Env,
  identity: Pick<RequestUserIdentity, "userId" | "uid" | "deviceId">,
  source: RequestUserIdentity["source"] = "session",
) {
  env.__requestUserSink?.({
    userId: identity.userId,
    uid: identity.uid,
    deviceId: identity.deviceId,
    source,
  });
}
