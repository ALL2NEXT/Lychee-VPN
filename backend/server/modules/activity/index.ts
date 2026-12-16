import type { Env } from "../../infrastructure/runtime/env.ts";
import type { RequestUserIdentity } from "../../shared/observability.ts";
import { rateLimitAuth } from "../session/index.ts";

export interface Rule {
  id: string;
  name: string;
  threshold: number;
  window_ms: number;
  strategy: "limit" | "reject" | "record";
  risk: string;
  dimension: "ip_path" | "ip";
  parameters: string;
}
export interface Activity {
  requestId: string;
  path: string;
  ip: string;
  user: RequestUserIdentity | null;
  time: number;
  signals: Set<string>;
  blocked?: Rule;
  findings?: number[];
}

export async function activeRules(env: Env) {
  return env.ACTIVITY_DB ? (await env.ACTIVITY_DB.prepare(
    "SELECT * FROM security_rules_mb WHERE enabled=1",
  ).all<Rule>()).results : [];
}

function bucket(ctx: Activity, rule: Rule) {
  return JSON.stringify([rule.id, ctx.ip, ctx.path, ctx.user?.uid, ctx.user?.deviceId,
    rule.id === "environment" ? ctx.findings : null, rule.window_ms, Math.floor(ctx.time / rule.window_ms)]);
}

function matches(rule: Rule, path: string) {
  const filter = JSON.parse(rule.parameters).path;
  return !filter || filter === path;
}

export async function checkActivity(env: Env, ctx: Activity, rules: Rule[]) {
  if (!ctx.ip || !env.USERS_DB) return;
  for (const rule of rules) {
    if (!matches(rule,ctx.path)) continue;
    if (rule.id !== "frequency" && !(rule.id === "register" && ctx.path === "/api/account/register")) continue;
    const exceeded = await rateLimitAuth(env, `activity:${rule.id}:${rule.window_ms}:${rule.dimension === "ip" ? "*" : ctx.path}`,
      ctx.ip, rule.threshold, rule.window_ms);
    if (!exceeded) continue;
    ctx.signals.add(rule.id);
    if (rule.strategy !== "record") return ctx.blocked = rule;
  }
  if (ctx.path === "/api/account/login") {
    for (const rule of rules.filter(r => ["login_failure","brute_force"].includes(r.id) && r.strategy !== "record" && matches(r,ctx.path))) {
      if (await env.ACTIVITY_DB?.prepare("SELECT 1 FROM security_events_mb WHERE bucket=?")
        .bind(bucket(ctx,rule)).first()) return ctx.blocked = rule;
    }
  }
}

export async function saveActivity(env: Env, ctx: Activity, status: number, rules: Rule[]) {
  const db = env.ACTIVITY_DB;
  if (!db) return;
  const { requestId, path, user, time } = ctx;
  const identity = [user?.uid ?? null, user?.deviceId ?? null, ctx.ip || null];
  const action = path.startsWith("/api/subscription/") ? "subscription" : path.slice(5).replace(/^account\//, "");
  const result = status >= 500 ? "fault" : status >= 400 ? "failure" : "success";
  const statements = [db.prepare(`INSERT INTO activity_events_mb
    (request_id,uid,device,ip,action,path,result,status,occurred_at) VALUES(?,?,?,?,?,?,?,?,?)`)
    .bind(requestId,...identity,action,path,result,status,time)];
  if (ctx.blocked) ctx.signals.add(ctx.blocked.id);
  for (const rule of rules) {
    if (!ctx.signals.has(rule.id) || !matches(rule,path)) continue;
    if (!["register","frequency"].includes(rule.id) && rule.threshold > 1) {
      if (!ctx.ip || !env.USERS_DB || !await rateLimitAuth(env, `signal:${rule.id}:${rule.window_ms}:${rule.dimension === "ip" ? "*" : path}`,
        ctx.ip, rule.threshold - 1, rule.window_ms)) continue;
    }
    const strategy = ctx.blocked === rule ? rule.strategy : status === 429 ? "limit" : status >= 400 ? "reject" : "record";
    statements.push(db.prepare(`INSERT INTO security_events_mb
      (rule_id,request_id,uid,device,ip,kind,risk,path,strategy,first_seen_at,last_seen_at,summary,bucket)
      VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(bucket) DO UPDATE SET hits=hits+1,
      first_seen_at=MIN(first_seen_at,excluded.first_seen_at),last_seen_at=MAX(last_seen_at,excluded.last_seen_at),
      request_id=excluded.request_id,strategy=excluded.strategy`)
      .bind(rule.id,requestId,...identity,rule.id,rule.risk,path,strategy,time,time,rule.id === "environment" ? rule.name+" #"+ctx.findings?.join(",#") : rule.name,bucket(ctx,rule)));
  }
  await db.batch(statements);
}

export async function pruneActivity(env: Env) {
  const db = env.ACTIVITY_DB;
  const now = Date.now(), day = 86400000;
  const users = env.USERS_DB;
  await Promise.all([db?.batch([
    db.prepare("DELETE FROM activity_events_mb WHERE occurred_at < ?").bind(now - 30*day),
    db.prepare("DELETE FROM security_events_mb WHERE last_seen_at < ?").bind(now - 90*day),
  ]), users?.batch([
    users.prepare("DELETE FROM account_device_ip_relations_mb WHERE last_seen_at < ?").bind(now - 365*day),
    users.prepare("DELETE FROM ip_addresses_mb WHERE NOT EXISTS (SELECT 1 FROM account_device_ip_relations_mb WHERE ip_id=ip_addresses_mb.id)"),
  ])]);
}
