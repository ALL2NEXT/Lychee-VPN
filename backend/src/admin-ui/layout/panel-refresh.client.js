 function readAdminPanelAutoRefreshPreferences() {
   try {
     const saved = JSON.parse(window.localStorage.getItem(ADMIN_PANEL_AUTO_REFRESH_STORAGE_KEY) || '{}');
     return saved && typeof saved === 'object' && !Array.isArray(saved) ? saved : {};
   } catch (_) {
     return {};
   }
 }
 function currentAdminPanelName() {
   const panel = document.querySelector('.tab-panel.active[data-panel]');
   return panel ? panel.dataset.panel : '';
 }
 function settingsSectionHasUnsavedChanges(section) {
   return typeof settingsDirtySections !== 'undefined'
     ? settingsDirtySections.has(section)
     : typeof hasUnsavedAdminChanges === 'function' && hasUnsavedAdminChanges();
 }
 function adminPanelRefreshBlockReason(panelName) {
   const settingsSection = ['subscriptions', 'about-page', 'update-management', 'registration-control'].includes(panelName)
     ? panelName : '';
   if (settingsSection && (settingsSectionHasUnsavedChanges(settingsSection) ||
       (typeof settingsSaveInFlight !== 'undefined' && (settingsSaveInFlight === settingsSection || settingsManualSaveRun)))) {
     return '当前模块有未保存修改或正在保存，请稍后刷新';
   }
   if (panelName === 'users' && typeof adminUserBatchBusy !== 'undefined' && adminUserBatchBusy) {
     return '账户批量操作进行中，请稍后再刷新';
   }
   if (panelName === 'device-management' && typeof adminDeviceBatchBusy !== 'undefined' && adminDeviceBatchBusy) {
     return '设备批量操作进行中，请稍后再刷新';
   }
   const notificationEditor = document.getElementById('notificationEditor');
   if (panelName === 'notifications' && notificationEditor && !notificationEditor.hidden) {
     return '通知编辑窗口打开时暂停刷新';
   }
   if (panelName === 'subscriptions' && typeof subscriptionRefreshInFlight !== 'undefined' && subscriptionRefreshInFlight) {
     return '订阅更新进行中，请稍后再刷新';
   }
   return '';
 }
 async function refreshAdminSettingsPanel(section) {
   const response = await fetch(ADMIN_API_BASE + '/state', {
     headers: headers(),
     cache: 'no-store'
   });
   const data = parseResponseJson(await response.text());
   if (!response.ok) {
     show(data.error || ('配置读取失败（HTTP ' + response.status + '）'), true);
     return false;
   }
   currentState = data;
   fillState(data, section);
   return true;
 }
 async function refreshCurrentAdminPanel(automatic) {
   const panelName = currentAdminPanelName();
   const button = document.getElementById('dashboardRefreshButton');
   const refreshLabel = button && button.querySelector('[data-dashboard-refresh-label]');
   const refreshers = {
     'user-trends': function() { return loadUsers(true); },
     'traffic-trends': function() { return loadTrafficChart(trafficPeriod); },
     'profile-ratio': function() { return loadUsers(true); },
     'users': function() { return loadAdminUsers(true); },
     'device-management': function() { return loadAdminDevices(true); },
     'registration-control': function() { return refreshAdminSettingsPanel('registration-control'); },
     'subscriptions': function() { return refreshAdminSettingsPanel('subscriptions'); },
     'about-page': function() { return refreshAdminSettingsPanel('about-page'); },
     'update-management': function() { return refreshAdminSettingsPanel('update-management'); },
     'notifications': function() { return loadAdminNotifications(); },
     'environment-anomalies': function() { return loadClientSecurityReports(true); },
     'system-logs': function() { return loadSystemLogs(true); },
     'system-log-settings': function() { return loadSystemLogRecordingSettings(true); }
   };
   if (!adminToken || adminPanelRefreshInFlight) return false;
   const refresh = refreshers[panelName];
   if (!refresh) {
     if (!automatic) show('当前页面没有可刷新的数据');
     return false;
   }
   const blockReason = adminPanelRefreshBlockReason(panelName);
   if (blockReason) {
     if (!automatic) show(blockReason, true);
     return false;
   }

   adminPanelRefreshInFlight = true;
   if (button) {
     button.disabled = true;
     button.setAttribute('aria-busy', 'true');
     if (refreshLabel) refreshLabel.textContent = '刷新中…';
   }
   try {
     const refreshed = await refresh();
     if (refreshed === false) return false;
     return true;
   } catch (error) {
     if (!automatic) show('当前页面刷新失败：' + ((error && error.message) || '请检查网络'), true);
     return false;
   } finally {
     adminPanelRefreshInFlight = false;
     if (button) {
       button.disabled = false;
       button.removeAttribute('aria-busy');
       if (refreshLabel) refreshLabel.textContent = '刷新';
     }
   }
 }
 function syncAdminPanelAutoRefresh(panelName) {
   if (adminPanelAutoRefreshTimer) clearInterval(adminPanelAutoRefreshTimer);
   adminPanelAutoRefreshTimer = null;
   const activePanel = panelName || currentAdminPanelName();
   const toggle = document.getElementById('dashboardAutoRefreshToggle');
   const enabled = adminPanelAutoRefreshPreferences[activePanel] === true;
   if (toggle) toggle.checked = enabled;
   if (!enabled || !activePanel) return;
   adminPanelAutoRefreshTimer = setInterval(function() {
     if (!adminToken || document.hidden || currentAdminPanelName() !== activePanel) return;
     void refreshCurrentAdminPanel(true);
   }, ADMIN_PANEL_AUTO_REFRESH_INTERVAL_MS);
 }
 function setAdminPanelAutoRefresh(enabled) {
   const panelName = currentAdminPanelName();
   if (!panelName) return;
   adminPanelAutoRefreshPreferences[panelName] = Boolean(enabled);
   try {
     window.localStorage.setItem(ADMIN_PANEL_AUTO_REFRESH_STORAGE_KEY, JSON.stringify(adminPanelAutoRefreshPreferences));
   } catch (_) {}
   syncAdminPanelAutoRefresh(panelName);
 }
 function stopAdminPanelAutoRefresh() {
   if (adminPanelAutoRefreshTimer) clearInterval(adminPanelAutoRefreshTimer);
   adminPanelAutoRefreshTimer = null;
 }
