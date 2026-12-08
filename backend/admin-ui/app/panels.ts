import userTrendsPanel from "../modules/dashboard/user-trends.html";
import trafficTrendsPanel from "../modules/dashboard/traffic-trends.html";
import profileRatioPanel from "../modules/dashboard/profile-ratio.html";
import usersPanel from "../modules/account/users.html";
import devicesDialog from "../modules/device/device-management-dialog.html";
import securityPanel from "../modules/security/environment-anomalies.html";
import subscriptionsPanel from "../modules/subscription/subscriptions.html";
import notificationsPanel from "../modules/notification/notifications.html";
import aboutPanel from "../modules/configuration/about-page.html";
import appUpdatesPanel from "../modules/configuration/update-management.html";
import registrationPanel from "../modules/registration/registration-control.html";
import vipCodesPanel from "../modules/membership/vip-codes.html";
import systemLogsPanel from "../modules/system-log/system-logs.html";
import systemLogSettingsPanel from "../modules/system-log/system-log-settings.html";

import apiStatisticsPanel from "../modules/analytics/api-statistics.html";

export const adminPanels = [
  userTrendsPanel,
  trafficTrendsPanel,
  profileRatioPanel,
  usersPanel.replace("<!-- __DEVICE_MANAGEMENT_DIALOG__ -->", () => devicesDialog),
  securityPanel,
  subscriptionsPanel,
  notificationsPanel,
  aboutPanel,
  appUpdatesPanel,
  registrationPanel,
  vipCodesPanel,
  systemLogsPanel,
  systemLogSettingsPanel.replace("<!-- __API_STATISTICS__ -->", () => apiStatisticsPanel),
].join("");
