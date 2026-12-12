import { fileURLToPath, pathToFileURL } from "node:url";
import { resolve } from "node:path";
import { readFile } from "node:fs/promises";
import { build } from "esbuild";
import "./sync-apk-branding.mjs";

const backendDirectory = fileURLToPath(new URL("../", import.meta.url));

export const adminUiBundleText = {
  name: "admin-ui-bundle-text",
  setup(build) {
    build.onLoad({ filter: /admin-ui\.bundle\.client\.js$/ }, async ({ path }) => ({
      contents: await readFile(path, "utf8"),
      loader: "text",
    }));
  },
};

export async function buildAdminUi() {
  await build({
    absWorkingDir: backendDirectory,
    entryPoints: ["admin-ui/app/main.client.js"],
    bundle: true,
    format: "esm",
    platform: "browser",
    target: "es2022",
    supported: { "inline-script": false },
    outfile: ".wrangler/admin-ui.bundle.client.js",
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  await buildAdminUi();
}
