import { cpSync, mkdirSync } from "node:fs";
import { build } from "esbuild";
import { buildAdminUi } from "./build-admin-ui.mjs";

const outputDirectory = "dist/linux";

await buildAdminUi();
await build({
  entryPoints: ["server/entry/linux/server.ts"],
  bundle: true,
  platform: "node",
  format: "esm",
  target: "node22",
  loader: {
    ".html": "text",
    ".css": "text",
    ".js": "text",
  },
  outfile: `${outputDirectory}/server.mjs`,
});

const migrationsOutput = `${outputDirectory}/migrations/subscriptions`;
mkdirSync(migrationsOutput, { recursive: true });
cpSync("migrations/subscriptions", migrationsOutput, { recursive: true });
console.info(`Linux backend bundle and migrations written to ${outputDirectory}`);
