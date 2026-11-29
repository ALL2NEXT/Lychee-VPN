import type { Env } from "../../infrastructure/runtime/env.ts";
import { readJsonObject } from "../../infrastructure/http/request.ts";
import { normalizeAccountId } from "../account/account.domain.ts";
import { json } from "../../infrastructure/http/responses.ts";
import { resolveDeviceIdentity } from "../account/device/device.repository.ts";
import { usersDb } from "../../infrastructure/storage/user-schema.ts";
import { cleanText } from "../../shared/values.ts";
import { beijingTimestamp } from "../../shared/time.ts";

const SECURITY_FINDING_CODES = new Set([
  "capture_detection_unavailable",
  "http_proxy_configured",
  "http_proxy_pac_configured",
  "cleartext_traffic_blocked",
  "http_proxy_route_blocked",
  "https_downgrade_blocked",
  "tls_validation_failed",
  "root_capabilities",
  "root_framework_artifact",
  "root_magisk_service",
  "root_mount",
  "root_mounts_unavailable",
  "root_selinux_context",
  "root_status_unavailable",
  "root_su_binary",
  "root_uid",
  "xposed_artifact",
  "xposed_class",
  "xposed_classloader",
  "xposed_classloader_unavailable",
  "xposed_hook_callbacks",
  "xposed_maps_unavailable",
  "xposed_method_cache",
  "xposed_stack",
  "lsposed_artifact",
  "lsposed_class",
  "lsposed_classloader",
  "lsposed_classloader_unavailable",
  "lsposed_maps_unavailable",
  "lsposed_stack",
  "art_method_native",
  "frida_dbus",
  "frida_fds_unavailable",
  "frida_maps",
  "frida_thread",
  "frida_listener",
  "frida_named_pipe",
  "frida_server_artifact",
  "frida_threads_unavailable",
  "instrumentation_thread_tracer",
  "instrumentation_tracer",
  "native_code_modified",
  "native_code_writable",
  "process_maps_unavailable",
  "tracer_status_unavailable",
  "lspatch_apk_asset",
  "lspatch_class",
  "lspatch_component",
  "lspatch_detection_unavailable",
  "lspatch_metadata",
  "lspatch_native",
  "lspatch_private_files",
  "npatch_apk_asset",
  "npatch_class",
  "npatch_component",
  "npatch_detection_unavailable",
  "npatch_metadata",
  "npatch_native",
  "npatch_private_files",
  "signature_unavailable",
  "signature_mismatch",
  "screenshot_protection_unavailable",
  "adb_enabled",
  "developer_options_enabled",
  "screenshot_capture",
  "native_library_unavailable",
  "native_scan_error",
]);

export async function handleSecurityReport(request: Request, env: Env) {
  const body = await readJsonObject(request);
  const deviceId = normalizeAccountId(body && body.deviceId);
  const rawCodes = body && body.codes;
  if (!deviceId || !Array.isArray(rawCodes) || rawCodes.length < 1 || rawCodes.length > 20) {
    return json({ ok: false, error: "invalid_security_report" }, 400);
  }

  const codes = Array.from(new Set(rawCodes.map((value) => cleanText(value).slice(0, 200))));
  const invalidCode = codes.find((code) => {
    if (SECURITY_FINDING_CODES.has(code)) return false;
    if (!code.startsWith("blacklisted_package:")) return true;
    const packageName = code.slice("blacklisted_package:".length);
    return !/^[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+$/.test(packageName);
  });
  if (codes.length === 0 || invalidCode) {
    return json({ ok: false, error: "invalid_security_finding_code" }, 400);
  }

  const identity = await resolveDeviceIdentity(env, deviceId);
  if (!identity) return json({ ok: false, error: "device_not_registered" }, 404);

  const reportedAt = beijingTimestamp();
  const db = usersDb(env);
  await db.batch([
    db.prepare("UPDATE users_mb SET identity_type = 'bot' WHERE id = ?")
      .bind(identity.userId),
    ...codes.map((code) => db.prepare(
      `INSERT INTO client_security_reports_mb (
             device_id, finding_code, first_reported_at, last_reported_at, report_count, status
           ) VALUES (?, ?, ?, ?, 1, 'pending')
           ON CONFLICT(device_id, finding_code) DO UPDATE SET
             last_reported_at = excluded.last_reported_at,
             report_count = MIN(client_security_reports_mb.report_count + 1, 1000000000),
             status = CASE
               WHEN client_security_reports_mb.status = 'banned' THEN 'banned'
               ELSE 'pending'
             END,
             reviewed_at = CASE
               WHEN client_security_reports_mb.status = 'banned'
                 THEN client_security_reports_mb.reviewed_at
               ELSE NULL
             END`,
    ).bind(deviceId, code, reportedAt, reportedAt)),
  ]);
  return json({ ok: true, acceptedCount: codes.length, identityType: "bot" });
}
