import { ADMIN_MANAGED_APKS_PATH, ADMIN_API_PREFIX } from "../../../contracts/admin-api.ts";
import { ADMIN_API_BASE, adminJsonRequest } from "../../core/network/admin-api.client.js";
import { hasAdminSession } from "../../core/session/admin-session.client.js";

const apiBase = ADMIN_API_BASE + ADMIN_MANAGED_APKS_PATH.slice(ADMIN_API_PREFIX.length);
const get = (id) => document.getElementById(id);
const view = { active: false, inventory: null, storage: null, loading: null, loadError: "", operation: null, feedback: null };
let publication;

export function initializeManagedApkManagement(callbacks) {
  publication = callbacks;
  const input = get("managedApkFileInput");
  const dropZone = get("managedApkDropZone");
  if (!input || !dropZone) return;
  get("chooseManagedApk").addEventListener("click", () => { if (canUpload()) input.click(); });
  input.addEventListener("change", () => {
    const file = input.files?.[0];
    input.value = "";
    if (file && canUpload()) void uploadApk(file);
  });
  dropZone.addEventListener("dragover", (event) => {
    event.preventDefault();
    if (event.dataTransfer) event.dataTransfer.dropEffect = canUpload() ? "copy" : "none";
    dropZone.classList.toggle("drag-over", canUpload());
  });
  dropZone.addEventListener("dragleave", () => dropZone.classList.remove("drag-over"));
  dropZone.addEventListener("drop", (event) => {
    event.preventDefault();
    dropZone.classList.remove("drag-over");
    const file = event.dataTransfer?.files[0];
    if (file && canUpload()) void uploadApk(file);
  });
  get("refreshManagedApks").addEventListener("click", () => { void refreshManagedApks(); });
  get("cancelManagedApkUpload").addEventListener("click", () => {
    view.operation?.controller.abort();
    renderProgress();
  });
  renderInventory();
}

export function setManagedApkPanelActive(active) {
  if (view.active === active) return;
  view.active = active;
  if (active) void refreshManagedApks();
  else stopInventoryRequest();
}

export function resetManagedApks() {
  stopInventoryRequest();
  view.operation?.controller.abort();
  Object.assign(view, { active: false, inventory: null, storage: null, loadError: "", operation: null, feedback: null });
  get("managedApkDetails")?.close();
  renderInventory();
}

function stopInventoryRequest() {
  view.loading?.controller.abort();
  view.loading = null;
}

export function refreshManagedApks() {
  if (!view.active || !hasAdminSession() || view.operation) return Promise.resolve(false);
  if (view.loading) return view.loading.promise;
  const request = { controller: new AbortController(), promise: null };
  view.loading = request;
  renderInventory();
  request.promise = loadInventory(request);
  return request.promise;
}

async function loadInventory(request) {
  try {
    const data = await api("", { signal: request.controller.signal });
    if (view.loading !== request) return false;
    if (data.publication) publication.onPublication(data.publication);
    view.storage = data.storage;
    if (data.storage?.status === "unavailable") {
      view.loadError = errorMessage(data.storage.message || "apk_storage_unavailable");
      return false;
    }
    view.inventory = data;
    view.loadError = "";
    return true;
  } catch (error) {
    if (view.loading !== request) return false;
    view.loadError = errorMessage(error.code || error.message);
    return false;
  } finally {
    if (view.loading === request) {
      view.loading = null;
      renderInventory();
    }
  }
}

function canUpload() {
  return view.active && hasAdminSession() && view.storage?.status === "connected" &&
    !view.loadError && !view.loading && !view.operation && view.storage.uploadAvailable;
}

function renderInventory() {
  const rows = get("managedApkRows");
  const dropZone = get("managedApkDropZone");
  if (!rows || !dropZone) return;
  const storage = view.storage;
  const files = view.inventory?.files || [];
  const stale = Boolean(view.loadError && view.inventory?.storage?.status === "connected");
  const backend = { r2: "Cloudflare R2", filesystem: "Linux 文件系统" }[storage?.backend];
  const statuses = { connected: "已连接", unconfigured: "未配置", unavailable: "不可用" };
  setText("managedStorageBackend", backend || "—");
  setText("managedStorageStatus", view.loadError ? "读取失败" : statuses[storage?.status] || (view.loading ? "读取中…" : "尚未读取"));
  const counts = view.loadError ? null : storage;
  setText("managedStorageCount", counts?.fileCount == null ? "—" : String(counts.fileCount));
  setText("managedStorageUsage", formatBytes(counts?.usedBytes));
  get("managedStorageDisk").hidden = storage?.backend !== "filesystem";
  setText("managedStorageAvailable", formatBytes(counts?.availableBytes));
  let storageMessage = storage?.message ? errorMessage(storage.message) : "";
  if (view.loadError) storageMessage = view.loadError + (stale ? " 当前列表为上次读取结果，可能已过期。" : "");
  setText("managedStorageMessage", storageMessage);
  get("managedStorageMessage").classList.toggle("error", Boolean(view.loadError || storage?.status === "unconfigured"));
  const uploadEnabled = Boolean(canUpload());
  dropZone.setAttribute("aria-disabled", String(!uploadEnabled));
  if (!uploadEnabled) dropZone.classList.remove("drag-over");
  get("managedApkFileInput").disabled = !uploadEnabled;
  get("chooseManagedApk").disabled = !uploadEnabled;
  get("refreshManagedApks").disabled = Boolean(view.operation || view.loading);
  get("refreshManagedApks").textContent = view.loading ? "读取中…" : "重新加载";

  const empty = get("managedApkEmpty");
  empty.hidden = Boolean(files.length);
  empty.textContent = view.loadError ? "暂时无法读取安装包。"
    : view.loading && !view.inventory ? "正在读取安装包…"
      : storage?.status === "connected" ? "暂无托管安装包。"
        : storage ? "存储未连接。" : "尚未读取安装包。";
  rows.closest(".managed-apk-table-wrap").hidden = !files.length;
  rows.replaceChildren(...files.map(renderFileRow));
  renderProgress();
  setText("managedApkOperationStatus", view.feedback?.message || "");
  get("managedApkOperationStatus").classList.toggle("error", Boolean(view.feedback?.error));
}

function renderFileRow(file) {
  const verified = file.validationStatus === "verified";
  const failed = file.validationStatus === "failed";
  const row = document.createElement("tr");
  const validation = cell();
  validation.append(badge(verified ? "已校验" : failed ? "校验失败" : "待校验", verified ? "verified" : failed ? "invalid" : ""));
  if (failed) {
    const reason = document.createElement("small");
    reason.textContent = errorMessage(file.validationMessage);
    validation.append(reason);
  }
  const release = cell();
  release.append(badge(file.isCurrent ? "当前发布" : "未发布", file.isCurrent ? "current" : ""));
  const actions = cell();
  actions.className = "managed-apk-actions";
  actions.append(button("详情", () => openDetails(file)));
  if (file.downloadUrl) {
    const download = document.createElement("a");
    download.className = "managed-apk-download";
    download.href = file.downloadUrl;
    download.target = "_blank";
    download.rel = "noopener noreferrer";
    download.textContent = "下载";
    actions.append(download);
  }
  const blocked = Boolean(view.loading || view.operation || view.loadError || view.storage?.status !== "connected");
  const op = view.operation?.version === file.versionName ? view.operation.kind : "";
  if (!verified) actions.append(button(op === "verify" ? "校验中…" : "校验", () => operate("verify", file),
    blocked || view.storage?.validationAvailable === false));
  actions.append(button(op === "publish" ? "发布中…" : "发布", () => operate("publish", file),
    blocked || file.isCurrent || !verified || !file.downloadUrl || !view.storage?.publishAvailable));
  actions.append(button(op === "delete" ? "删除中…" : "删除", () => operate("delete", file), blocked || file.isCurrent, "danger"));
  row.append(cell(file.versionName), cell(formatBytes(file.size)), cell(formatDate(file.uploadedAt)), validation, release, actions);
  return row;
}

function openDetails(file) {
  const fields = get("managedApkDetailsFields");
  fields.replaceChildren();
  setText("managedApkDetailsTitle", "安装包 " + file.versionName);
  setText("managedApkDetailsStatus", "");
  const values = {
    "版本代码（versionCode）": file.versionCode || "",
    "包名": file.packageName,
    "SHA-256": file.sha256,
    "签名证书指纹": file.signatureSha256,
  };
  for (const [label, value] of Object.entries(values)) {
    const group = document.createElement("div");
    const term = document.createElement("dt");
    term.textContent = label;
    const detail = document.createElement("dd");
    const text = document.createElement("span");
    text.textContent = value || "—";
    detail.append(text);
    if (value) {
      detail.append(button("复制", async () => {
        try {
          await navigator.clipboard.writeText(String(value));
          setText("managedApkDetailsStatus", "已复制" + label);
        } catch {
          const range = document.createRange();
          range.selectNodeContents(text);
          window.getSelection().removeAllRanges();
          window.getSelection().addRange(range);
          setText("managedApkDetailsStatus", "请手动复制选中的内容");
        }
      }));
    }
    group.append(term, detail);
    fields.append(group);
  }
  get("managedApkDetails").showModal();
}

function startOperation(kind, properties = {}) {
  const operation = { kind, controller: new AbortController(), ...properties };
  view.operation = operation;
  view.feedback = null;
  renderInventory();
  return operation;
}

async function endOperation(operation, message, error, refresh) {
  if (view.operation !== operation) return;
  view.operation = null;
  view.feedback = { message, error };
  renderInventory();
  if (refresh) await refreshManagedApks();
}

async function uploadApk(file) {
  if (!/\.apk$/i.test(file.name)) {
    view.feedback = { message: "请选择 APK 文件。", error: true };
    renderInventory();
    return;
  }
  const operation = startOperation("upload", { file, bytes: 0, phase: "正在创建上传会话…" });
  const { signal } = operation.controller;
  let uploadSession;
  try {
    const started = await post("/uploads", { size: file.size }, signal);
    uploadSession = started.uploadSession;
    const partSize = Number(started.partSize);
    if (!uploadSession || !Number.isSafeInteger(partSize) || partSize < 1) throw new Error("上传会话响应无效");
    const parts = [];
    operation.phase = "正在上传";
    renderProgress();
    for (let offset = 0, number = 1; offset < file.size; offset += partSize, number += 1) {
      const part = file.slice(offset, Math.min(file.size, offset + partSize));
      const result = await api("/uploads/parts/" + number, {
        method: "PUT",
        headers: { "content-type": "application/octet-stream", "x-apk-upload-session": uploadSession },
        body: part,
        signal,
        onUploadProgress: (loaded) => {
          operation.bytes = offset + Math.min(loaded, part.size);
          if (view.operation === operation) renderProgress();
        },
      });
      parts.push({ partNumber: result.partNumber, etag: result.etag });
      operation.bytes = offset + part.size;
      renderProgress();
    }
    operation.phase = "正在完成上传…";
    renderProgress();
    await post("/uploads/complete", { uploadSession, parts }, signal);
    operation.phase = "正在校验 APK…";
    renderProgress();
    const result = await runValidation("/uploads/validate", { uploadSession }, signal);
    uploadSession = "";
    await endOperation(operation, result.alreadyExists ? "相同 APK 已在列表中。" : "上传完成，APK 已通过校验，可在列表中发布。", false, true);
  } catch (error) {
    if (view.operation !== operation) return;
    if (uploadSession && hasAdminSession()) {
      await api("/uploads", { method: "DELETE", body: JSON.stringify({ uploadSession }), signal: AbortSignal.timeout(4000) }).catch(() => {});
    }
    await endOperation(operation, signal.aborted ? "上传已取消。" : "上传失败：" + errorMessage(error.code || error.message), !signal.aborted, false);
  }
}

async function operate(kind, file) {
  if (!view.active || !hasAdminSession() || view.loading || view.operation || view.loadError) return;
  const version = file.versionName;
  const rollback = kind === "publish" && publication.isRollback(version);
  if (kind === "publish" && !window.confirm(rollback
    ? "将客户端版本从 " + publication.currentVersion() + " 回退到 " + version + "？"
    : "发布版本 " + version + "？客户端将收到新的版本和分发地址。")) return;
  if (kind === "delete" && !window.confirm("确定删除历史安装包 " + version + "？")) return;

  const operation = startOperation(kind, { version });
  const { signal } = operation.controller;
  const url = "/versions/" + encodeURIComponent(version);
  try {
    if (kind === "publish") {
      const result = await post(url + "/publish", { rollbackConfirmed: rollback, expectedCurrentVersion: publication.currentVersion() }, signal);
      if (result.publication) publication.onPublication(result.publication);
      await endOperation(operation, "版本 " + version + " 已发布。", false, true);
    } else if (kind === "delete") {
      await api(url, { method: "DELETE", signal });
      await endOperation(operation, "已删除版本 " + version + "。", false, true);
    } else {
      await runValidation(url + "/validate", {}, signal);
      await endOperation(operation, "版本 " + version + " 已通过校验。", false, true);
    }
  } catch (error) {
    await endOperation(operation, errorMessage(error.code || error.message), true, true);
  }
}

async function runValidation(url, payload, signal) {
  let result;
  do {
    result = await post(url, payload, signal);
  } while (result.pending === true);
  return result;
}

function renderProgress() {
  const progress = get("managedApkUploadProgress");
  if (!progress) return;
  const upload = view.operation?.kind === "upload" ? view.operation : null;
  progress.closest("[data-managed-apk-progress]").hidden = !upload;
  if (!upload) return;
  const percent = upload.file.size > 0 ? Math.floor(upload.bytes * 100 / upload.file.size) : 0;
  progress.value = percent;
  setText("managedApkUploadName", upload.file.name);
  setText("managedApkUploadBytes", formatBytes(upload.bytes) + " / " + formatBytes(upload.file.size) + " · " + percent + "%");
  setText("managedApkUploadStage", upload.controller.signal.aborted ? "正在取消…" : upload.phase);
  get("cancelManagedApkUpload").disabled = upload.controller.signal.aborted;
}

function button(label, action, disabled = false, style = "secondary") {
  const node = document.createElement("button");
  node.type = "button";
  node.className = style;
  node.textContent = label;
  node.disabled = disabled;
  node.addEventListener("click", action);
  return node;
}
function cell(value = "") {
  const node = document.createElement("td");
  node.textContent = value;
  return node;
}
function badge(value, kind) {
  const node = document.createElement("span");
  node.className = "managed-apk-badge " + kind;
  node.textContent = value;
  return node;
}
function setText(id, message) { get(id).textContent = message; }
function api(path, options) { return adminJsonRequest(apiBase + path, options); }
function post(path, body, signal) { return api(path, { method: "POST", body: JSON.stringify(body), signal }); }

function formatBytes(bytes) {
  if (!Number.isFinite(bytes) || bytes < 0) return "—";
  if (bytes < 1024) return bytes + " B";
  const units = ["KiB", "MiB", "GiB", "TiB"];
  const exponent = Math.min(units.length, Math.floor(Math.log(bytes) / Math.log(1024)));
  const amount = bytes / 1024 ** exponent;
  return amount.toFixed(amount >= 100 ? 0 : 1) + " " + units[exponent - 1];
}
function formatDate(value) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "—" : new Intl.DateTimeFormat("zh-CN", { dateStyle: "medium", timeStyle: "short" }).format(date);
}

function errorMessage(code) {
  const messages = {
    apk_storage_not_configured: "托管存储未配置。",
    apk_storage_unavailable: "暂时无法读取托管存储，请重新加载。",
    apk_storage_read_only: "当前 Linux 存储为只读，暂时无法上传。",
    apk_staging_binding_not_configured: "未配置 R2 暂存存储，暂时无法上传。",
    apk_staging_storage_unavailable: "暂时无法连接 R2 暂存存储，暂时无法上传。",
    apk_upload_not_configured: "上传暂不可用，请检查暂存存储配置。",
    apk_signing_certificate_not_configured: "部署环境未配置有效的 APK 签名证书指纹。",
    apk_storage_space_insufficient: "可用存储空间不足。",
    apk_upload_size_invalid: "APK 文件大小超出允许范围。",
    apk_file_size_invalid: "APK 文件大小无效。",
    apk_package_name_mismatch: "APK 包名与当前应用不一致。",
    apk_version_path_mismatch: "APK 内部版本与存储路径不一致。",
    apk_version_name_invalid: "APK 版本名须符合三段式数字 SemVer。",
    apk_version_code_invalid: "APK 版本代码无效。",
    apk_signing_certificate_mismatch: "APK 签名证书与部署配置不匹配。",
    apk_signature_invalid: "APK 签名验证失败。",
    apk_signature_scheme_unsupported: "APK 必须带有受支持的 v2 或 v3 签名。",
    apk_signature_rotation_unsupported: "当前按单一证书指纹校验，无法接受使用签名轮换的 APK。",
    apk_signature_stripped: "APK 声明的签名方案缺失。",
    apk_version_content_conflict: "该版本已存在不同内容。",
    apk_version_already_exists: "该版本路径已存在。",
    apk_current_release_cannot_be_deleted: "当前发布版本不能删除。",
    apk_not_found: "托管安装包不存在。",
    apk_object_changed: "存储对象已变化，请重新校验。",
    version_rollback_confirmation_required: "回退版本需要再次确认。",
    app_update_publish_conflict: "当前发布已变化，请重新加载并确认发布。",
    app_update_operation_in_progress: "另一个版本操作正在进行，请稍后重试。",
    managed_storage_not_configured: "托管存储未配置。",
    managed_public_url_not_configured: "存储公开下载域名未配置，暂时无法发布。",
    apk_upload_incomplete: "上传未完整完成。",
    apk_upload_session_expired: "上传会话已过期，请重新选择文件。",
    apk_checksum_mismatch: "文件与附带的 SHA-256 摘要不一致。",
    apk_validation_required: "需要校验当前 APK 对象。",
    apk_validation_failed: "APK 校验失败。",
    apk_validation_platform_unavailable: "当前 Worker 无法完成校验，请稍后重试。",
    apk_validation_worker_limit: "APK 结构超出 Worker 校验限制，请使用 Linux 文件系统校验。",
  };
  return messages[code] || (String(code).startsWith("apk_") ? "安装包处理失败（" + code + "）" : code) || "托管安装包操作失败。";
}
