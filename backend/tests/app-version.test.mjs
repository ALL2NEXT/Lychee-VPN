import assert from "node:assert/strict";
import test from "node:test";
import {
  appVersionParts,
  isAppVersionAtLeast,
  normalizeMinimumAppVersion,
} from "../server/shared/app-version.ts";

test("normalizes dotted numeric versions", () => {
  assert.equal(normalizeMinimumAppVersion("v1.2.0"), "1.2.0");
  assert.equal(normalizeMinimumAppVersion("1.0.0"), "1.0.0");
});

test("compares version segments numerically", () => {
  assert.equal(isAppVersionAtLeast("2.0.0", "1.99.99"), true);
  assert.equal(isAppVersionAtLeast("1.10.0", "1.2.0"), true);
  assert.equal(isAppVersionAtLeast("1.2.100", "1.2.99"), true);
  assert.equal(isAppVersionAtLeast("1.2.9", "1.2.10"), false);
});

test("compares numeric components without losing precision", () => {
  assert.equal(isAppVersionAtLeast("1.2.9007199254740993", "1.2.9007199254740992"), true);
  assert.deepEqual(appVersionParts("1.2.0"), [1n, 2n, 0n]);
});

test("rejects SemVer pre-release suffixes in version comparisons", () => {
  assert.equal(isAppVersionAtLeast("2.0.0-rc.1", "2.0.0"), false);
});
