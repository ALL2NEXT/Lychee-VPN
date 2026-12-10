import { ADMIN_GITHUB_RELEASE_PATH } from "../../../contracts/admin-api.ts";
import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { plainObject } from "../../shared/values.ts";
import { fetchLatestGithubRelease, GithubReleaseError } from "./github-release.api.ts";

export async function handleAdminGithubRelease(path: string, request: Request, env: Env) {
  if (path !== ADMIN_GITHUB_RELEASE_PATH) return null;
  if (request.method !== "POST") return null;

  const incoming: unknown = await request.json();
  if (!plainObject(incoming)) return json({ error: "invalid_github_repository" }, 400);
  const preferredAssetName = typeof incoming.preferredAssetName === "string"
    ? incoming.preferredAssetName.slice(0, 255)
    : "";
  try {
    return json(await fetchLatestGithubRelease(env, incoming.owner, incoming.repo, preferredAssetName));
  } catch (error) {
    if (error instanceof GithubReleaseError) {
      const status = error.code === "invalid_github_repository" ? 400
        : error.code === "github_api_unreachable" || error.code === "github_api_rate_limited" ? 502
          : error.code === "github_api_request_failed" ? 502
            : 422;
      return json({ error: error.code }, status);
    }
    throw error;
  }
}
