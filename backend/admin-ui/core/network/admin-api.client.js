import { ADMIN_API_PREFIX, ADMIN_STATE_PATH } from "../../../contracts/admin-api.ts";
import { getAdminToken } from "../session/admin-session.client.js";

const ADMIN_BASE_PATH = "__ADMIN_BASE_PATH__";
export const ADMIN_API_BASE = ADMIN_BASE_PATH + ADMIN_API_PREFIX;
export const ADMIN_STATE_URL = ADMIN_BASE_PATH + ADMIN_STATE_PATH;

export function headers() {
  return { 'content-type': 'application/json', 'authorization': 'Bearer ' + getAdminToken() };
}

export function parseResponseJson(responseText) {
  try { return JSON.parse(responseText); } catch (_) { return {}; }
}
export async function adminAuthRequest(path, method = "GET") {
  const response = await fetch(ADMIN_API_BASE + path, { method, headers: headers() });
  const data = parseResponseJson(await response.text());
  if (!response.ok || !data.ok) {
    throw new Error(adminErrorMessage(data.error, "认证信息请求失败（HTTP " + response.status + "）"));
  }
  return data;
}
export function adminApiUrl(path) {
  return new URL(ADMIN_API_BASE + path, window.location.origin).toString();
}
export function adminErrorMessage(error, fallback) {
  if (error === 'invalid_latest_app_version') return '最新应用版本格式无效，请使用三段式 SemVer，例如 1.0.0';
  if (error === 'invalid_app_download_url') return '应用下载链接必须是有效的 HTTP 或 HTTPS 地址';
  if (error === 'incomplete_app_update_config') return '请同时填写最新应用版本和应用下载链接，或同时清空';
  if (error === 'invalid_registration_code_count') return '注册码数量必须是 1 到 100 之间的整数';
  if (error === 'invalid_registration_code_max_uses') return '单个注册码可用次数必须是 1 到 1000 之间的整数';
  if (error === 'registration_code_not_found') return '注册码不存在';
  if (error === 'formal_registration_closed') return '用户注册暂未开放';
  if (error === 'account_not_found') return '用户不存在，请检查 UID';
  if (error === 'account_banned') return '账户已被封禁';
  if (error === 'device_banned') return '设备已被封禁';
  if (error === 'invalid_batch_device_update') return '设备批量封禁参数无效，单次最多选择 100 台设备';
    if (error === 'invalid_batch_user_delete') return '批量删除参数无效，最多选择 100 个用户';
   if (error === 'subscription_must_be_plaintext_nodes') return '订阅没有可用节点，支持 URI、Base64、Clash、sing-box 和 Xray 格式';
   if (error === 'invalid_subscription_url') return '请填写有效的 HTTP 或 HTTPS 订阅地址';
   if (error === 'managed_subscription_too_large') return '订阅内容或文件不能超过 2 MB';
   if (error === 'invalid_min_app_version') return '最低应用版本格式无效，请填写类似 2.40 的数字版本';
  if (error === 'external_subscription_unreachable') return '外部订阅接口无法访问或请求超时';
   if (error === 'subscription_not_found') return '订阅已不存在，请刷新管理页后重试';
  if (error === 'external_subscription_url_required') return '请填写外部订阅地址';
  if (String(error || '').indexOf('external_subscription_http_') === 0) {
    return '外部订阅接口请求失败（HTTP ' + String(error).slice('external_subscription_http_'.length) + '）';
  }
  return error || fallback;
}
