import { DEFAULT_SUBSCRIPTION_CACHE_MINUTES, MAX_SUBSCRIPTION_CACHE_MINUTES } from "./subscription.constants.ts";

export function normalizeSubscriptionCacheMinutes(value: unknown) {
  if (value === undefined || value === null || value === "") {
    return DEFAULT_SUBSCRIPTION_CACHE_MINUTES;
  }
  const minutes = Number(value);
  return Number.isFinite(minutes)
    ? Math.min(Math.max(Math.round(minutes), 0), MAX_SUBSCRIPTION_CACHE_MINUTES)
    : DEFAULT_SUBSCRIPTION_CACHE_MINUTES;
}
