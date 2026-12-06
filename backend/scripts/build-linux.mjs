import { cpSync, mkdirSync } from "node:fs";
import { build } from "esbuild";
import { buildAdminUi } from "./build-admin-ui.mjs";
import { pathToFileURL } from "node:url";

export async function buildLinux(outputDirectory = "dist/linux") {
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
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  await buildLinux();
  console.info("Linux backend bundle and migrations written to dist/linux");
}
