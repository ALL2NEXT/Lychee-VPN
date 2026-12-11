import { ADMIN_API_PREFIX, ADMIN_MANAGED_APKS_PATH } from "../../../contracts/admin-api.ts";
import { adminApiUrl, headers } from "../../core/network/admin-api.client.js";

const API_PATH = ADMIN_MANAGED_APKS_PATH.slice(ADMIN_API_PREFIX.length);
const semverPattern = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
let uploadController = null;
let uploadSession = "";

export function initializeManagedApkManagement() {
  const input = document.getElementById("managedApkFileInput");
  const dropZone = document.getElementById("managedApkDropZone");
  if (!input || !dropZone) return;
  input.addEventListener("change", function() {
    const file = input.files && input.files[0];
    input.value = "";
    if (file) void uploadApk(file);
  });
  dropZone.addEventListener("click", function(event) {
    if (event.target.closest("button")) return;
    input.click();
  });
  dropZone.addEventListener("keydown", function(event) {
    if (event.key !== "Enter" && event.key !== " ") return;
    event.preventDefault();
    input.click();
  });
  dropZone.addEventListener("dragover", function(event) { event.preventDefault(); dropZone.classList.add("drag-over"); });
  ["dragleave", "drop"].forEach(function(type) {
    dropZone.addEventListener(type, function(event) {
      event.preventDefault();
      dropZone.classList.remove("drag-over");
      if (type === "drop") {
        const file = event.dataTransfer && event.dataTransfer.files && event.dataTransfer.files[0];
        if (file) void uploadApk(file);
      }
    });
  });
  document.getElementById("refreshManagedApks")?.addEventListener("click", function() { void refreshManagedApks(); });
  document.getElementById("cancelManagedApkUpload")?.addEventListener("click", cancelUpload);
  void refreshManagedApks();
}

export async function refreshManagedApks() {
  const rows = document.getElementById("managedApkRows");
  if (!rows) return;
  setText("managedApkOperationStatus", "正在读取托管安装包…");
  try {
    const response = await fetch(apiUrl(), { headers: headers(), cache: "no-store" });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || "apk_management_failed");
    renderInventory(data);
    setText("managedApkOperationStatus", "");
  } catch (error) {
    rows.replaceChildren(messageRow("无法读取托管安装包：" + errorMessage(error.message)));
    setText("managedApkOperationStatus", errorMessage(error.message));
    markError("managedApkOperationStatus");
  }
}

function renderInventory(data) {
  const storage = data.storage || {};
  setText("managedStorageBackend", storage.backend === "r2" ? "Cloudflare R2" : storage.backend === "filesystem" ? "Linux 文件系统" : "未知");
  const statuses = { connected: "已连接", unconfigured: "未配置", unavailable: "不可用" };
  setText("managedStorageStatus", statuses[storage.status] || storage.status || "未知");
  setText("managedStorageCount", Number.isFinite(storage.fileCount) ? String(storage.fileCount) : "—");
  setText("managedStorageUsage", formatBytes(storage.usedBytes));
  setText("managedStorageMessage", storage.message ? errorMessage(storage.message) : "");
  const message = document.getElementById("managedStorageMessage");
  if (message) message.classList.toggle("error", storage.status !== "connected");
  const migration = document.getElementById("managedMigrationNotice");
  if (migration) {
    const states = {
      managed_migration_pending: "此版本沿用迁移前的分发地址。上传并校验托管安装包后，选择版本发布即可切换。",
      remote_source_conflict: "迁移发现多个不同的远程源地址。请在远程资源面板确认并保存有效来源，原始配置已保留供恢复。",
    };
    migration.textContent = states[data.migrationStatus] || "";
    migration.hidden = !migration.textContent;
  }
  const rows = document.getElementById("managedApkRows");
  rows.replaceChildren();
  const files = Array.isArray(data.files) ? data.files : [];
  if (!files.length) rows.append(messageRow(storage.status === "connected" ? "尚无托管安装包。" : "存储未连接，无法列出文件。"));
  files.forEach(function(file) { rows.append(renderFileRow(file)); });
}

function renderFileRow(file) {
  const row = document.createElement("tr");
  const version = document.createElement("td");
  const versionText = document.createElement("strong");
  versionText.textContent = file.versionName || "版本未知";
  version.append(versionText);
  if (file.isCurrent) version.append(makeBadge("当前发布", "current"));
  const size = document.createElement("td");
  size.textContent = formatBytes(file.size);
  const updated = document.createElement("td");
  updated.textContent = formatDate(file.uploadedAt);
  const hash = document.createElement("td");
  hash.className = "managed-apk-hash";
  hash.textContent = file.sha256 || "—";
  hash.title = file.sha256 || "";
  const validation = document.createElement("td");
  validation.append(makeBadge(file.validationStatus === "verified" ? "已校验" : "未通过校验", file.validationStatus === "verified" ? "verified" : "invalid"));
  if (file.validationStatus !== "verified") {
    const reason = document.createElement("small");
    reason.textContent = errorMessage(file.validationMessage || "apk_validation_failed");
    validation.append(reason);
  } else {
    const identity = document.createElement("small");
    identity.textContent = (file.packageName || "") + " · versionCode " + (file.versionCode || "?");
    validation.append(identity);
  }
  const actions = document.createElement("td");
  actions.className = "managed-apk-actions";
  if (file.downloadUrl) {
    const download = document.createElement("a");
    download.href = file.downloadUrl;
    download.target = "_blank";
    download.rel = "noopener noreferrer";
    download.textContent = "下载";
    actions.append(download);
  }
  const publish = document.createElement("button");
  publish.type = "button";
  publish.className = "secondary";
  publish.textContent = file.isCurrent ? "已发布" : "发布";
  publish.disabled = file.validationStatus !== "verified" || file.isCurrent || !file.downloadUrl;
  publish.addEventListener("click", function() { void publishFile(file); });
  actions.append(publish);
  const remove = document.createElement("button");
  remove.type = "button";
  remove.className = "secondary danger-text";
  remove.textContent = "删除";
  remove.disabled = Boolean(file.isCurrent);
  remove.addEventListener("click", function() { void deleteFile(file); });
  actions.append(remove);
  row.append(version, size, updated, hash, validation, actions);
  return row;
}

async function uploadApk(file) {
  if (uploadController) return;
  if (!/\.apk$/i.test(file.name)) return report("请选择 APK 文件。", true);
  const progressPanel = document.querySelector("[data-managed-apk-progress]");
  const progress = document.getElementById("managedApkUploadProgress");
  const controller = new AbortController();
  uploadController = controller;
  setHidden(progressPanel, false);
  setText("managedApkUploadName", file.name);
  setProgress(progress, 0);
  report("正在创建分片上传…");
  try {
    const started = await api("/uploads", { method: "POST", body: JSON.stringify({ size: file.size }), signal: controller.signal });
    uploadSession = started.uploadSession;
    const partSize = Number(started.partSize);
    if (!Number.isSafeInteger(partSize) || partSize < 1 || !uploadSession) throw new Error("apk_upload_response_invalid");
    const parts = [];
    const total = Math.ceil(file.size / partSize);
    for (let index = 0; index < total; index += 1) {
      if (controller.signal.aborted) throw new DOMException("Upload cancelled", "AbortError");
      const body = file.slice(index * partSize, Math.min(file.size, (index + 1) * partSize));
      const result = await api("/uploads/parts/" + (index + 1), {
        method: "PUT", body, signal: controller.signal,
        headers: { "content-type": "application/octet-stream", "x-apk-upload-session": uploadSession },
      });
      parts.push({ partNumber: result.partNumber, etag: result.etag });
      setProgress(progress, Math.round(((index + 1) / total) * 88));
    }
    report("分片已上传，正在校验 APK 结构和签名…");
    const completed = await api("/uploads/complete", {
      method: "POST", body: JSON.stringify({ uploadSession, parts }), signal: controller.signal,
    });
    uploadSession = "";
    setProgress(progress, 100);
    report(completed.alreadyExists ? "相同版本和内容已存在，未覆盖历史文件。" : "APK 已上传并通过校验；尚未发布。", false);
    await refreshManagedApks();
  } catch (error) {
    if (uploadSession) await abortSession(uploadSession);
    uploadSession = "";
    if (error.name !== "AbortError") report(errorMessage(error.message), true);
    else report("上传已取消。", false);
    await refreshManagedApks();
  } finally {
    uploadController = null;
    setTimeout(function() { if (!uploadController) setHidden(progressPanel, true); }, 1500);
  }
}

async function cancelUpload() {
  if (!uploadController) return;
  const controller = uploadController;
  controller.abort();
  if (uploadSession) {
    const session = uploadSession;
    uploadSession = "";
    await abortSession(session);
  }
}

async function abortSession(session) {
  try { await api("/uploads", { method: "DELETE", body: JSON.stringify({ uploadSession: session }) }); } catch (_) {}
}

async function publishFile(file) {
  const current = document.getElementById("currentAppVersion")?.textContent || "";
  const rollback = semverPattern.test(current) && compareVersions(file.versionName, current) < 0;
  const message = rollback
    ? "要将客户端更新版本从 " + current + " 回退到 " + file.versionName + " 吗？"
    : "发布版本 " + file.versionName + "？客户端将立即收到该版本和下载地址。";
  if (!window.confirm(message)) return;
  try {
    await api("/versions/" + encodeURIComponent(file.versionName) + "/publish", {
      method: "POST", body: JSON.stringify({ rollbackConfirmed: rollback }),
    });
    report("版本 " + file.versionName + " 已发布。", false);
    window.dispatchEvent(new CustomEvent("lychee:managed-apk-published"));
    await refreshManagedApks();
  } catch (error) { report(errorMessage(error.message), true); }
}

async function deleteFile(file) {
  if (!window.confirm("删除历史托管安装包 " + file.versionName + "？此操作无法撤销。")) return;
  try {
    await api("/versions/" + encodeURIComponent(file.versionName), { method: "DELETE" });
    report("已删除版本 " + file.versionName + "。", false);
    await refreshManagedApks();
  } catch (error) { report(errorMessage(error.message), true); }
}

async function api(path = "", options = {}) {
  const response = await fetch(apiUrl(path), {
    ...options,
    headers: { ...headers(), ...(options.headers || {}) },
    cache: "no-store",
  });
  const data = options.method === "PUT" ? await response.json() : await response.json();
  if (!response.ok) throw new Error(data.error || "apk_management_failed");
  return data;
}

function apiUrl(path = "") { return adminApiUrl(API_PATH + path); }
function report(message, error) {
  const status = document.getElementById("managedApkOperationStatus");
  if (!status) return;
  status.textContent = message;
  status.classList.toggle("error", Boolean(error));
}
function markError(id) { document.getElementById(id)?.classList.add("error"); }
function setText(id, text) { const element = document.getElementById(id); if (element) element.textContent = text; }
function setHidden(element, hidden) { if (element) element.hidden = hidden; }
function setProgress(element, value) { if (element) element.value = value; setText("managedApkUploadPercent", value + "%"); }
function messageRow(message) { const row = document.createElement("tr"); const cell = document.createElement("td"); cell.colSpan = 6; cell.textContent = message; row.append(cell); return row; }
function makeBadge(text, kind) { const badge = document.createElement("span"); badge.className = "managed-apk-badge " + kind; badge.textContent = text; return badge; }
function formatBytes(value) {
  if (!Number.isFinite(Number(value)) || Number(value) < 0) return "—";
  const bytes = Number(value);
  if (bytes < 1024) return bytes + " B";
  const units = ["KB", "MB", "GB", "TB"];
  let size = bytes / 1024;
  let unit = units[0];
  for (let index = 1; size >= 1024 && index < units.length; index += 1) { size /= 1024; unit = units[index]; }
  return size.toFixed(size >= 100 ? 0 : 1) + " " + unit;
}
function formatDate(value) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "未知" : new Intl.DateTimeFormat("zh-CN", { dateStyle: "medium", timeStyle: "short" }).format(date);
}
function compareVersions(left, right) {
  const a = left.split(".").map(BigInt); const b = right.split(".").map(BigInt);
  for (let index = 0; index < 3; index += 1) if (a[index] !== b[index]) return a[index] > b[index] ? 1 : -1;
  return 0;
}
function errorMessage(code) {
  const messages = {
    apk_storage_not_configured: "托管存储未配置。", apk_storage_unavailable: "托管存储不可用。",
    apk_upload_not_configured: "上传暂不可用，请检查存储暂存配置。", apk_signing_certificate_not_configured: "部署环境未配置 APK 签名证书指纹。",
    apk_storage_space_insufficient: "可用存储空间不足。", apk_upload_size_invalid: "APK 文件大小超出允许范围。",
    apk_file_size_invalid: "APK 文件大小无效。", apk_package_name_mismatch: "APK 包名与当前应用不一致。",
    apk_version_path_mismatch: "APK 内部版本与版本化存储路径不一致。", apk_version_name_invalid: "APK 版本名不符合三段式数字 SemVer。",
    apk_version_code_invalid: "APK versionCode 无效。", apk_signing_certificate_mismatch: "APK 签名证书与部署配置不匹配。",
    apk_signature_invalid: "APK 签名验证失败。", apk_signature_scheme_unsupported: "APK 必须带有受支持的 v2 或 v3 签名。",
    apk_version_content_conflict: "该版本已存在不同内容，历史安装包不会被覆盖。", apk_version_already_exists: "该版本路径已存在。",
    apk_current_release_cannot_be_deleted: "当前发布版本不能删除。", apk_not_found: "托管安装包不存在。",
    version_rollback_confirmation_required: "回退版本需要再次确认。", app_update_publish_conflict: "版本配置已被其他操作修改，请刷新后重试。",
    app_update_operation_in_progress: "另一个托管操作正在进行，请稍后重试。", managed_storage_not_configured: "托管存储或公开下载地址未配置。",
    managed_public_url_not_configured: "托管存储公开下载域名未配置。", apk_upload_incomplete: "上传未完整完成。",
    apk_upload_session_expired: "上传会话已过期，请重新选择文件。", apk_checksum_missing: "缺少 SHA-256 校验文件。",
    apk_checksum_mismatch: "SHA-256 校验不匹配。", apk_validation_failed: "APK 校验失败。",
  };
  return messages[code] || code || "托管安装包操作失败。";
}
