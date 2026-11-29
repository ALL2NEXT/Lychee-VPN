  let currentState = null;
  let adminToken = '';
  let systemLogsData = null;
  let systemLogsLoading = false;
  let systemLogsOffset = 0;
  let systemLogsCategory = '';
 let growthPeriod = 'day';
 let growthRequestId = 0;
 let activityPeriod = 'day';
 let activityRequestId = 0;
 let trafficPeriod = 'day';
 let trafficRequestId = 0;
 const ADMIN_API_BASE = "__ADMIN_BASE_PATH__/api";
 const ADMIN_PANEL_AUTO_REFRESH_STORAGE_KEY = 'chimera.admin.panel-auto-refresh.v1';
 const ADMIN_PANEL_AUTO_REFRESH_INTERVAL_MS = 30000;
 let adminPanelAutoRefreshPreferences = readAdminPanelAutoRefreshPreferences();
 let adminPanelAutoRefreshTimer = null;
 let adminPanelRefreshInFlight = false;
 const loginGate = document.getElementById('loginGate');
 const loginForm = document.getElementById('loginForm');
 const passwordInput = document.getElementById('adminPassword');
 const loginStatusEl = document.getElementById('loginStatus');
 const statusEl = document.getElementById('status');
 function el(id) { return document.getElementById(id); }
 function value(id) { return el(id).value.trim(); }
 function setValue(id, data) { el(id).value = data == null ? '' : data; }
 function checked(id, data) { el(id).checked = Boolean(data); }
 function esc(data) { return String(data == null ? '' : data).replace(/[&<>"']/g, function(c) { return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]; }); }
 function formatMegabytes(megabytes) {
   let value = Number(megabytes) || 0;
   const units = ['MB', 'GB', 'TB', 'PB'];
   let index = 0;
   while (value >= 1024 && index < units.length - 1) { value /= 1024; index++; }
   if (value === 0) return '0 MB';
   if (index === 0 && value < 0.01) return '<0.01 MB';
   return value.toFixed(value >= 100 ? 0 : value >= 10 ? 1 : 2) + ' ' + units[index];
 }
 function headers() { return {'content-type':'application/json','authorization':'Bearer ' + adminToken}; }
 function show(message, error) { statusEl.textContent = message; statusEl.style.color = error ? '#c42b1c' : '#107c10'; }
 // 页面标题与临时操作提示分开，保存控件可以和标题保持同一行。
 function showDashboardTitle(name) {
   const tab = document.querySelector('.tab-button[data-tab="' + name + '"]');
   const title = document.getElementById('dashboardTitle');
   if (title) title.textContent = tab ? tab.textContent.trim() : '';
   statusEl.textContent = '';
   statusEl.style.color = '#107c10';
 }
 function showLoginError(message) { loginStatusEl.textContent = message || ''; }
