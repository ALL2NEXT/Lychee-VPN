const PUBLIC_GET_PATHS = new Set([
  "/api/app/update", "/api/app/proxy-packages", "/api/app/registration",
]);

export const AUTH_ENTRY_LIMITS = new Map([
  ["/api/account/login", 20],
  ["/api/account/login/complete", 20],
  ["/api/account/register", 10],
  ["/api/account/refresh", 90],
]);

export function isProtectedClientPath(path: string) {
  return path === "/api/client" || path === "/api/client/notifications" ||
    path.startsWith("/api/client/notifications/") || path.startsWith("/api/account/") ||
    path.startsWith("/api/subscription/");
}

export function isClientPath(path: string) {
  return PUBLIC_GET_PATHS.has(path) || isProtectedClientPath(path);
}
