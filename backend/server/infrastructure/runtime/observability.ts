import type { Env } from "./env.ts";
import type { SystemLogDraft, RequestUserIdentity, SystemLogRecordingSettings } from "../../shared/observability.ts";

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
  settings?: SystemLogRecordingSettings | null,
  taskSink?: (task: Promise<unknown>) => void,
): Env {
  return new Proxy(env, {
    get(target, property, receiver) {
      if (property === "__systemLogSink") return sink;
      if (property === "__systemLogTaskSink" && taskSink) return taskSink;
      if (property === "__systemLogRecordingSettings" && settings !== undefined) return settings;
      if (property === "__requestUserSink" && userSink) return userSink;
      return Reflect.get(target, property, receiver);
    },
  });
}

// Capture the resolved identity before a later request can rebind the device.
export function observeRequestUser(
  env: Env,
  identity: Pick<RequestUserIdentity, "userId" | "uid" | "deviceId">,
  source: RequestUserIdentity["source"],
) {
  env.__requestUserSink?.({
    userId: identity.userId,
    uid: identity.uid,
    deviceId: identity.deviceId,
    source,
  });
}
