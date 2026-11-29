import type { Env } from "../../infrastructure/runtime/env.ts";
import { readState } from "./state.repository.ts";
import { json } from "../../infrastructure/http/responses.ts";

export async function handleAppUpdate(env: Env) {
  const settings = (await readState(env)).settings;
  return json({
    latestAppVersion: settings.latestAppVersion,
    appDownloadUrl: settings.appDownloadUrl,
  });
}
