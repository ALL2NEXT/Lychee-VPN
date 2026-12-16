import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import ts from "typescript";
import { checkArchitecture } from "../scripts/architecture/check.mjs";

function fixture(t, files) {
  const directory = mkdtempSync(join(tmpdir(), "backend-architecture-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const compilerOptions = {
    module: "ESNext",
    moduleResolution: "Bundler",
    paths: { "#server/*": ["./server/*"] },
  };
  for (const [name, contents] of Object.entries({
    "tsconfig.json": JSON.stringify({ compilerOptions }),
    ...files,
  })) {
    const filename = join(directory, name);
    mkdirSync(dirname(filename), { recursive: true });
    writeFileSync(filename, contents);
  }
  return directory;
}

test("architecture allows named public interfaces and the admin asset integration", (t) => {
  const directory = fixture(t, {
    "serverless.js": 'export { default } from "./server/entry/worker/index.ts";',
    "server/entry/worker/index.ts": 'export { renderAdminPage as default } from "../../app/admin-ui.ts";',
    "server/app/admin-ui.ts": 'export { render as renderAdminPage } from "../../admin-ui/app/render.ts";',
    "server/app/router.ts": 'import { handle } from "../modules/account/routes.ts";',
    "server/modules/account/routes.ts": 'export { handle } from "./account.routes.ts";',
    "server/modules/account/account.routes.ts": 'export function handle(path: string) { return /^\\d+$/.exec(path); }',
    "server/modules/account/index.ts": 'export type { Account } from "./account.types.ts";',
    "server/modules/account/account.types.ts": 'export type Account = { uid: string };',
    "server/modules/account/policy.ts": 'export function canAccess() { return true; }',
    "server/modules/subscription/access.domain.ts": `
      import type { Account } from "../account/index.ts";
      import { canAccess } from "../account/policy.ts";
    `,
    "admin-ui/app/render.ts": 'import script from "../../.wrangler/admin-ui.bundle.client.js"; export const render = () => script;',
  });
  assert.deepEqual(checkArchitecture(directory), []);
});

test("architecture reports forbidden edges, storage in routes and cycles", (t) => {
  const directory = fixture(t, {
    "server/shared/value.ts": 'import "../infrastructure/storage/db.ts";',
    "server/infrastructure/storage/db.ts": "export const db = {};",
    "server/modules/account/index.ts": `
      export * from "./account.repository.ts";
      export type { UserRow } from "./account.repository.ts";
      export { permit } from "../security/index.ts";
    `,
    "server/modules/account/account.repository.ts": `
      export type UserRow = { id: number };
      import "./account.service.ts";
      import type { DatabaseSync } from "node:sqlite";
    `,
    "server/modules/account/account.service.ts": "export function save(request: Request) {}",
    "server/modules/account/account.routes.ts": `
      import { db } from "../../infrastructure/storage/db.ts";
      export function run(env: unknown) {
        const { USERS_DB: connection, ACTIVITY_DB } = env;
        connection["prepare"]("SELECT 1");
      }
    `,
    "server/modules/security/index.ts": `
      import "../account/index.ts";
      import("../account/account.repository.ts");
      export function permit() {}
    `,
    "server/modules/security/security.domain.ts": `
      import "node:sqlite";
      import "../../infrastructure/storage/db.ts";
      type Database = D1Database;
      type Legacy = KVNamespace;
    `,
    "admin-ui/app/main.client.js": 'export { db } from "#server/infrastructure/storage/db.ts";',
    "admin-ui/core/session/legacy.client.js": "let token;",
    "contracts/path.ts": 'import("../server/shared/value.ts"); const target = "./other.ts"; import(target);',
  });
  const violations = checkArchitecture(directory);
  const rules = new Set(violations.map(({ rule }) => rule));
  for (const rule of [
    "application-boundary", "application-http", "browser-module", "computed-import",
    "domain-purity", "file-cycle", "layer-direction", "legacy-storage", "module-cycle", "platform-boundary",
    "private-module", "public-storage-type", "public-wildcard", "repository-direction",
    "route-sql", "route-storage",
  ]) {
    assert.ok(rules.has(rule), "Missing rule: " + rule);
  }
  assert.ok(violations.some(({ rule, detail }) => rule === "route-storage" && detail === "USERS_DB"));
  assert.ok(violations.some(({ rule, detail }) => rule === "route-storage" && detail === "ACTIVITY_DB"));
  assert.ok(violations.some(({ rule, detail }) => rule === "platform-boundary" && detail === "DatabaseSync"));
  assert.ok(violations.some(({ rule, from, detail }) =>
    rule === "application-boundary" && from === "admin-ui/app/main.client.js" &&
    detail === "server/infrastructure/storage/db.ts"
  ));
});

test("Worker configurations use the same three databases", () => {
  const configs = ["wrangler.jsonc", "wrangler.tiered.jsonc"].map((name) => {
    const source = readFileSync(new URL(`../${name}`, import.meta.url), "utf8");
    const { config, error } = ts.parseConfigFileTextToJson(name, source);
    assert.equal(error, undefined);
    assert.equal(Object.hasOwn(config, "kv_namespaces"), false);
    assert.deepEqual(config.d1_databases.map(({ binding }) => binding), ["USERS_DB", "SUBSCRIPTIONS_DB", "ACTIVITY_DB"]);
    return config;
  });
  assert.deepEqual(configs[0], configs[1]);
});
