import { cpSync, mkdirSync } from "node:fs";
import { build } from "esbuild";
import { adminUiBundleText, buildAdminUi } from "./build-admin-ui.mjs";
import { pathToFileURL } from "node:url";

export async function buildLinux(outputDirectory = "dist/linux") {
  await buildAdminUi();
  await build({
    entryPoints: ["server/entry/linux/server.ts"],
    bundle: true,
    platform: "node",
    format: "esm",
    target: "node22",
    banner: { js: 'import { createRequire } from "node:module"; const require = createRequire(import.meta.url);' },
    loader: {
      ".html": "text",
      ".css": "text",
    },
    plugins: [adminUiBundleText],
    outfile: `${outputDirectory}/server.mjs`,
  });

  const migrationsOutput = `${outputDirectory}/migrations`;
  mkdirSync(migrationsOutput, { recursive: true });
  for (const database of ["subscriptions", "activity"]) {
    cpSync(`migrations/${database}`, `${migrationsOutput}/${database}`, { recursive: true });
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  await buildLinux();
  console.info("Linux backend bundle and migrations written to dist/linux");
}
