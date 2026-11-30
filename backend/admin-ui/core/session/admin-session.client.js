let adminToken = '';

export function getAdminToken() {
  return adminToken;
}

export function setAdminToken(token) {
  adminToken = token;
}

export function hasAdminSession() {
  return Boolean(adminToken);
}
