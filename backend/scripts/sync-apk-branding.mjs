import { readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

const backendDirectory = fileURLToPath(new URL("../", import.meta.url));
const brandingPath = resolve(backendDirectory, "../android/branding.properties");
const gradlePath = resolve(backendDirectory, "../android/app/build.gradle.kts");
const generatedPath = resolve(backendDirectory, "server/shared/apk-branding.ts");
const branding = readFileSync(brandingPath, "utf8");
const gradle = readFileSync(gradlePath, "utf8");
const filename = branding.match(/^releaseApkName=(.+)$/m)?.[1]?.trim();
const packageName = gradle.match(/^\s*applicationId\s*=\s*"([A-Za-z][A-Za-z0-9_.]+)"/m)?.[1]?.trim();
if (!filename || !/^[a-zA-Z0-9][a-zA-Z0-9._-]*\.apk$/.test(filename)) {
  throw new Error("android_branding_release_apk_name_invalid");
}
if (!packageName || !/^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+$/.test(packageName)) {
  throw new Error("android_application_id_invalid");
}

const source = `// Generated from android/branding.properties and android/app/build.gradle.kts by scripts/sync-apk-branding.mjs.\nexport const APK_FILENAME = ${JSON.stringify(filename)};\nexport const APK_PACKAGE_NAME = ${JSON.stringify(packageName)};\n`;
writeFileSync(generatedPath, source);
