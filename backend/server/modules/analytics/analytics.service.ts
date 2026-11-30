import type { Env } from "../../infrastructure/runtime/env.ts";
import { ensureUserSchema } from "../../infrastructure/storage/user-schema.ts";
import { beijingTimestamp, usagePeriodKeys } from "../../shared/time.ts";
import { buildUserActivityPoints, buildUserGrowthPoints, buildUserTrafficPoints } from "./analytics.domain.ts";
import { readActivitySamples, readDashboardProfiles, readGrowthSamples, readTrafficSamples } from "./analytics.repository.ts";
import type { GrowthPeriod } from "./analytics.types.ts";

export async function readUserGrowth(env: Env, period: GrowthPeriod, startDate: string, endDate: string) {
  const db = await ensureUserSchema(env);
  const now = new Date();
  const today = usagePeriodKeys(now).day;
  const lastDay = endDate && endDate < today ? endDate : today;
  const points = buildUserGrowthPoints(await readGrowthSamples(db, lastDay), period, now, startDate, endDate);
  return { ok: true, period, startDate: startDate || null, endDate: endDate || null, points, generatedAt: beijingTimestamp() };
}

export async function readUserTraffic(env: Env, period: GrowthPeriod, startDate: string, endDate: string) {
  const db = await ensureUserSchema(env);
  const points = buildUserTrafficPoints(await readTrafficSamples(db, startDate, endDate), period, new Date(), startDate, endDate);
  return { ok: true, period, startDate: startDate || null, endDate: endDate || null, points, generatedAt: beijingTimestamp() };
}

export async function readUserActivity(env: Env, period: GrowthPeriod, startDate: string, endDate: string) {
  const db = await ensureUserSchema(env);
  const points = buildUserActivityPoints(await readActivitySamples(db, startDate, endDate), period, new Date(), startDate, endDate);
  return { ok: true, period, startDate: startDate || null, endDate: endDate || null, points, generatedAt: beijingTimestamp() };
}

export async function readDashboardDevices(env: Env) {
  const users = await readDashboardProfiles(await ensureUserSchema(env));
  return { ok: true, users, generatedAt: beijingTimestamp() };
}
