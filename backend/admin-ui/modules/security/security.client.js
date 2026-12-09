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
let clientSecurityReportDialogDeviceId = null;
let clientSecurityReportDialogReturnFocus = null;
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

function deviceSecurityStatusClass(status) {
  if (status === 'clean') return 'security-status-clean';
  if (status === 'flagged') return 'security-status-flagged';
  return 'security-status-unknown';
}

function reportStatusClass(status) {
  if (status === 'banned') return 'security-status-banned';
  if (status === 'dismissed') return 'security-status-dismissed';
  if (status === 'pending') return 'security-status-pending';
  return 'security-status-unknown';
}

function deviceReviewStatus(device) {
  if (device.blocked) return 'banned';
  const findings = Array.isArray(device.findings) ? device.findings : [];
  if (findings.some(function(finding) { return finding.status === 'pending'; })) return 'pending';
  if (findings.some(function(finding) { return finding.status === 'banned'; })) return 'banned';
  if (findings.length && findings.every(function(finding) { return finding.status === 'dismissed'; })) return 'dismissed';
  return '';
}

function deviceName(device) {
  return [device.brand, device.model].filter(Boolean).join(' ') || '未知设备';
}

function shortDeviceId(deviceId) {
  const value = String(deviceId || '');
  return value.length > 18 ? value.slice(0, 8) + '…' + value.slice(-6) : value || '未知设备 ID';
}

function compactSecurityTimestamp(value) {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return String(value);
  return date.toLocaleString('zh-CN', {
    month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false,
  });
}

function currentClientSecurityDevice(deviceId) {
  const devices = Array.isArray(clientSecurityReportData?.devices) ? clientSecurityReportData.devices : [];
  return devices.find(function(device) { return device.deviceId === deviceId; }) || null;
}

function closeClientSecurityReportDialog() {
  const dialog = el('clientSecurityReportDialog');
  if (dialog?.open) dialog.close();
  clientSecurityReportDialogDeviceId = null;
  const returnFocus = clientSecurityReportDialogReturnFocus;
  clientSecurityReportDialogReturnFocus = null;
  if (returnFocus?.isConnected !== false && typeof returnFocus?.focus === 'function') returnFocus.focus();
}

function openClientSecurityReportDialog(deviceId, opener) {
  const device = currentClientSecurityDevice(deviceId);
  const dialog = el('clientSecurityReportDialog');
  if (!device || !dialog) return;
  clientSecurityReportDialogDeviceId = deviceId;
  clientSecurityReportDialogReturnFocus = opener || document.activeElement || null;
  renderClientSecurityReportDialog(device);
  if (typeof dialog.showModal === 'function') dialog.showModal();
  else {
    dialog.open = true;
    dialog.setAttribute('open', '');
  }
}

function handleClientSecurityReportClick(event) {
  const target = event.target;
  const reviewButton = target?.closest?.('[data-device-review-action]');
  if (reviewButton) {
    event.preventDefault();
    void reviewClientSecurityDevice(reviewButton.dataset.deviceId, reviewButton.dataset.deviceReviewAction);
    return;
  }
  const detailsButton = target?.closest?.('[data-security-open-details]');
  if (detailsButton) {
    event.preventDefault();
    openClientSecurityReportDialog(detailsButton.dataset.deviceId, detailsButton);
    return;
  }
  if (target?.closest?.('[data-security-row-actions]')) return;
  const row = target?.closest?.('[data-security-report-row]');
  if (row) openClientSecurityReportDialog(row.dataset.deviceId, row);
}

function handleClientSecurityReportKeydown(event) {
  if (event.key !== 'Enter' && event.key !== ' ') return;
  const target = event.target;
  if (target?.closest?.('[data-security-row-actions]')) return;
  const row = target?.closest?.('[data-security-report-row]');
  if (!row) return;
  event.preventDefault();
  openClientSecurityReportDialog(row.dataset.deviceId, row);
}

function handleClientSecurityDialogClick(event) {
  const dialog = el('clientSecurityReportDialog');
  const target = event.target;
  if (target?.closest?.('[data-security-dialog-close]') || target === dialog) {
    closeClientSecurityReportDialog();
    return;
  }
  const reviewButton = target?.closest?.('[data-device-review-action]');
  if (reviewButton) {
    event.preventDefault();
    void reviewClientSecurityDevice(reviewButton.dataset.deviceId, reviewButton.dataset.deviceReviewAction);
    return;
  }
  const dismissButton = target?.closest?.('[data-client-report-action="dismiss"]');
  if (dismissButton) {
    event.preventDefault();
    void dismissClientSecurityFinding(Number(dismissButton.dataset.clientReportId));
  }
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
  const host = el('clientSecurityReports');
  const dialog = el('clientSecurityReportDialog');
  const status = el('clientSecurityReportStatus');
  const findingCode = el('clientSecurityReportFindingCode');
  const query = el('clientSecurityReportQuery');
  const previous = el('clientSecurityReportPrevious');
  const next = el('clientSecurityReportNext');
  if (status) status.addEventListener('change', queueClientSecurityReportReload);
  if (findingCode) findingCode.addEventListener('input', queueClientSecurityReportReload);
  if (query) query.addEventListener('input', queueClientSecurityReportReload);
  if (host) {
    host.addEventListener('click', handleClientSecurityReportClick);
    host.addEventListener('keydown', handleClientSecurityReportKeydown);
  }
  if (dialog) {
    dialog.addEventListener('click', handleClientSecurityDialogClick);
    dialog.addEventListener('cancel', function(event) {
      event.preventDefault();
      closeClientSecurityReportDialog();
    });
  }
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
  const rows = devices.map(function(device) {
    const name = deviceName(device);
    const deviceId = String(device.deviceId || '');
    const accounts = Array.isArray(device.accounts) ? device.accounts : [];
    const primaryUid = device.userUid ||
      (accounts.find(function(account) { return account.reported; }) || accounts[0] || {}).uid || '';
    const primaryAccount = accounts.find(function(account) { return account.uid === primaryUid; });
    const primaryLabel = primaryAccount?.nickname
      ? primaryAccount.nickname + ' · ' + shortDeviceId(primaryUid)
      : primaryUid || '暂无关联账号';
    const additionalAccounts = Math.max(0, accounts.length - (primaryUid ? 1 : 0));
    const findings = Array.isArray(device.findings) ? device.findings : [];
    const representative = findings[0];
    const pendingCount = findings.filter(function(finding) { return finding.status === 'pending'; }).length;
    const reviewStatus = deviceReviewStatus(device);
    const reviewLabel = reviewStatus ? clientSecurityStatusLabel(reviewStatus) : '无待审批项';
    const anomalyLabel = findings.length + ' 项 · ' + (Number(device.totalReportCount) || 0) + ' 次';
    const representativeHtml = representative
      ? '<span class="security-report-representative" title="' + esc(representative.findingCode) + '">' +
        esc(clientSecurityFindingLabel(representative.findingCode)) + '</span>' +
        (findings.length > 1 ? '<span class="security-report-more">+' + (findings.length - 1) + '</span>' : '')
      : '';
    const deviceAction = device.blocked
      ? '<button class="secondary" type="button" data-device-review-action="unban" data-device-id="' + esc(deviceId) + '">解除拉黑</button>'
      : '<button class="danger" type="button" data-device-review-action="ban" data-device-id="' + esc(deviceId) + '">拉黑</button>';
    return '<tr data-security-report-row data-device-id="' + esc(deviceId) + '" tabindex="0" aria-label="打开设备详情：' +
      esc(name + ' ' + deviceId) + '">' +
      '<td><span class="security-report-device-cell" title="' + esc(name + ' · ' + deviceId) + '">' +
        esc(name) + ' · ' + esc(shortDeviceId(deviceId)) + '</span></td>' +
      '<td><span class="security-report-account-cell" title="' + esc(primaryLabel) + '">' + esc(primaryLabel) +
        (additionalAccounts ? '<span class="security-report-more">+' + additionalAccounts + '</span>' : '') + '</span></td>' +
      '<td><span class="security-badge ' + deviceSecurityStatusClass(device.lastSecurityStatus) + '">' +
        esc(deviceSecurityStatusLabel(device.lastSecurityStatus)) + '</span></td>' +
      '<td><span class="security-report-anomaly-count" title="' + esc(anomalyLabel) + '">' + esc(anomalyLabel) + '</span>' +
        representativeHtml + '</td>' +
      '<td><span class="security-badge ' + reportStatusClass(reviewStatus) + '">' + esc(reviewLabel) + '</span></td>' +
      '<td><time title="' + esc(device.latestReportedAt || '—') + '">' +
        esc(compactSecurityTimestamp(device.latestReportedAt)) + '</time></td>' +
      '<td data-security-row-actions><div class="security-report-row-actions">' +
        '<button class="secondary" type="button" data-security-open-details data-device-id="' + esc(deviceId) + '">详情</button>' +
        deviceAction +
        '<button class="secondary" type="button" data-device-review-action="dismiss" data-device-id="' + esc(deviceId) + '"' +
          (pendingCount ? '' : ' disabled') + '>忽略</button>' +
      '</div></td></tr>';
  }).join('');
  host.innerHTML = '<div class="security-report-table-scroll"><table class="security-report-table">' +
    '<colgroup><col class="security-col-device"><col class="security-col-account"><col class="security-col-check">' +
    '<col class="security-col-anomaly"><col class="security-col-review"><col class="security-col-reported">' +
    '<col class="security-col-actions"></colgroup><thead><tr><th scope="col">设备</th><th scope="col">关联账号</th>' +
    '<th scope="col">最近安检</th><th scope="col">异常汇总</th><th scope="col">审批状态</th>' +
    '<th scope="col">最近上报</th><th scope="col">操作</th></tr></thead><tbody>' + rows + '</tbody></table></div>';
}

function renderClientSecurityReportDialog(device) {
  const title = el('clientSecurityReportDialogTitle');
  const content = el('clientSecurityReportDialogContent');
  const actions = el('clientSecurityReportDialogActions');
  if (!content || !actions) return;
  const findings = Array.isArray(device.findings) ? device.findings : [];
  const accounts = Array.isArray(device.accounts) ? device.accounts : [];
  if (title) title.textContent = deviceName(device);
  const accountItems = accounts.length ? accounts.map(function(account) {
    return '<li class="security-detail-account"><code class="security-detail-code">' + esc(account.uid || '—') + '</code>' +
      '<span class="security-detail-account-name">' + esc(account.nickname || '未设置昵称') + '</span>' +
      (account.reported ? '<span class="security-badge security-status-pending">触发上报</span>' : '') + '</li>';
  }).join('') : '<li class="security-detail-empty">没有可用的关联账号记录</li>';
  const findingItems = findings.map(function(finding) {
    return '<li class="security-detail-finding"><header class="security-detail-finding-header">' +
      '<div><strong>' + esc(clientSecurityFindingLabel(finding.findingCode)) + '</strong>' +
      '<code class="security-detail-code">' + esc(finding.findingCode || '—') + '</code></div>' +
      '<span class="security-badge ' + reportStatusClass(finding.status) + '">' +
        esc(clientSecurityStatusLabel(finding.status)) + '</span></header>' +
      '<dl class="security-detail-grid">' +
        '<dt>上报次数</dt><dd>' + esc(finding.reportCount ?? 0) + '</dd>' +
        '<dt>首次上报</dt><dd>' + esc(finding.firstReportedAt || '—') + '</dd>' +
        '<dt>最近上报</dt><dd>' + esc(finding.lastReportedAt || '—') + '</dd>' +
        '<dt>审核时间</dt><dd>' + esc(finding.reviewedAt || '—') + '</dd>' +
        '<dt>触发账号 UID</dt><dd><code class="security-detail-code">' + esc(finding.userUid || '—') + '</code></dd>' +
        '<dt>报告 ID</dt><dd>' + esc(finding.reportId ?? '—') + '</dd>' +
      '</dl><button class="secondary" type="button" data-client-report-action="dismiss" data-client-report-id="' +
        esc(finding.reportId) + '" aria-label="忽略此异常 ' + esc(finding.findingCode) + '"' +
        (finding.status === 'pending' ? '' : ' disabled') + '>忽略此异常</button></li>';
  }).join('');
  const findingsContent = findings.length
    ? '<ol class="security-detail-findings">' + findingItems + '</ol>'
    : '<p class="security-detail-empty">该设备没有异常明细。</p>';
  content.innerHTML = '<section class="security-detail-section"><h4>设备信息</h4>' +
    '<dl class="security-detail-grid security-detail-device-grid">' +
      '<dt>设备 ID</dt><dd><code class="security-detail-code security-full-device-id">' + esc(device.deviceId || '—') + '</code></dd>' +
      '<dt>品牌</dt><dd>' + esc(device.brand || '—') + '</dd>' +
      '<dt>型号</dt><dd>' + esc(device.model || '—') + '</dd>' +
      '<dt>Android 版本</dt><dd>' + esc(device.androidVersion || '—') + '</dd>' +
      '<dt>Android SDK</dt><dd>' + esc(device.androidSdk ?? '—') + '</dd>' +
      '<dt>App 版本</dt><dd>' + esc(device.appVersion || '—') + '</dd>' +
      '<dt>设备封禁</dt><dd>' + (device.blocked ? '已拉黑' : '未拉黑') + '</dd>' +
      '<dt>最近安检</dt><dd><span class="security-badge ' + deviceSecurityStatusClass(device.lastSecurityStatus) + '">' +
        esc(deviceSecurityStatusLabel(device.lastSecurityStatus)) + '</span> · ' + esc(device.lastSecurityCheckAt || '—') + '</dd>' +
      '<dt>异常总次数</dt><dd>' + esc(device.totalReportCount ?? 0) + '</dd>' +
      '<dt>最近上报</dt><dd>' + esc(device.latestReportedAt || '—') + '</dd>' +
    '</dl></section>' +
    '<section class="security-detail-section"><h4>关联账号（' + accounts.length + '）</h4>' +
      '<ul class="security-detail-accounts">' + accountItems + '</ul></section>' +
    '<section class="security-detail-section"><h4>全部异常明细（' + findings.length + '）</h4>' + findingsContent + '</section>';
  const pendingCount = findings.filter(function(finding) { return finding.status === 'pending'; }).length;
  actions.innerHTML = '<button class="danger" type="button" data-device-review-action="ban" data-device-id="' +
    esc(device.deviceId) + '"' + (device.blocked ? ' disabled' : '') + '>拉黑设备</button>' +
    '<button class="secondary" type="button" data-device-review-action="dismiss" data-device-id="' +
    esc(device.deviceId) + '"' + (pendingCount ? '' : ' disabled') + '>全部忽略</button>' +
    '<button class="secondary" type="button" data-device-review-action="unban" data-device-id="' +
    esc(device.deviceId) + '"' + (device.blocked ? '' : ' disabled') + '>解除拉黑</button>';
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

async function refreshClientSecurityReportDevice(deviceId) {
  await loadClientSecurityReports(true);
  const dialog = el('clientSecurityReportDialog');
  if (!dialog?.open || clientSecurityReportDialogDeviceId !== deviceId) return;
  const device = currentClientSecurityDevice(deviceId);
  if (device) renderClientSecurityReportDialog(device);
  else closeClientSecurityReportDialog();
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
    await refreshClientSecurityReportDevice(deviceId);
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
    await refreshClientSecurityReportDevice(clientSecurityReportDialogDeviceId || '');
    show('已忽略该异常项');
  } catch (error) {
    show('忽略异常项失败：' + (error.message || error), true);
  }
}
