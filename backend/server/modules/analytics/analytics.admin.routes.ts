import type { Env } from "../../infrastructure/runtime/env.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { normalizeGrowthDateKey, normalizeGrowthPeriod } from "./analytics.domain.ts";
import { readDashboardDevices, readUserActivity, readUserGrowth, readUserTraffic } from "./analytics.service.ts";

const reports = {
  growth: readUserGrowth,
  traffic: readUserTraffic,
  activity: readUserActivity,
};

export async function handleAdminAnalytics(path: string, request: Request, env: Env) {
  if (request.method !== "GET") return null;
  if (path === "/api/dashboard/devices") return json(await readDashboardDevices(env));
  const match = /^\/api\/users\/(growth|traffic|activity)$/.exec(path);
  if (!match) return null;
  const report = match[1] as keyof typeof reports;
  const params = new URL(request.url).searchParams;
  const period = normalizeGrowthPeriod(params.get("period"));
  const startDate = normalizeGrowthDateKey(params.get("start"));
  const endDate = normalizeGrowthDateKey(params.get("end"));
  if (startDate === null || endDate === null) return json({ ok: false, error: `invalid_${report}_date_range` }, 400);
  if (startDate && endDate && startDate > endDate) return json({ ok: false, error: `invalid_${report}_date_order` }, 400);
  return json(await reports[report](env, period, startDate, endDate));
}
