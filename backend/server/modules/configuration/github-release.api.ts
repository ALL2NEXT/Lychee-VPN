import type { Env } from "../../infrastructure/runtime/env.ts";
import { observedFetch } from "../system-log/index.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";
import { normalizeLatestAppVersion } from "./settings.domain.ts";

const GITHUB_API_ROOT = "https://api.github.com";
const GITHUB_API_TIMEOUT_MS = 12_000;

export interface GithubReleaseAsset {
  name: string;
  browserDownloadUrl: string;
}

export interface GithubLatestRelease {
  version: string;
  htmlUrl: string;
  publishedAt: string;
  assets: GithubReleaseAsset[];
  selectedAsset: GithubReleaseAsset | null;
}

export class GithubReleaseError extends Error {
  readonly code: string;

  constructor(code: string) {
    super(code);
    this.name = "GithubReleaseError";
    this.code = code;
  }
}

export function isValidGithubRepository(owner: unknown, repo: unknown): boolean {
  if (typeof owner !== "string" || typeof repo !== "string") return false;
  if (!/^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$/.test(owner)) return false;
  return repo.length <= 100 && /^[A-Za-z0-9_.-]{1,100}$/.test(repo) && repo !== "." && repo !== "..";
}

export async function fetchLatestGithubRelease(
  env: Env,
  owner: unknown,
  repo: unknown,
  preferredAssetName = "",
): Promise<GithubLatestRelease> {
  if (!isValidGithubRepository(owner, repo)) throw new GithubReleaseError("invalid_github_repository");
  const safeOwner = owner as string;
  const safeRepo = repo as string;

  // 仅由已校验的仓库标识构造 GitHub 官方 API 地址，不接受任意目标 URL。
  const url = `${GITHUB_API_ROOT}/repos/${encodeURIComponent(safeOwner)}/${encodeURIComponent(safeRepo)}/releases/latest`;
  const headers = new Headers({
    accept: "application/vnd.github+json",
    "user-agent": "Lychee-VPN-Admin",
    "x-github-api-version": "2022-11-28",
  });
  const token = env.GITHUB_TOKEN?.trim();
  if (token) headers.set("authorization", `Bearer ${token}`);

  let response: Response;
  try {
    response = await observedFetch(env, url, {
      method: "GET",
      headers,
      redirect: "error",
      signal: AbortSignal.timeout(GITHUB_API_TIMEOUT_MS),
    });
  } catch {
    throw new GithubReleaseError("github_api_unreachable");
  }
  if (response.status === 404) throw new GithubReleaseError("github_release_not_found");
  if (response.status === 429 || (response.status === 403 &&
      (response.headers.get("x-ratelimit-remaining") === "0" || response.headers.has("retry-after")))) {
    throw new GithubReleaseError("github_api_rate_limited");
  }
  if (!response.ok) throw new GithubReleaseError("github_api_request_failed");

  let release: unknown;
  try {
    release = await response.json();
  } catch {
    throw new GithubReleaseError("github_release_invalid_response");
  }
  if (!release || typeof release !== "object" || Array.isArray(release)) {
    throw new GithubReleaseError("github_release_invalid_response");
  }

  const record = release as Record<string, unknown>;
  if (record.draft !== false || record.prerelease !== false) {
    throw new GithubReleaseError("github_release_not_found");
  }
  const tag = typeof record.tag_name === "string" ? record.tag_name : "";
  let version = "";
  try { version = normalizeLatestAppVersion(tag.replace(/^v/i, "")); } catch {
    throw new GithubReleaseError("github_release_invalid_version");
  }
  if (!version) throw new GithubReleaseError("github_release_invalid_version");
  if (!Array.isArray(record.assets)) throw new GithubReleaseError("github_release_invalid_response");

  const assets = record.assets
    .map(readApkAsset)
    .filter((asset): asset is GithubReleaseAsset => Boolean(asset));
  if (!assets.length) throw new GithubReleaseError("github_release_apk_not_found");

  const isOfficialRepository = safeOwner.toLowerCase() === "all2next" && safeRepo.toLowerCase() === "lychee-vpn";
  const preferredNames = [preferredAssetName, isOfficialRepository ? APK_FILENAME : ""]
    .map((name) => name.trim().toLowerCase())
    .filter(Boolean);
  const selectedAsset = preferredNames
    .map((name) => assets.find((asset) => asset.name.toLowerCase() === name))
    .find((asset): asset is GithubReleaseAsset => Boolean(asset)) || (assets.length === 1 ? assets[0] : null);

  return {
    version,
    htmlUrl: typeof record.html_url === "string" ? record.html_url : "",
    publishedAt: typeof record.published_at === "string" ? record.published_at : "",
    assets,
    selectedAsset,
  };
}

function readApkAsset(value: unknown): GithubReleaseAsset | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const asset = value as Record<string, unknown>;
  if (typeof asset.name !== "string" || !/\.apk$/i.test(asset.name)) return null;
  if (typeof asset.browser_download_url !== "string") return null;
  try {
    const url = new URL(asset.browser_download_url);
    if (url.protocol !== "https:" || url.hostname.toLowerCase() !== "github.com" || url.port ||
        url.username || url.password || url.search || url.hash) return null;
  } catch {
    return null;
  }
  return { name: asset.name, browserDownloadUrl: asset.browser_download_url };
}
