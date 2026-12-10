import { initializeAdminDeviceLoginPolicy, initializeAdminUsers, loadAdminUsers } from "../modules/account/index.client.js";
import {
  apiStatisticsCatalog, initializeApiStatistics, loadApiStatistics, loadApiStatisticsIfMissing, renderApiStatistics,
} from "../modules/analytics/index.client.js";
import { initializeDashboard } from "../modules/dashboard/index.client.js";
import { initializeAdminDevices } from "../modules/device/index.client.js";
import { initializeVipCodes } from "../modules/membership/index.client.js";
import { initializeNotifications } from "../modules/notification/index.client.js";
import { initializeRegistrationCodes } from "../modules/registration/index.client.js";
import { initializeSubscriptionManager } from "../modules/subscription/index.client.js";
import { initializeSystemLogs } from "../modules/system-log/index.client.js";
import { initializeAppUpdateSettings } from "../modules/configuration/index.client.js";
import { initializeNavigation } from "./navigation.client.js";
import { initializeAdminSession } from "./session.client.js";
import { initializeSettingsDrafts, initializeSubscriptionTab, markSettingsDirty } from "./settings.client.js";

initializeAdminSession();
initializeNavigation();
initializeNotifications();
initializeSystemLogs({
  catalog: apiStatisticsCatalog,
  load: loadApiStatistics,
  loadIfMissing: loadApiStatisticsIfMissing,
  render: renderApiStatistics,
});
initializeApiStatistics();
initializeAdminUsers();
initializeAdminDeviceLoginPolicy();
initializeAdminDevices();
initializeDashboard();
initializeSubscriptionManager(function() { markSettingsDirty('subscriptions'); });
initializeRegistrationCodes();
initializeVipCodes();
initializeSettingsDrafts();
initializeAppUpdateSettings();
initializeSubscriptionTab();
