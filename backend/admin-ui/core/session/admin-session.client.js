let session = null;
let onSessionExpired = () => {};

export function getAdminToken() {
  return session?.token || '';
}

export function setAdminToken(token) {
  session?.controller.abort();
  const controller = token ? new AbortController() : null;
  session = controller ? { token, controller, signal: controller.signal } : null;
}

export function hasAdminSession() {
  return Boolean(session);
}

export function getAdminSession() {
  return session;
}

export function setAdminSessionExpiredHandler(handler) {
  onSessionExpired = handler;
}

export function expireAdminSession(expectedSession) {
  if (!session || session !== expectedSession) return;
  setAdminToken('');
  onSessionExpired();
}
