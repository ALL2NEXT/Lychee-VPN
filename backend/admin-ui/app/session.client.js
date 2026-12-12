import { ADMIN_STATE_URL, headers, parseResponseJson } from "../core/network/admin-api.client.js";
import { getAdminSession, setAdminSessionExpiredHandler, setAdminToken } from "../core/session/admin-session.client.js";
import { show } from "../shared/components/status.client.js";
import { el } from "../shared/util/dom.client.js";
import { bindActions } from "../shared/util/actions.client.js";
import { isAdminUserBatchBusy, resetAdminDeviceLoginPolicy, resetAdminUsers } from "../modules/account/index.client.js";
import { resetApiStatistics } from "../modules/analytics/index.client.js";
import { loadDashboard } from "../modules/dashboard/index.client.js";
import { isAdminDeviceBatchBusy, resetAdminDevices } from "../modules/device/index.client.js";
import { resetAdminNotifications } from "../modules/notification/index.client.js";
import { resetSystemLogs } from "../modules/system-log/index.client.js";
import { activateTab } from "./navigation.client.js";
import { stopAdminPanelAutoRefresh } from "./panel-refresh.client.js";
import { clearSavedSettings, fillState, hasUnsavedAdminChanges, isSettingsSaveInFlight } from "./settings.client.js";

export function initializeAdminSession() {
  const loginGate = el('loginGate');
  const loginForm = el('loginForm');
  const passwordInput = el('adminPassword');
  const loginStatus = el('loginStatus');
  const submit = loginForm.querySelector('[type="submit"]');
  function showLoginError(message) { loginStatus.textContent = message || ''; }

  loginForm.onsubmit = async function(event) {
    event.preventDefault();
    const password = passwordInput.value.trim();
    if (!password) return showLoginError('请输入管理密码');
    if (submit.disabled) return;
    submit.disabled = true;
    showLoginError('验证中…');
    try {
      const response = await fetch(new URL(ADMIN_STATE_URL, window.location.origin).toString(), {
        method: 'GET',
        headers: headers(password),
        cache: 'no-store'
      });
      const responseText = await response.text();
      const data = parseResponseJson(responseText);
      if (!response.ok) {
        if (response.status === 401) {
          try {
            const healthResponse = await fetch('/health');
            const health = await healthResponse.json();
            if (health.bindings && health.bindings.adminToken === false) {
              return showLoginError('Worker 尚未配置 ADMIN_TOKEN');
            }
          } catch (_) {}
        }
        if (response.status === 404) {
          return showLoginError('后台接口路径不存在，请确认使用当前管理地址');
        }
        if (response.status >= 500) {
          return showLoginError('后台配置读取失败，请检查 CONFIG 绑定和 Worker 日志');
        }
        return showLoginError('密码错误或后台地址无效（HTTP ' + response.status + '）');
      }
      // 认证成功后立即进入后台；用户列表、图表等模块失败不应阻止登录。
      setAdminToken(password);
      const session = getAdminSession();
      loginGate.hidden = true;
      el('dashboard').hidden = false;
      try {
        fillState(data);
        activateTab('user-trends');
      } catch (error) {
        show('后台已登录，但页面初始化失败，请刷新页面', true);
        console.error('admin dashboard initialization failed', error);
      }
      passwordInput.value = '';
      showLoginError('');
      void loadDashboard().then(function(usersLoaded) {
        if (getAdminSession() === session && !usersLoaded) show('已进入后台，但用户数据读取失败', true);
      });
    } catch (error) {
      setAdminToken('');
      showLoginError('无法连接后台，请检查网络或确认管理地址正确');
    } finally {
      submit.disabled = false;
    }
  };

  function logout() {
    if (isSettingsSaveInFlight() || isAdminUserBatchBusy() || isAdminDeviceBatchBusy()) {
      show('正在保存或处理用户，请等待完成后退出', true);
      return;
    }
    if (hasUnsavedAdminChanges() &&
        !confirm('还有未保存修改，确定放弃并退出后台？')) return;
    closeSession('');
  }

  function closeSession(message) {
    setAdminToken('');
    clearSavedSettings();
    resetAdminUsers();
    resetAdminDeviceLoginPolicy();
    resetAdminDevices();
    resetAdminNotifications();
    stopAdminPanelAutoRefresh();
    resetSystemLogs();
    resetApiStatistics();
    show('');
    el('dashboard').hidden = true;
    loginGate.hidden = false;
    passwordInput.value = '';
    showLoginError(message);
    passwordInput.focus();
  }

  setAdminSessionExpiredHandler(function() { closeSession('管理员会话已失效，请重新登录'); });
  bindActions('click', 'data-session-action', { logout });
}
