export function isClientPath(path: string) {
  return path === "/api/client" || path.startsWith("/api/client/") || path.startsWith("/api/account/") ||
    path.startsWith("/api/auth/") || path.startsWith("/api/subscription/") ||
    path === "/api/app/proxy-packages" || path === "/api/app/update";
}
