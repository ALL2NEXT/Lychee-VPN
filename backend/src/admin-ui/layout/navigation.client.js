 function activateTab(name) {
   showDashboardTitle(name);
   document.body.classList.toggle('subscriptions-fullscreen', name === 'subscriptions');
   document.querySelectorAll('.tab-button[data-tab]').forEach(function(button) {
     const active = button.dataset.tab === name;
     button.classList.toggle('active', active);
     button.setAttribute('aria-selected', active ? 'true' : 'false');
   });
   document.querySelectorAll('.nav-group').forEach(function(group) {
     const isChildTab = Array.from(group.querySelectorAll('.tab-button[data-tab]')).some(function(button) {
       return button.dataset.tab === name;
     });
     if (!isChildTab) return;
     const parent = group.querySelector('.nav-parent');
     const submenu = group.querySelector('.nav-submenu');
     group.classList.add('expanded');
     if (parent) parent.setAttribute('aria-expanded', 'true');
     if (submenu) submenu.hidden = false;
   });
   document.querySelectorAll('.tab-panel').forEach(function(panel) {
     panel.classList.toggle('active', panel.dataset.panel === name);
   });
   syncAdminPanelAutoRefresh(name);
   if (name === 'users' && typeof loadAdminUsers === 'function' && !adminUserData && !adminUserLoading) {
     loadAdminUsers();
   }
   if (name === 'device-management' && typeof loadAdminDevices === 'function' &&
       !adminDeviceData && !adminDeviceLoading) {
     loadAdminDevices();
   }
   if (name === 'system-logs' && !systemLogsData && !systemLogsLoading) {
     loadSystemLogs();
   }
   if (name === 'environment-anomalies' && typeof loadClientSecurityReports === 'function') {
     loadClientSecurityReports();
   }
   if (name === 'system-log-settings' && typeof loadSystemLogRecordingSettings === 'function') {
     loadSystemLogRecordingSettings();
   }
 }
 document.getElementById('dashboardRefreshButton').addEventListener('click', function() {
   void refreshCurrentAdminPanel(false);
 });
 document.getElementById('dashboardAutoRefreshToggle').addEventListener('change', function(event) {
   setAdminPanelAutoRefresh(event.target.checked);
 });
   document.querySelectorAll('.tab-button[data-tab]').forEach(function(button) {
   button.onclick = function() {
     activateTab(button.dataset.tab);
     window.scrollTo({top: 0, behavior: 'auto'});
   };
 });
 document.querySelectorAll('.nav-parent').forEach(function(button) {
   button.onclick = function() {
     const group = button.closest('.nav-group');
     const submenu = group && group.querySelector('.nav-submenu');
     const expanded = button.getAttribute('aria-expanded') === 'true';
     button.setAttribute('aria-expanded', expanded ? 'false' : 'true');
   if (submenu) submenu.hidden = expanded;
   };
  });
