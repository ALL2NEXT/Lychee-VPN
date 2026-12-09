import { ADMIN_API_BASE, headers, parseResponseJson } from "../../core/network/admin-api.client.js";
import { el } from "../../shared/util/dom.client.js";
import { esc } from "../../shared/util/format.client.js";
import { show } from "../../shared/components/status.client.js";

const CLIENT_SECURITY_REPORT_PAGE_SIZE = 25;
let clientSecurityReportData = null;
let clientSecurityReportsLoading = false;
let clientSecurityReportsReloadQueued = false;
let clientSecurityReportPage = 0;
let clientSecurityReportFilterTimer = null;
let clientSecurityReportControlsInitialized = false;
let subscriptionSecurityPolicyLoaded = false;
let subscriptionSecurityPolicyLoading = false;
let subscriptionSecurityPolicyControlsInitialized = false;

function clientSecurityFindingLabel(code) {
  const labels = {
    capture_detection_unavailable: '截图检测不可用',
    cleartext_traffic_blocked: '明文流量已阻止',
    developer_options_enabled: '开发者选项已开启',
    frida_dbus: 'Frida D-Bus',
    frida_fds_unavailable: 'Frida 文件描述符检测不可用',
    frida_listener: 'Frida 监听端口',
    frida_maps: 'Frida 内存映射',
    frida_named_pipe: 'Frida 命名管道',
    frida_server_artifact: 'Frida 服务痕迹',
    frida_thread: 'Frida 线程',
    frida_threads_unavailable: 'Frida 线程检测不可用',
    http_proxy_configured: '系统 HTTP 代理',
    http_proxy_pac_configured: '系统 PAC 代理',
    http_proxy_route_blocked: 'HTTP 代理路由已阻止',
    instrumentation_thread_tracer: '进程线程跟踪',
    instrumentation_tracer: '进程调试跟踪',
    lsposed_artifact: 'LSPosed 痕迹',
    native_library_unavailable: 'Native 库不可用',
    native_scan_error: 'Native 检测失败',
    root_capabilities: 'Root 能力',
    root_framework_artifact: 'Root 框架痕迹',
    root_magisk_service: 'Magisk 服务痕迹',
    root_mount: 'Root 挂载痕迹',
    root_mounts_unavailable: 'Root 挂载检测不可用',
    root_selinux_context: 'SELinux 上下文异常',
    root_status_unavailable: 'Root 状态检测不可用',
    root_su_binary: 'su 二进制文件',
    root_uid: '检测到 Root UID',
    screenshot_capture: '检测到截图',
    screenshot_protection_unavailable: '截图保护不可用',
    signature_mismatch: '签名不匹配',
    signature_unavailable: '签名信息不可用',
    tls_validation_failed: 'TLS 校验失败',
    tracer_status_unavailable: '调试跟踪状态不可用',
    xposed_artifact: 'Xposed 痕迹',
    xposed_class: 'Xposed 类痕迹',
    xposed_classloader: 'Xposed 类加载器痕迹',
    xposed_classloader_unavailable: 'Xposed 类加载器检测不可用',
    xposed_hook_callbacks: 'Xposed Hook 回调',
    xposed_maps_unavailable: 'Xposed 映射检测不可用',
    xposed_method_cache: 'Xposed 方法缓存',
    xposed_stack: 'Xposed 调用栈',
  };
  if (labels[code]) return labels[code];
  if (String(code || '').indexOf('blacklisted_package:') === 0) return '软件黑名单命中';
  return code;
}

function clientSecurityStatusLabel(status) {
  if (status === 'pending') return '待审批';
  if (status === 'banned') return '已拉黑';
  if (status === 'dismissed') return '已忽略';
  return status || '未知';
}

function deviceSecurityStatusLabel(status) {
  if (status === 'clean') return '安全';
  if (status === 'flagged') return '异常';
  return '未检测';
}

function initializeSubscriptionSecurityPolicyControls() {
  if (subscriptionSecurityPolicyControlsInitialized) return;
  subscriptionSecurityPolicyControlsInitialized = true;
  const button = el('saveSubscriptionSecurityPolicy');
  if (button) button.addEventListener('click', saveSubscriptionSecurityPolicy);
}

async function loadSubscriptionSecurityPolicy(force) {
  initializeSubscriptionSecurityPolicyControls();
  if (subscriptionSecurityPolicyLoading || (subscriptionSecurityPolicyLoaded && !force)) return;
  subscriptionSecurityPolicyLoading = true;
  const status = el('subscriptionSecurityPolicyStatus');
  try {
    const response = await fetch(ADMIN_API_BASE + '/security/policy', {headers: headers()});
    const data = parseResponseJson(await response.text());
    if (!response.ok) throw new Error(data.error || ('HTTP ' + response.status));
    const mode = data.subscriptionSecurityMode === 'require_clean' ? 'require_clean' : 'record_only';
    const select = el('subscriptionSecurityMode');
    if (select) select.value = mode;
    if (status) status.textContent = mode === 'require_clean'
      ? '当前策略：必须环境安全才能获取官方配置和订阅'
      : '当前策略：记录检测结果，依然下发官方配置和订阅';
    subscriptionSecurityPolicyLoaded = true;
  } catch (error) {
    if (status) status.textContent = '读取官方订阅安全策略失败';
    show('读取官方订阅安全策略失败：' + (error.message || error), true);
  } finally {
    subscriptionSecurityPolicyLoading = false;
  }
}

async function saveSubscriptionSecurityPolicy() {
  const select = el('subscriptionSecurityMode');
  const button = el('saveSubscriptionSecurityPolicy');
  const status = el('subscriptionSecurityPolicyStatus');
  const mode = String(select?.value || '');
  if (mode !== 'record_only' && mode !== 'require_clean') return;
  if (button) button.disabled = true;
  try {
    const response = await fetch(ADMIN_API_BASE + '/security/policy', {
      method: 'PUT',
      headers: headers(),
      body: JSON.stringify({subscriptionSecurityMode: mode}),
    });
    const data = parseResponseJson(await response.text());
    if (!response.ok) throw new Error(data.error || ('HTTP ' + response.status));
    subscriptionSecurityPolicyLoaded = true;
    if (status) status.textContent = mode === 'require_clean'
      ? '已保存：必须环境安全才能获取官方配置和订阅'
      : '已保存：记录检测结果，依然下发官方配置和订阅';
    show('官方订阅安全策略已保存');
  } catch (error) {
    if (status) status.textContent = '保存官方订阅安全策略失败';
    show('保存官方订阅安全策略失败：' + (error.message || error), true);
  } finally {
    if (button) button.disabled = false;
  }
}

function securityReportFilters() {
  return {
    status: String(el('clientSecurityReportStatus')?.value || ''),
    findingCode: String(el('clientSecurityReportFindingCode')?.value || '').trim(),
    q: String(el('clientSecurityReportQuery')?.value || '').trim(),
  };
}

function queueClientSecurityReportReload() {
  if (clientSecurityReportFilterTimer !== null) clearTimeout(clientSecurityReportFilterTimer);
  clientSecurityReportPage = 0;
  clientSecurityReportFilterTimer = setTimeout(function() {
    clientSecurityReportFilterTimer = null;
    void loadClientSecurityReports(true);
  }, 250);
}

function initializeClientSecurityReportControls() {
  if (clientSecurityReportControlsInitialized) return;
  clientSecurityReportControlsInitialized = true;
  const status = el('clientSecurityReportStatus');
  const findingCode = el('clientSecurityReportFindingCode');
  const query = el('clientSecurityReportQuery');
  const previous = el('clientSecurityReportPrevious');
  const next = el('clientSecurityReportNext');
  if (status) status.addEventListener('change', queueClientSecurityReportReload);
  if (findingCode) findingCode.addEventListener('input', queueClientSecurityReportReload);
  if (query) query.addEventListener('input', queueClientSecurityReportReload);
  if (previous) previous.addEventListener('click', function() {
    if (clientSecurityReportPage < 1) return;
    clientSecurityReportPage -= 1;
    void loadClientSecurityReports(true);
  });
  if (next) next.addEventListener('click', function() {
    if (!clientSecurityReportData?.hasNext) return;
    clientSecurityReportPage += 1;
    void loadClientSecurityReports(true);
  });
}

function renderClientSecurityReports() {
  const host = el('clientSecurityReports');
  const summary = el('clientSecurityReportsSummary');
  if (!host || !summary) return;
  if (!clientSecurityReportData) {
    host.innerHTML = '<div class="loading-state">尚未读取环境异常</div>';
    summary.textContent = '尚未读取环境异常';
    return;
  }
  const devices = Array.isArray(clientSecurityReportData.devices) ? clientSecurityReportData.devices : [];
  const pendingFindingCount = devices.reduce(function(total, device) {
    return total + (Array.isArray(device.findings) ? device.findings.filter(function(finding) {
      return finding.status === 'pending';
    }).length : 0);
  }, 0);
  const bannedDeviceCount = devices.filter(function(device) { return device.blocked; }).length;
  const totalCount = Number(clientSecurityReportData.totalCount) || 0;
  summary.textContent = '共 ' + totalCount + ' 台异常设备 · 当前页待审批异常 ' + pendingFindingCount +
    ' 条 · 当前页已封禁设备 ' + bannedDeviceCount + ' 台' +
    (clientSecurityReportData.generatedAt ? ' · 更新于 ' + clientSecurityReportData.generatedAt : '');

  const pageLabel = el('clientSecurityReportPage');
  const previous = el('clientSecurityReportPrevious');
  const next = el('clientSecurityReportNext');
  if (pageLabel) pageLabel.textContent = '第 ' + (totalCount ? clientSecurityReportData.page : 0) +
    ' / ' + (Number(clientSecurityReportData.totalPages) || 0) + ' 页';
  if (previous) previous.disabled = !clientSecurityReportData.hasPrevious;
  if (next) next.disabled = !clientSecurityReportData.hasNext;

  if (devices.length === 0) {
    host.innerHTML = '<div class="security-device-empty">没有符合筛选条件的异常设备</div>';
    return;
  }
  const cards = devices.map(function(device) {
    const name = [device.brand, device.model].filter(Boolean).join(' ') || '未知设备';
    const platform = [
      device.androidVersion ? 'Android ' + device.androidVersion : '',
      device.androidSdk ? 'SDK ' + device.androidSdk : '',
      device.appVersion ? 'App ' + device.appVersion : '',
    ].filter(Boolean).join(' · ') || '版本未知';
    const accounts = Array.isArray(device.accounts) ? device.accounts : [];
    const accountDetails = accounts.length
      ? accounts.map(function(account) {
        return '<li><code>' + esc(account.uid) + '</code>' +
          (account.nickname ? ' · ' + esc(account.nickname) : '') +
          (account.reported ? ' <span class="security-badge">触发上报</span>' : '') + '</li>';
      }).join('')
      : '<li>没有可用的关联账号记录</li>';
    const reportUids = Array.isArray(device.reportUserUids) ? device.reportUserUids : [];
    const findings = Array.isArray(device.findings) ? device.findings : [];
    const findingItems = findings.map(function(finding) {
      const canDismiss = finding.status === 'pending';
      return '<li class="security-finding-item">' +
        '<div class="security-finding-heading"><strong>' + esc(clientSecurityFindingLabel(finding.findingCode)) + '</strong>' +
          '<code>' + esc(finding.findingCode) + '</code>' +
          '<span class="security-badge ' + (finding.status === 'banned' ? 'banned' : finding.status === 'dismissed' ? 'security-status-dismissed' : '') + '">' +
            esc(clientSecurityStatusLabel(finding.status)) + '</span>' +
          '<span>×' + esc(finding.reportCount) + '</span></div>' +
        '<div class="security-finding-times"><span>首次：' + esc(finding.firstReportedAt || '—') + '</span>' +
          '<span>最近：' + esc(finding.lastReportedAt || '—') + '</span>' +
          '<span>审核：' + esc(finding.reviewedAt || '—') + '</span>' +
          (finding.userUid ? '<span>上报 UID：<code>' + esc(finding.userUid) + '</code></span>' : '') +
          '<span>报告 #' + esc(finding.reportId) + '</span></div>' +
        (canDismiss ? '<div class="security-finding-actions"><button class="secondary" type="button" data-client-report-action="dismiss" data-client-report-id="' +
          esc(finding.reportId) + '">忽略此异常</button></div>' : '') +
      '</li>';
    }).join('');
    const pendingCount = findings.filter(function(finding) { return finding.status === 'pending'; }).length;
    const deviceAction = device.blocked
      ? '<button class="secondary" type="button" data-device-review-action="unban" data-device-id="' + esc(device.deviceId) + '">解除拉黑</button>'
      : '<button class="danger" type="button" data-device-review-action="ban" data-device-id="' + esc(device.deviceId) + '">拉黑设备</button>';
    const dismissAll = pendingCount > 0
      ? '<button class="secondary" type="button" data-device-review-action="dismiss" data-device-id="' + esc(device.deviceId) + '">全部忽略</button>'
      : '';
    return '<article class="security-device-card"><header class="security-device-card-header">' +
      '<div><h4>' + esc(name) + '</h4><code>' + esc(device.deviceId) + '</code></div>' +
      '<span class="security-badge ' + (device.blocked ? 'banned' : '') + '">' + (device.blocked ? '设备已封禁' : '设备未封禁') + '</span>' +
      '</header><div class="security-device-meta"><span>' + esc(platform) + '</span>' +
        '<span>总上报次数：' + esc(device.totalReportCount) + '</span>' +
        '<span>最近上报：' + esc(device.latestReportedAt || '—') + '</span>' +
        '<span>最近安检：' + esc(deviceSecurityStatusLabel(device.lastSecurityStatus)) +
          ' · ' + esc(device.lastSecurityCheckAt || '—') + '</span>' +
        '<span>最新上报 UID：' + esc(device.userUid || '—') + '</span></div>' +
      '<section class="security-device-accounts"><strong>关联账号</strong>' +
        (reportUids.length ? '<div>触发上报的 UID：' + reportUids.map(function(uid) { return '<code>' + esc(uid) + '</code>'; }).join('、') + '</div>' : '') +
        '<ul>' + accountDetails + '</ul></section>' +
      '<section><strong>全部异常项（' + findings.length + '）</strong>' +
        '<ul class="security-findings-list">' + findingItems + '</ul></section>' +
      '<div class="security-device-actions">' + deviceAction + dismissAll + '</div>' +
      '</article>';
  }).join('');
  host.innerHTML = '<div class="security-device-list">' + cards + '</div>';
  host.querySelectorAll('[data-device-review-action]').forEach(function(button) {
    button.onclick = function() {
      void reviewClientSecurityDevice(button.dataset.deviceId, button.dataset.deviceReviewAction);
    };
  });
  host.querySelectorAll('[data-client-report-action="dismiss"]').forEach(function(button) {
    button.onclick = function() {
      void dismissClientSecurityFinding(Number(button.dataset.clientReportId));
    };
  });
}

export async function loadClientSecurityReports(force) {
  initializeClientSecurityReportControls();
  void loadSubscriptionSecurityPolicy(Boolean(force));
  if (clientSecurityReportsLoading) {
    clientSecurityReportsReloadQueued = true;
    return false;
  }
  clientSecurityReportsLoading = true;
  const host = el('clientSecurityReports');
  if (host) host.innerHTML = '<div class="loading-state">正在读取设备异常…</div>';
  const filters = securityReportFilters();
  const query = new URLSearchParams({
    limit: String(CLIENT_SECURITY_REPORT_PAGE_SIZE),
    offset: String(clientSecurityReportPage * CLIENT_SECURITY_REPORT_PAGE_SIZE),
    status: filters.status,
    findingCode: filters.findingCode,
    q: filters.q,
  });
  try {
    const response = await fetch(ADMIN_API_BASE + '/security/client-reports?' + query.toString(), {headers: headers()});
    const data = parseResponseJson(await response.text());
    if (!response.ok) throw new Error(data.error || ('HTTP ' + response.status));
    clientSecurityReportData = data;
    if (clientSecurityReportPage > 0 && !data.devices?.length && Number(data.totalCount) > 0) {
      clientSecurityReportPage = Math.max(0, Math.ceil(data.totalCount / CLIENT_SECURITY_REPORT_PAGE_SIZE) - 1);
      clientSecurityReportsReloadQueued = true;
    } else {
      renderClientSecurityReports();
    }
    return true;
  } catch (error) {
    if (host) host.innerHTML = '<div class="error-state">读取设备异常失败</div>';
    show('读取环境异常失败：' + (error.message || error), true);
    return false;
  } finally {
    clientSecurityReportsLoading = false;
    if (clientSecurityReportsReloadQueued) {
      clientSecurityReportsReloadQueued = false;
      void loadClientSecurityReports(true);
    }
  }
}

async function reviewClientSecurityDevice(deviceId, action) {
  if (!deviceId || !['ban', 'dismiss', 'unban'].includes(action)) return;
  const prompt = action === 'ban' ? '确认拉黑这台设备及其所有待审批异常吗？'
    : action === 'unban' ? '确认解除这台设备的所有封禁吗？'
      : '确认忽略这台设备的全部待审批异常吗？';
  if (!confirm(prompt)) return;
  try {
    const response = await fetch(
      ADMIN_API_BASE + '/security/devices/' + encodeURIComponent(deviceId) + '/review',
      {method: 'POST', headers: headers(), body: JSON.stringify({action: action})}
    );
    const data = parseResponseJson(await response.text());
    if (!response.ok) throw new Error(data.error || ('HTTP ' + response.status));
    await loadClientSecurityReports(true);
    show(action === 'ban' ? '设备已拉黑，待审批异常已更新'
      : action === 'unban' ? '设备封禁已解除'
        : '设备待审批异常已全部忽略');
  } catch (error) {
    show('设备审核失败：' + (error.message || error), true);
  }
}

async function dismissClientSecurityFinding(reportId) {
  if (!Number.isSafeInteger(reportId) || reportId < 1) return;
  if (!confirm('确认只忽略这条异常吗？')) return;
  try {
    const response = await fetch(
      ADMIN_API_BASE + '/security/client-reports/' + encodeURIComponent(reportId) + '/review',
      {method: 'POST', headers: headers(), body: JSON.stringify({action: 'dismiss'})}
    );
    const data = parseResponseJson(await response.text());
    if (!response.ok) throw new Error(data.error || ('HTTP ' + response.status));
    await loadClientSecurityReports(true);
    show('已忽略该异常项');
  } catch (error) {
    show('忽略异常项失败：' + (error.message || error), true);
  }
}
