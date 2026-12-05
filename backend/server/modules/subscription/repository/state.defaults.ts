import type { AppState } from "../types/state.types.ts";

export const STATE_KEY = "state:v1";

export const DEFAULT_STATE: AppState = {
  version: 2,
  subscriptionVersions: {},
  subscriptionGroups: [],
  settings: {
    websiteUrl: "",
    feedbackEmail: "",
    feedbackUrl: "",
    githubUrl: "",
    telegramUrl: "",
    latestAppVersion: "",
    appDownloadUrl: "",
    // 后台可以关闭新用户注册。
    registrationEnabled: true,
    requireAdminRegistrationCode: false,
  },
};
