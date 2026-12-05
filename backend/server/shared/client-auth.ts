export interface ClientAuth {
  userId: number;
  uid: string;
  deviceId: string;
  deviceRowId: number;
  sessionId: string;
  email: string;
  emailVerified: boolean;
  access: {
    accountStatus: "normal";
    identityType: "human" | "bot";
    vipActive: boolean;
    appVersion: string;
  };
}
