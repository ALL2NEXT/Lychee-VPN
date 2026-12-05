import assert from "node:assert/strict";
import test from "node:test";
import {
  appVersionParts,
  isAppVersionAtLeast,
  normalizeMinimumAppVersion,
} from "../server/shared/app-version.ts";

test("normalizes semantic and legacy numeric versions", () => {
  assert.equal(normalizeMinimumAppVersion("26.12.0"), "26.12.0");
  assert.equal(normalizeMinimumAppVersion("v26.12.0"), "26.12.0");
  assert.equal(normalizeMinimumAppVersion("1.0.0"), "1.0.0");
});

test("compares SemVer after historical CalVer during migration", () => {
  assert.equal(isAppVersionAtLeast("1.0.0", "26.12.0"), true);
  assert.equal(isAppVersionAtLeast("1.0.0", "26.12.999999"), true);
  assert.equal(isAppVersionAtLeast("26.12.0", "1.0.0"), false);
  assert.equal(isAppVersionAtLeast("1.0.1", "1.0.0"), true);
  assert.equal(isAppVersionAtLeast("27.1.0", "26.12.99"), true);
  assert.equal(isAppVersionAtLeast("27.10.0", "27.2.0"), true);
  assert.equal(isAppVersionAtLeast("26.12.10", "26.12.9"), true);
  assert.equal(isAppVersionAtLeast("26.12.100", "26.12.99"), true);
  assert.equal(isAppVersionAtLeast("26.12.9", "26.12.10"), false);
});

test("compares numeric components without losing precision", () => {
  assert.equal(isAppVersionAtLeast("26.12.9007199254740993", "26.12.9007199254740992"), true);
  assert.deepEqual(appVersionParts("26.12.0"), [26n, 12n, 0n]);
});

test("rejects SemVer pre-release suffixes in version comparisons", () => {
  assert.equal(isAppVersionAtLeast("27.0.0-rc.1", "27.0.0"), false);
});
