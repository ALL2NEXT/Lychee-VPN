import type { SubscriptionAccountStatus } from "../../account/index.ts";
import { cleanText } from "../../../shared/values.ts";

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

export function normalizeFindingCodes(rawCodes: unknown[]) {
  const codes = Array.from(new Set(rawCodes.map((value) => cleanText(value).slice(0, 200))));
  const invalidCode = codes.find((code) => {
    if (SECURITY_FINDING_CODES.has(code)) return false;
    if (!code.startsWith("blacklisted_package:")) return true;
    const packageName = code.slice("blacklisted_package:".length);
    return !/^[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+$/.test(packageName);
  });
  return codes.length === 0 || invalidCode ? null : codes;
}

export function clientAccessError(deviceBanned: boolean, accountStatus?: SubscriptionAccountStatus) {
  if (deviceBanned) return "device_banned";
  if (!accountStatus) return "account_access_denied";
  return accountStatus === "banned" ? "account_banned" : null;
}
