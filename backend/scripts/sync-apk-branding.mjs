import { readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

const backendDirectory = fileURLToPath(new URL("../", import.meta.url));
const brandingPath = resolve(backendDirectory, "../android/branding.properties");
const generatedPath = resolve(backendDirectory, "server/shared/apk-branding.ts");
const branding = readFileSync(brandingPath, "utf8");
const filename = branding.match(/^releaseApkName=(.+)$/m)?.[1]?.trim();
if (!filename || !/^[a-zA-Z0-9][a-zA-Z0-9._-]*\.apk$/.test(filename)) {
  throw new Error("android_branding_release_apk_name_invalid");
}

const source = `// Generated from android/branding.properties by scripts/sync-apk-branding.mjs.\nexport const APK_FILENAME = ${JSON.stringify(filename)};\n`;
writeFileSync(generatedPath, source);
