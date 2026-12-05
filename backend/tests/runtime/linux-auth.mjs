import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { mkdtemp, rm } from "node:fs/promises";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import { join, relative, resolve, sep } from "node:path";
import { setTimeout } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { createLinuxStorage } from "../../server/entry/linux/storage.ts";
import { businessData, seedVersion31 } from "../helpers/auth-migration.mjs";
import { adminPath, client, enroll, refresh, testKey, testPassword } from "../helpers/auth.mjs";

test("Linux HTTP 入口升级已有 SQLite 库，并执行设备会话与原子轮换", async (t) => {
  const base = resolve(tmpdir());
  const dataDirectory = await mkdtemp(join(base, "lychee-sqlite-auth-"));
  const migrations = fileURLToPath(new URL("../../migrations/subscriptions/", import.meta.url));
  const bundle = fileURLToPath(new URL("../../dist/linux/server.mjs", import.meta.url));
  let child;
  t.after(async () => {
    if (child && child.exitCode === null && child.signalCode === null) {
      const exited = once(child, "exit");
      child.kill();
      await exited;
    }
    const local = relative(base, dataDirectory);
    assert.ok(local.startsWith("lychee-sqlite-auth-") && !local.includes(sep));
    await rm(dataDirectory, { recursive: true, force: true });
  });

  const originalStorage = createLinuxStorage(dataDirectory, migrations);
  const identity = await seedVersion31(originalStorage.USERS_DB);
  const snapshot = await businessData(originalStorage.USERS_DB);
  originalStorage.close();

  const socket = createServer().listen(0, "127.0.0.1");
  await once(socket, "listening");
  const port = socket.address().port;
  await new Promise((resolveClose) => socket.close(resolveClose));
  const adminToken = randomBytes(32).toString("base64url");
  child = spawn(process.execPath, [bundle], {
    env: {
      ...process.env, HOST: "127.0.0.1", PORT: String(port), LINUX_DATA_DIR: dataDirectory, LINUX_MIGRATIONS_DIR: migrations,
      ADMIN_PATH: "local-admin", ADMIN_TOKEN: adminToken, CLIENT_TRANSPORT_PRIVATE_KEY: "",
    },
    stdio: "ignore",
    windowsHide: true,
  });
  const origin = "http://127.0.0.1:" + port;
  const call = client(fetch, { origin, adminToken });
  let health;
  for (let attempt = 0; attempt < 100; attempt++) {
    if (child.exitCode !== null) throw new Error("Linux backend exited before health check");
    health = await call("/health").catch(() => null);
    if (health?.response.ok) break;
    await setTimeout(25);
  }
  assert.equal(health?.data.database.schemaVersion, 32);
  const migratedStorage = createLinuxStorage(dataDirectory, migrations);
  try {
    assert.deepEqual(await businessData(migratedStorage.USERS_DB), snapshot);
  } finally {
    migratedStorage.close();
  }

  await call("/api/client?deviceId=" + identity.deviceId, { status: 401 });
  const key = await testKey();
  const old = (await enroll(call, "login", { ...identity, password: testPassword }, key)).session;
  assert.equal(old.account.traffic.total.totalBytes, 1040);
  await call("/api/client", { session: old, status: 200 });
  const replacement = { ...(await refresh(call, old)).data, key };
  await call("/api/client", { session: old, status: 401 });
  await call("/api/client", { session: replacement, status: 200 });
  await refresh(call, old, 401);
  await call("/api/client", { session: replacement, status: 401 });
  const audit = await call(`${adminPath}/users/${identity.uid}/auth`, { admin: true, status: 200 });
  assert.ok(audit.data.events.some((event) => event.event === "refresh_reuse"));
});
