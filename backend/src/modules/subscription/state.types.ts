import type { SubscriptionGroup } from "./subscription.types.ts";
import type { Settings } from "../configuration/settings.types.ts";

export interface AppState {
  version: 2;
  /** 按客户端可见的订阅 ID 分别记录版本号。 */
  subscriptionVersions: Record<string, number>;
  subscriptionGroups: SubscriptionGroup[];
  settings: Settings;
  updatedAt?: string;
}
