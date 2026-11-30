export type GrowthPeriod = "day" | "week" | "month";

export interface GrowthSample { dateKey: string; newUsers: number }

export interface TrafficSample { dateKey: string; uploadBytes: number; downloadBytes: number }

export interface ActivitySample { dateKey: string; userId: number | null }
