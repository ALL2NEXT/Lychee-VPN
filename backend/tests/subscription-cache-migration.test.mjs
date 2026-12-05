import assert from "node:assert/strict";
import test from "node:test";
import {
  readSubscriptionCache,
  subscriptionCacheKey,
} from "../server/modules/subscription/repository/subscription-content-cache.repository.ts";
import { readSubscriptionContent } from "../server/modules/subscription/repository/subscription.repository.ts";

test("订阅缓存从旧 KV 键迁移到 Lychee 键并保留迁移源", async () => {
  const source = { id: "source-1", url: "https://feed.example/subscription" };
  const oldKey = "chimera:subscription-cache:v1:source-1";
  const storage = new Map([[oldKey, JSON.stringify({
    url: source.url,
    content: "vless://node@example.com:443#节点",
    cachedAt: 1_800_000_000_000,
    trafficFetched: false,
    traffic: null,
  })]]);
  const env = { CONFIG: {
    get: async (key) => storage.get(key) ?? null,
    put: async (key, value) => storage.set(key, value),
    delete: async (key) => storage.delete(key),
  } };

  const migrated = await readSubscriptionCache(env, source);
  assert.equal(subscriptionCacheKey(source), "lychee:subscription-cache:v1:source-1");
  assert.equal(migrated.content, "vless://node@example.com:443#节点");
  assert.equal(migrated.contentCachedAt, 1_800_000_000_000);
  assert.equal(storage.get(subscriptionCacheKey(source)), migrated.content);
  assert.equal(storage.has(oldKey), true);
});

test("订阅缓存迁移写入失败时保留旧值，后续读取可以重试", async () => {
  const source = { id: "source-2", url: "https://feed.example/other" };
  const oldKey = "chimera:subscription-cache:v1:source-2";
  const oldValue = JSON.stringify({
    url: source.url,
    content: "vless://other@example.com:443#节点",
    cachedAt: 1_800_000_000_000,
  });
  const storage = new Map([[oldKey, oldValue]]);
  let failMigration = true;
  const env = { CONFIG: {
    get: async (key) => storage.get(key) ?? null,
    put: async (key, value) => {
      if (failMigration && key.startsWith("lychee:")) throw new Error("temporary KV failure");
      storage.set(key, value);
    },
    delete: async (key) => storage.delete(key),
  } };

  await assert.rejects(readSubscriptionCache(env, source), /temporary KV failure/);
  assert.equal(storage.get(oldKey), oldValue);
  failMigration = false;
  const retried = await readSubscriptionCache(env, source);
  assert.equal(retried.content, "vless://other@example.com:443#节点");
  assert.equal(storage.get(subscriptionCacheKey(source)), retried.content);
});

test("D1 中引用的旧订阅正文键迁移后更新引用并保留旧对象", async () => {
  const oldKey = "chimera:subscription-content:v1:managed-source:old-hash";
  const content = "vless://managed@example.com:443#节点";
  const storage = new Map([[oldKey, content]]);
  const updatedReferences = [];
  const database = {
    prepare: (query) => ({
      bind: (...values) => ({
        run: async () => {
          updatedReferences.push({ query, values });
          return { success: true };
        },
      }),
    }),
  };
  const env = {
    CONFIG: {
      get: async (key) => storage.get(key) ?? null,
      put: async (key, value) => storage.set(key, value),
    },
    SUBSCRIPTIONS_DB: database,
  };

  const migrated = await readSubscriptionContent(env, {
    id: "managed-source",
    sourceType: "content",
    content: "",
    contentKey: oldKey,
  });
  assert.equal(migrated, content);
  assert.equal(storage.has(oldKey), true);
  const newKey = updatedReferences[0].values[0];
  assert.match(newKey, /^lychee:subscription-content:v1:managed-source:/);
  assert.equal(storage.get(newKey), content);
  assert.equal(updatedReferences[0].values[1], "managed-source");
  assert.equal(updatedReferences[0].values[2], oldKey);
});
