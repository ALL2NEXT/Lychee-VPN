const SECOND_MS = 1_000;
const DAY_MS = 86_400 * SECOND_MS;
export const ACCESS_TTL_MS = 15 * 60 * SECOND_MS;
export const REFRESH_TTL_MS = 30 * DAY_MS;
export const SESSION_TTL_MS = 90 * DAY_MS;
export const LAST_USE_INTERVAL_MS = 5 * 60 * SECOND_MS;

export interface AuthContext {
  sessionId: string;
  userId: number;
  uid: string;
  deviceRowId: number;
  deviceId: string;
  appVersion: string;
  identityType: "human" | "bot";
  vipExpiresAt: string | null;
}

export function isOpaqueToken(value: unknown): value is string {
  return typeof value === "string" && /^[A-Za-z0-9_-]{43}$/.test(value);
}

function newToken() {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  return btoa(String.fromCharCode(...bytes)).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
}

export function issueOpaqueSecret() {
  return newToken();
}

export async function hashSecret(value: string) {
  const bytes = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)));
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}

export async function issueTokens(now: number, absoluteExpiresAt: string) {
  const absolute = Date.parse(absoluteExpiresAt);
  const accessExpiry = Math.min(now + ACCESS_TTL_MS, absolute);
  const refreshExpiresAt = new Date(Math.min(now + REFRESH_TTL_MS, absolute)).toISOString();
  const accessToken = newToken();
  const refreshToken = newToken();
  const [accessHash, refreshHash] = await Promise.all([hashSecret(accessToken), hashSecret(refreshToken)]);
  return {
    accessHash, refreshHash, accessExpiresAt: new Date(accessExpiry).toISOString(),
    tokens: {
      accessToken, refreshToken, tokenType: "Bearer" as const,
      expiresIn: Math.ceil((accessExpiry - now) / SECOND_MS), refreshExpiresAt, absoluteExpiresAt,
    },
  };
}
