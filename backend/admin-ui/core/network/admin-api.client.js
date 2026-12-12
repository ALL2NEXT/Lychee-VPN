import { ADMIN_API_PREFIX, ADMIN_STATE_PATH } from "../../../contracts/admin-api.ts";
import { expireAdminSession, getAdminSession, getAdminToken } from "../session/admin-session.client.js";

const ADMIN_BASE_PATH = "__ADMIN_BASE_PATH__";
export const ADMIN_API_BASE = ADMIN_BASE_PATH + ADMIN_API_PREFIX;
export const ADMIN_STATE_URL = ADMIN_BASE_PATH + ADMIN_STATE_PATH;

export function headers(token = getAdminToken()) {
  return { 'content-type': 'application/json', 'authorization': 'Bearer ' + token };
}

export async function adminJsonRequest(url, options = {}) {
  const session = getAdminSession();
  if (!session) throw new DOMException('管理员会话已结束', 'AbortError');
  const requestHeaders = new Headers(options.headers);
  requestHeaders.set('authorization', 'Bearer ' + session.token);
  if (options.body && !requestHeaders.has('content-type')) requestHeaders.set('content-type', 'application/json');
  const signal = options.signal ? AbortSignal.any([options.signal, session.signal]) : session.signal;
  const { onUploadProgress, ...init } = options;
  const response = onUploadProgress
    ? await sendUploadPart(url, { ...init, headers: requestHeaders, signal }, onUploadProgress)
    : await fetch(url, { ...init, headers: requestHeaders, signal, cache: 'no-store' });
  signal.throwIfAborted();
  if (response.status === 401) {
    expireAdminSession(session);
    throw new DOMException('管理员会话已失效，请重新登录', 'AbortError');
  }
  const data = parseResponseJson(await response.text());
  signal.throwIfAborted();
  if (!response.ok) {
    const error = new Error(adminErrorMessage(data.error, '请求失败（HTTP ' + response.status + '）'));
    error.code = data.error;
    error.status = response.status;
    throw error;
  }
  return data;
}

function sendUploadPart(url, { method, headers, body, signal }, onProgress) {
  signal.throwIfAborted();
  return new Promise((resolve, reject) => {
    const request = new XMLHttpRequest();
    const cancel = () => request.abort();
    request.open(method, url);
    headers.forEach((value, name) => request.setRequestHeader(name, value));
    request.upload.onprogress = (event) => onProgress(event.loaded);
    request.onload = () => resolve({
      status: request.status,
      ok: request.status >= 200 && request.status < 300,
      text: () => request.responseText,
    });
    request.onerror = () => reject(new Error('分片上传连接失败'));
    request.onabort = () => reject(signal.reason || new DOMException('上传已取消', 'AbortError'));
    request.onloadend = () => signal.removeEventListener('abort', cancel);
    signal.addEventListener('abort', cancel, { once: true });
    request.send(body);
  });
}

export function parseResponseJson(responseText) {
  try { return JSON.parse(responseText); } catch (_) { return {}; }
}
export function adminApiUrl(path) {
  return new URL(ADMIN_API_BASE + path, window.location.origin).toString();
}
export function adminErrorMessage(error, fallback) {
  if (error === 'invalid_latest_app_version') return '最新应用版本格式无效，请使用三段式 SemVer，例如 1.0.0';
  if (error === 'invalid_remote_source_url') return '源文件 URL 必须是有效的 HTTP 或 HTTPS 地址；启用 CDN 时还须可从公网访问';
  if (error === 'invalid_resource_source') return '资源来源无效，请刷新管理页后重试';
  if (error === 'invalid_distribution_strategy') return '分发策略无效，请重新选择后重试';
  if (error === 'managed_release_required') return '托管资源必须在托管安装包列表中完成校验后发布';
  if (error === 'incomplete_app_update_config') return '请填写最新版本和源文件 URL';
  if (error === 'app_update_operation_in_progress') return '托管安装包操作正在进行，请稍后重试';
  if (error === 'download_proxy_sync_conflict') return 'Worker 分发配置已变化，请重新加载并检查同步设置';
  if (error === 'download_proxy_worker_public_url_not_configured') return '当前 Worker 未配置可信的公开服务地址，CDN 加速配置未保存';
  if (error === 'download_proxy_public_base_mismatch') return 'Linux 与 Worker 的公开分发域名、协议或端口不一致，请检查 DOWNLOAD_PROXY_PUBLIC_BASE_URL';
  if (error === 'download_proxy_source_validator_unavailable') return 'Worker 无法确认托管下载源的当前对象身份，请检查公开源站的 HEAD、ETag 和 Content-Length 配置';
  if (error === 'download_proxy_worker_not_configured') return 'Linux 后端未配置现有 Worker 的一次性管理连接，CDN 加速配置未保存';
  if (error === 'download_proxy_worker_sync_failed') return '无法同步到现有 Worker，CDN 加速配置未保存；请检查 Worker 连接后重试';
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
