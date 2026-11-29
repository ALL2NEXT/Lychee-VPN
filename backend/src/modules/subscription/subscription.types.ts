import type { SubscriptionAccountStatus, UserIdentityType } from "../account/account.types.ts";

export type SubscriptionMembershipStatus = "member" | "non_member";

export interface SubscriptionSource {
  id: string;
  name: string;
  url: string;
  sourceType?: "url" | "content";
  contentKey?: string;
  enabled: boolean;
  updateEnabled: boolean;
  cacheMinutes: number;
  autoRename: boolean;
  deduplicate: boolean;
  content: string;
  remark: string;
}

export interface SubscriptionGroup {
  id: string;
  name: string;
  enabled: boolean;
  allowedStatuses: SubscriptionAccountStatus[];
  allowedIdentityTypes: UserIdentityType[];
  allowedMembershipTypes: SubscriptionMembershipStatus[];
  minAppVersion: string;
  maxAppVersion: string;
  subscriptions: SubscriptionSource[];
}

export interface SubscriptionAccess {
  accountStatus: SubscriptionAccountStatus;
  identityType: UserIdentityType;
  vipActive: boolean;
  appVersion: string;
  registered: boolean;
}
