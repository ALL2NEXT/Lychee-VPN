import assert from "node:assert/strict";
import { test } from "node:test";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { DatabaseSync } from "node:sqlite";
import { createLinuxStorage, openSqliteDatabase, applySqliteMigrations } from "../server/entry/linux/storage.ts";
import { observeRequest } from "../server/middleware/observe-request.ts";
import { handleActivity } from "../server/modules/activity/routes.ts";
import { pruneActivity } from "../server/modules/activity/index.ts";
import { json } from "../server/infrastructure/http/responses.ts";

function workspace(t) {
  const dir = mkdtempSync(join(tmpdir(),"lychee-activity-"));
  t.after(()=>rmSync(dir,{recursive:true,force:true}));
  return dir;
}

test("activity detects pre-auth requests, aggregates, reviews and enforces configured limits", async t=>{
  const dir = mkdtempSync(join(tmpdir(),"lychee-security-"));
  const env = await createLinuxStorage(dir,"migrations");
  t.after(()=>{ env.close(); rmSync(dir,{recursive:true,force:true}); });
  const db = env.ACTIVITY_DB.database;
  const ip = "::ffff:192.0.2.1";
  const send = (path,status=401,error="invalid_access_token") =>
    observeRequest(new Request("https://test"+path,{headers:{"CF-Connecting-IP":ip}}),env,async()=>json({error},status));
  const admin = async (path,body) => (await handleActivity(path.split("?")[0],
    new Request("https://test"+path,body?{method:"PUT",body:JSON.stringify(body)}:{}),env)).json();
  const now = Math.floor(Date.now()/60000)*60000+2000;
  t.mock.method(Date,"now",()=>now);
  await send("/api/transport");
  await send("/api/client?secret=do-not-store");
  await send("/api/client");
  await send("/api/account/register",409,"email_already_bound");
  await send("/api/client",500,"internal_error");
  const events = await admin("/api/incidents?ip=192.0.2.1");
  assert.deepEqual(events.results.map(e=>[e.kind,e.hits]),[["token",2],["malformed",1]]);
  assert.equal(events.results[0].uid,null);
  assert.equal((await admin("/api/incidents",{id:events.results[0].id,state:"reviewed"})).ok,true);
  assert.equal((await admin("/api/incidents?state=reviewed")).results.length,1);
  const audit = await admin("/api/activity?result=failure");
  assert.equal(audit.results.length,4);
  assert.ok(!JSON.stringify(audit).includes("do-not-store"));
  assert.equal(env.USERS_DB.database.prepare("SELECT COUNT(*) n FROM ip_addresses_mb").get().n,0);
  const rule = {id:"frequency",threshold:1,window_ms:15000,strategy:"limit",risk:"high",enabled:true};
  assert.equal((await admin("/api/rules",rule)).ok,true);
  assert.equal((await send("/api/app/update",200,"")).status,200);
  assert.equal((await send("/api/app/update",200,"")).status,429);
  await admin("/api/rules",{...rule,strategy:"reject"});
  assert.equal((await send("/api/app/update",200,"")).status,403);
  await admin("/api/rules",{...rule,enabled:false});
  assert.equal((await send("/api/app/update",200,"")).status,200);
  for (let i=0;i<12;i++) await send("/api/account/login",401,"invalid_login_credentials");
  assert.equal((await admin("/api/incidents?kind=brute_force")).results.length,1);
  db.exec("UPDATE activity_events_mb SET occurred_at=0");
  await pruneActivity(env);
  assert.equal((await admin("/api/activity")).results.length,0);
  assert.ok((await admin("/api/incidents")).results.length);
});

test("v45 cutover preserves totals, normalizes aliases, verifies archives and repeats", t=>{
  const dir = workspace(t);
  const users = new DatabaseSync(join(dir,"users.sqlite"));
  users.exec(readFileSync("tests/support/users-v45.sql","utf8"));
  users.exec(`INSERT INTO users_mb(uid,nickname,email,created_at) VALUES('alice','Alice','a@example.test','2026-01-01');
    INSERT INTO user_devices_mb(device_id,first_seen_at,last_seen_at) VALUES('dev','2026-01-01','2026-02-01'),('offline','2026-01-01','2026-02-01');
    INSERT INTO device_account_links_mb VALUES(1,1,1,'alice','2026-01-01','2026-02-01'),(2,2,1,'alice','2026-01-01','2026-02-01');
    INSERT INTO account_device_ip_stats_mb VALUES('alice','dev','::ffff:192.0.2.1',3,2,1,'2026-01-01','2026-01-02'),
      ('alice','dev','192.0.2.1',5,1,2,'2026-01-03','2026-02-01');
    UPDATE registration_settings SET registration_enabled=0;
    UPDATE device_login_policy_mb SET vip_max_devices=8;`);
  users.close();
  const subs = openSqliteDatabase(join(dir,"subscriptions.sqlite"));
  applySqliteMigrations(subs.database,"migrations/subscriptions");
  subs.close();
  const logs = new DatabaseSync(join(dir,"logs.sqlite"));
  logs.exec("CREATE TABLE system_logs_mb(id INTEGER PRIMARY KEY,message TEXT); INSERT INTO system_logs_mb VALUES(1,'legacy')");
  logs.close();
  const backup=join(dir,"backup");
  function run(mode) {
    return spawnSync(process.execPath,["scripts/storage/migrate.mjs","--linux-data",dir,"--backup-dir",backup,mode],{encoding:"utf8",windowsHide:true});
  }
  const rehearsal = run("--dry-run");
  assert.equal(rehearsal.status,0,rehearsal.stderr);
  const modified = new DatabaseSync(join(dir,"logs.sqlite"));
  modified.exec("UPDATE system_logs_mb SET message='modified'");
  assert.match(run("--apply").stderr,/snapshot_mismatch/);
  assert.equal(modified.prepare("SELECT message FROM system_logs_mb").get().message,"modified");
  modified.exec("UPDATE system_logs_mb SET message='legacy'");
  modified.close();
  for (const mode of ["--apply","--apply","--verify"]) {
    const result=run(mode);
    assert.equal(result.status,0,result.stderr);
    assert.equal(JSON.parse(result.stdout).unlocated,1);
  }
  const after = new DatabaseSync(join(dir,"users.sqlite"));
  const row=after.prepare("SELECT * FROM account_device_ip_relations_mb").get();
  assert.deepEqual([row.request_count,row.login_count,row.subscription_count],[8,3,3]);
  assert.deepEqual([row.first_seen_at,row.last_seen_at],[Date.parse("2026-01-01"),Date.parse("2026-02-01")]);
  assert.equal(after.prepare("SELECT ip FROM ip_addresses_mb").get().ip,"192.0.2.1");
  assert.equal(after.prepare("SELECT vip_max_devices FROM app_settings_mb WHERE registration_enabled=0").get().vip_max_devices,8);
  after.close();
  const original = new DatabaseSync(join(backup,"logs.sqlite"),{readOnly:true});
  assert.equal(original.prepare("SELECT message FROM system_logs_mb").get().message,"legacy");
  original.close();
});
