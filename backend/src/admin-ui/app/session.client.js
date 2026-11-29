 function adminErrorMessage(error, fallback) {
   if (error === 'invalid_latest_app_version') return '最新应用版本格式无效，请使用类似 1.2.3 的数字版本号';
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
 loginForm.onsubmit = async function(event) {
   event.preventDefault();
   const password = passwordInput.value.trim();
   if (!password) return showLoginError('请输入管理密码');
   adminToken = password;
   showLoginError('验证中…');
   try {
     const response = await fetch(adminApiUrl('/state'), {
       method: 'GET',
       headers: headers(),
       cache: 'no-store'
     });
     const responseText = await response.text();
     const data = parseResponseJson(responseText);
     if (!response.ok) {
       adminToken = '';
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
     currentState = data;
     // 认证成功后立即进入后台；用户列表、图表等模块失败不应阻止登录。
     loginGate.hidden = true;
     el('dashboard').hidden = false;
     try {
       fillState(data);
       activateTab('user-trends');
     } catch (error) {
       show('后台已登录，但页面初始化失败，请刷新页面', true);
       console.error('admin dashboard initialization failed', error);
     }
     const usersLoaded = await loadUsers();
     if (!usersLoaded) show('已进入后台，但用户数据读取失败', true);
     passwordInput.value = '';
     showLoginError('');
   } catch (error) {
     adminToken = '';
     showLoginError('无法连接后台，请检查网络或确认管理地址正确');
   }
 };
 function logout() {
   if ((typeof settingsSaveInFlight !== 'undefined' && settingsSaveInFlight) ||
       (typeof adminUserBatchBusy !== 'undefined' && adminUserBatchBusy) ||
       (typeof adminDeviceBatchBusy !== 'undefined' && adminDeviceBatchBusy)) {
     show('正在保存或处理用户，请等待完成后退出', true);
     return;
   }
   if (typeof hasUnsavedAdminChanges === 'function' && hasUnsavedAdminChanges() &&
       !confirm('还有未保存修改，确定放弃并退出后台？')) return;
   adminToken = '';
   currentState = null;
   if (typeof resetSettingsDrafts === 'function') resetSettingsDrafts();
   if (typeof resetAdminUsers === 'function') resetAdminUsers();
   if (typeof resetAdminDeviceManagement === 'function') resetAdminDeviceManagement();
   if (typeof resetAdminNotifications === 'function') resetAdminNotifications();
   stopAdminPanelAutoRefresh();
   if (typeof closeSystemLogDetails === 'function') closeSystemLogDetails();
   systemLogsData = null;
   systemLogsLoading = false;
   systemLogsOffset = 0;
   systemLogsCategory = '';
   el('systemLogCategory').value = 'all';
   systemLogsEndpointPath = '';
   systemLogsEndpointMethod = '';
   if (typeof apiStatisticsData !== 'undefined') apiStatisticsData = null;
   if (typeof apiStatisticsRequestId !== 'undefined') apiStatisticsRequestId += 1;
   statusEl.textContent = '';
   el('dashboard').hidden = true;
   loginGate.hidden = false;
   passwordInput.value = '';
   showLoginError('');
   passwordInput.focus();
 }
