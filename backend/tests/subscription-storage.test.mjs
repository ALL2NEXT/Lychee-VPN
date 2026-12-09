import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { applySqliteMigrations, openSqliteDatabase } from "../server/entry/linux/storage.ts";
import { prepareSubscriptionBody } from "../server/modules/subscription/domain/subscription-body.ts";
import { normalizeSubscriptionGroups } from "../server/modules/subscription/domain/subscription-normalization.ts";
import { readSubscriptionContent } from "../server/modules/subscription/repository/subscription-body.repository.ts";
import { readSubscriptionCatalog, saveSubscriptionCatalog } from "../server/modules/subscription/repository/subscription.repository.ts";
import { saveAdminSubscriptions } from "../server/modules/subscription/application/subscription-admin.service.ts";
import { readClientSubscriptionCatalog } from "../server/modules/subscription/application/subscription-client.service.ts";
import { readExternalSubscription, readExternalSubscriptionTraffic } from "../server/modules/subscription/application/subscription.service.ts";

const migrations = fileURLToPath(new URL("../migrations/subscriptions/", import.meta.url));
const auth = { identityType: "human", vipExpiresAt: null, appVersion: "2.0.0" };
const firstUri = "vless://id@old.example:443";
const secondUri = "vless://id@new.example:443";
const sourceGroup = (subscription) => normalizeSubscriptionGroups({
  subscriptionGroups: [{ id: "group", subscriptions: [{ id: "1", ...subscription }] }],
});

test("UTF-8 subscription chunks and version advance in the same transaction", async (t) => {
  const SUBSCRIPTIONS_DB = openSqliteDatabase(":memory:");
  t.after(() => SUBSCRIPTIONS_DB.close());
  const sqlite = SUBSCRIPTIONS_DB.database;
  const env = { SUBSCRIPTIONS_DB };
  applySqliteMigrations(sqlite, migrations);
  const partSize = 1024 * 1024;
  const content = "A".repeat(partSize - 1) + "\u{1F642}" + "B".repeat(partSize - 3);
  const groups = sourceGroup({ content });
  const [source] = groups[0].subscriptions;
  await saveAdminSubscriptions(env, groups);
  assert.deepEqual(sqlite.prepare(`SELECT length(CAST(content AS BLOB)) AS size FROM subscription_body_parts
    ORDER BY part_index`).all().map((row) => row.size), [partSize - 1, partSize, 1]);
  assert.equal(await readSubscriptionContent(env, source), content);
  assert.equal((await readSubscriptionCatalog(env)).versions.get("1"), 1);
  assert.equal((await readSubscriptionCatalog(env)).groups[0].subscriptions[0].content, "");
  assert.equal((await readSubscriptionCatalog(env, { includeContent: true })).groups[0].subscriptions[0].content, content);
  await assert.rejects(prepareSubscriptionBody(content + "x"), /managed_subscription_too_large/);

  sqlite.exec(`CREATE TRIGGER test_reject_part BEFORE INSERT ON subscription_body_parts
    BEGIN SELECT RAISE(ABORT, 'injected_chunk_failure'); END;`);
  const next = sourceGroup({ content: secondUri });
  await assert.rejects(saveAdminSubscriptions(env, next), /injected_chunk_failure/);
  assert.equal(await readSubscriptionContent(env, source), content);
  assert.equal((await readSubscriptionCatalog(env)).versions.get("1"), 1);
  sqlite.exec("DROP TRIGGER test_reject_part");

  const stale = await readSubscriptionCatalog(env);
  await saveAdminSubscriptions(env, next);
  await assert.rejects(saveSubscriptionCatalog(env, stale, {
    groups: sourceGroup({ content: firstUri }), localBodies: new Map([["1", await prepareSubscriptionBody(firstUri)]]),
  }), /subscription_state_conflict/);
  assert.equal(await readSubscriptionContent(env, source), secondUri);
  assert.equal((await readSubscriptionCatalog(env)).versions.get("1"), 2);
  assert.equal(sqlite.prepare("SELECT COUNT(*) AS count FROM subscription_body_parts").get().count, 1);
  sqlite.prepare("UPDATE subscription_body_parts SET content = 'corrupt'").run();
  await assert.rejects(readSubscriptionContent(env, source), /subscription_content_integrity_error/);
});

test("SQLite connections share the upstream refresh lease, versions and disabled snapshots", async (t) => {
  const directory = mkdtempSync(join(tmpdir(), "lychee-subscription-storage-"));
  const first = openSqliteDatabase(join(directory, "subscriptions.sqlite"));
  const second = openSqliteDatabase(join(directory, "subscriptions.sqlite"));
  t.after(() => { second.close(); first.close(); rmSync(directory, { recursive: true, force: true }); });
  applySqliteMigrations(first.database, migrations);
  const env = { SUBSCRIPTIONS_DB: first };
  const other = { SUBSCRIPTIONS_DB: second };
  const sourceUrl = "https://old.example/sub";
  const groups = sourceGroup({ url: sourceUrl, updateEnabled: true, cacheMinutes: 30 });
  const [source] = groups[0].subscriptions;
  let count = 0;
  let content = firstUri;
  let fail = false;
  t.mock.method(globalThis, "fetch", async () => {
    count++;
    await setTimeout(30);
    return fail ? new Response(null, { status: 503 }) : new Response(content, {
      headers: { "subscription-userinfo": "upload=42; download=50; total=1000" },
    });
  });
  await saveAdminSubscriptions(env, groups);
  assert.equal(count, 1);
  assert.equal(await readExternalSubscription(other, source), firstUri);
  const metadataOnlyDb = {
    prepare(sql) {
      assert.doesNotMatch(sql, /subscription_body_parts/);
      return first.prepare(sql);
    },
  };
  assert.equal((await readExternalSubscriptionTraffic({ SUBSCRIPTIONS_DB: metadataOnlyDb }, source)).uploadBytes, 42);
  assert.equal(count, 1);
  const readVersion = async () => (await readClientSubscriptionCatalog(env, auth)).subscriptionVersions["1"];
  assert.equal(await readVersion(), 1);

  const expire = () => first.database.prepare("UPDATE subscription_runtime_cache SET content_cached_at = 1, traffic_fetched_at = 1").run();
  expire();
  content = secondUri;
  const [bodyA, bodyB] = await Promise.all([
    readExternalSubscription(env, source),
    readExternalSubscription(other, source),
  ]);
  assert.deepEqual([bodyA, bodyB], [secondUri, secondUri]);
  assert.equal(count, 2);
  assert.equal(await readVersion(), 2);
  expire();
  await Promise.all([readClientSubscriptionCatalog(env, auth), readClientSubscriptionCatalog(other, auth)]);
  assert.equal(count, 3);
  assert.equal(await readVersion(), 2);
  assert.equal(await readVersion(), 2);
  assert.equal(count, 3);

  expire();
  content = firstUri;
  const background = [];
  const immediate = await readClientSubscriptionCatalog(env, auth, { waitUntil: (task) => background.push(task) });
  assert.equal(immediate.subscriptionVersions["1"], 2);
  await Promise.all(background);
  assert.equal(await readVersion(), 3);
  assert.equal(count, 4);
  expire();
  fail = true;
  assert.equal(await readExternalSubscription(env, source), firstUri);
  assert.equal((await readSubscriptionCatalog(env)).versions.get("1"), 3);
  const afterFailure = count;
  const disabled = sourceGroup({ url: sourceUrl, updateEnabled: false, cacheMinutes: 30 });
  await saveAdminSubscriptions(env, disabled);
  assert.equal(await readExternalSubscription(env, disabled[0].subscriptions[0]), firstUri);
  assert.equal(await readVersion(), 4);
  assert.equal(count, afterFailure);

  fail = false;
  content = secondUri;
  const replacement = sourceGroup({ url: "https://new.example/sub", updateEnabled: false });
  await saveAdminSubscriptions(env, replacement);
  await assert.rejects(readSubscriptionContent(other, source), /subscription_content_unavailable/);
  assert.equal(await readExternalSubscription(env, replacement[0].subscriptions[0]), secondUri);
  assert.equal(await readVersion(), 5);
});
