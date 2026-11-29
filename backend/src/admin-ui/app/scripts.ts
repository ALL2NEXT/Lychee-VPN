import core from "./core.client.js";
import apiHelpers from "../services/admin-api.client.js";
import panelRefresh from "../layout/panel-refresh.client.js";
import adminSession from "./session.client.js";
import adminNavigation from "../layout/navigation.client.js";
import notifications from "../pages/notifications/notifications.client.js";
import systemLogs from "../pages/system-logs/system-logs.client.js";
import apiStatistics from "../pages/analytics/api-statistics.client.js";
import security from "../pages/security/security.client.js";
import deviceManagement from "../pages/devices/device-management.client.js";
import dashboardCharts from "../pages/dashboard/dashboard-charts.client.js";
import users from "../pages/users/users.client.js";
import userManagement from "../pages/users/user-management.client.js";
import settingsDrafts from "../pages/settings/settings-drafts.client.js";
import subscriptions from "../pages/subscriptions/subscriptions.client.js";
import fillSettings from "../pages/settings/fill-state.client.js";
import readSubscriptions from "../pages/subscriptions/read-subscriptions.client.js";
import settingsForm from "../pages/settings/form.client.js";
import registrationCodes from "../pages/registration-codes/registration-codes.client.js";
import vipCodes from "../pages/vip-codes/vip-codes.client.js";
import issueRegistrationCode from "../pages/registration-codes/issue-registration-codes.client.js";
import saveSettings from "../pages/settings/settings.client.js";

// The classic script shares one scope. Keep page initialization in source order.
export const adminScript = [
  [core, apiHelpers, panelRefresh, adminSession, adminNavigation].join(""),
  notifications,
  systemLogs,
  apiStatistics,
  security,
  deviceManagement,
  dashboardCharts,
  users,
  userManagement,
  settingsDrafts,
  [
    subscriptions,
    fillSettings,
    readSubscriptions,
    settingsForm,
    registrationCodes,
    vipCodes,
    issueRegistrationCode,
    saveSettings,
  ].join(""),
].join("\n");
