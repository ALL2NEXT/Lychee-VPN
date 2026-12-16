export interface RequestUserIdentity {
  userId: number;
  sessionId?: string;
  uid: string;
  deviceId: string;
  source: "session" | "login" | "registration";
}
