export type AccountType = "banned" | "formal";

export type UserIdentityType = "human" | "bot";

export type UserStatus = "active" | "banned";

export type SubscriptionAccountStatus = "normal" | "banned";

export interface TrafficPeriod {
  uploadBytes: number;
  downloadBytes: number;
  totalBytes: number;
}

export interface AccountTraffic {
  today: TrafficPeriod;
  month: TrafficPeriod;
  total: TrafficPeriod;
  lastReportAt: string | null;
}

export interface User {
  uid: string;
  nickname: string;
  accountType: AccountType;
  email: string;
  emailVerified: boolean;
  brand: string;
  model: string;
  androidVersion: string;
  androidSdk: number;
  appVersion: string;
  createdAt: string;
  vipActive: boolean;
  vipExpiresAt: string | null;
  deviceBlocked?: boolean;
  traffic?: AccountTraffic;
}

export type PublicAccount = Omit<User, "createdAt"> & { deviceBlocked: boolean };
