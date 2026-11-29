import userTrendsPanel from "../pages/dashboard/user-trends.html";
import trafficTrendsPanel from "../pages/dashboard/traffic-trends.html";
import profileRatioPanel from "../pages/dashboard/profile-ratio.html";
import usersPanel from "../pages/users/users.html";
import devicesPanel from "../pages/devices/device-management.html";
import securityPanel from "../pages/security/environment-anomalies.html";
import subscriptionsPanel from "../pages/subscriptions/subscriptions.html";
import notificationsPanel from "../pages/notifications/notifications.html";
import aboutPanel from "../pages/settings/about-page.html";
import appUpdatesPanel from "../pages/settings/update-management.html";
import registrationPanel from "../pages/registration-codes/registration-control.html";
import systemLogsPanel from "../pages/system-logs/system-logs.html";
import systemLogSettingsPanel from "../pages/system-logs/system-log-settings.html";

export const adminPanels = [
  userTrendsPanel,
  trafficTrendsPanel,
  profileRatioPanel,
  usersPanel,
  devicesPanel,
  securityPanel,
  subscriptionsPanel,
  notificationsPanel,
  aboutPanel,
  appUpdatesPanel,
  registrationPanel,
  systemLogsPanel,
  systemLogSettingsPanel,
].join("");
