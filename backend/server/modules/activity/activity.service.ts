import type { Env } from "../../infrastructure/runtime/env.ts";
import { changeManagedDeviceBans } from "../security/index.ts";

export async function listActivity(env: Env, page: string, query: URLSearchParams) {
  const db = env.ACTIVITY_DB;
  if (!db) throw new Error("activity_unavailable");
  if (page === "rules") return db.prepare("SELECT * FROM security_rules_mb ORDER BY id").all();
  const security = page === "incidents";
  const table = security ? "security_events_mb" : "activity_events_mb";
  const time = security ? "last_seen_at" : "occurred_at";
  const where: string[] = [];
  const values: (number|string)[] = [];
  for (const key of ["uid","device","ip","request_id",...(security ? ["kind","risk","state"] : ["action","result"])]) {
    const value = query.get(key)?.trim();
    if (value) {
      where.push(key + "=?");
      values.push(value);
    }
  }
  for (const key of ["from","to"]) {
    const value = Number(query.get(key));
    if (Number.isSafeInteger(value) && value > 0) {
      where.push(time + (key === "from" ? ">=?" : "<=?"));
      values.push(value);
    }
  }
  const offset = Math.max(0,Math.min(1000000,Math.floor(Number(query.get("offset")) || 0)));
  const rows = (await db.prepare(`SELECT * FROM ${table} ${where.length ? "WHERE "+where.join(" AND ") : ""}
    ORDER BY ${time} DESC,id DESC LIMIT 51 OFFSET ?`).bind(...values,offset).all()).results;
  return { results:rows.slice(0,50), more:rows.length > 50 };
}

export async function updateActivity(env: Env, page: string, input: Record<string,unknown>) {
  const db = env.ACTIVITY_DB;
  if (!db) throw new Error("activity_unavailable");
  if (page === "rules") {
    const {id,risk,strategy,enabled,threshold,window_ms,dimension="ip_path",path=""} = input;
    if ((dimension !== "ip_path" && dimension !== "ip") || typeof path !== "string" ||
        (path && !/^\/api\/[a-z0-9:/_-]{1,80}$/.test(path))) return false;
    if (typeof id !== "string" || typeof risk !== "string" || typeof strategy !== "string" || !["low","medium","high"].includes(String(risk)) ||
        !["record","limit","reject"].includes(String(strategy)) || typeof enabled !== "boolean" ||
        !Number.isSafeInteger(threshold) || Number(threshold)<1 || Number(threshold)>1000000 ||
        !Number.isSafeInteger(window_ms) || Number(window_ms)<1000 || Number(window_ms)>86400000 ||
        (strategy !== "record" && !["register","frequency","login_failure","brute_force"].includes(id))) return false;
    return !!(await db.prepare(`UPDATE security_rules_mb SET enabled=?,risk=?,strategy=?,threshold=?,window_ms=?,dimension=?,parameters=?,updated_at=?
      WHERE id=?`).bind(Number(enabled),risk,strategy,threshold,window_ms,dimension,JSON.stringify(path ? {path} : {}),Date.now(),id).run()).meta?.changes;
  }
  if (!Number.isSafeInteger(input.id) || typeof input.state !== "string" || !["reviewed","dismissed","ban"].includes(String(input.state))) return false;
  if (input.state === "ban") {
    const device = await db.prepare("SELECT device FROM security_events_mb WHERE id=?").bind(input.id).first<string>("device");
    if (!device) return false;
    if (!(await changeManagedDeviceBans(env,[device],"ban")).changedDeviceCount) return false;
  }
  return !!(await db.prepare("UPDATE security_events_mb SET state=? WHERE id=?")
    .bind(input.state,input.id).run()).meta?.changes;
}
