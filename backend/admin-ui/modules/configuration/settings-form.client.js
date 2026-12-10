import { setValue, value } from "../../shared/util/dom.client.js";
import { show } from "../../shared/components/status.client.js";

const aboutFields = ["websiteUrl", "feedbackEmail", "feedbackUrl", "githubUrl", "telegramUrl"];
const updateFields = ["latestAppVersion", "downloadMode", "directUrl", "cdnSourceUrl", "r2BaseUrl", "localFileBaseUrl"];
const semverPattern = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;

export function fillAboutSettings(settings) {
  aboutFields.forEach(function(field) { setValue(field, settings[field]); });
}

export function fillAppUpdateSettings(settings) {
  updateFields.forEach(function(field) { setValue(field, settings[field]); });
  setValue("r2ObjectPath", settings.r2ObjectPath);
  setValue("localFilePath", settings.localFilePath);
  setValue("appDownloadUrlPreview", settings.appDownloadUrl);
  updateModeFields();
  updateSavedSourcePreview(settings);
  setPreviewStatus(settings);
  setPreviewActions(Boolean(settings.appDownloadUrl));
}

export function readAboutSettings() {
  return Object.fromEntries(aboutFields.map(function(field) { return [field, value(field)]; }));
}

export function readAppUpdateSettings() {
  return Object.fromEntries(updateFields.map(function(field) { return [field, value(field)]; }));
}

export function validateAppUpdateSettings(settings) {
  const version = String(settings.latestAppVersion || "").trim();
  if (version && !semverPattern.test(version)) return "invalid_latest_app_version";
  if (!new Set(["direct_url", "cdn_proxy_url", "r2", "local_file"]).has(settings.downloadMode)) {
    return "invalid_download_mode";
  }
  if (!version) return "";

  const required = {
    direct_url: settings.directUrl,
    cdn_proxy_url: settings.cdnSourceUrl,
    r2: settings.r2BaseUrl,
    local_file: settings.localFileBaseUrl,
  }[settings.downloadMode];
  if (!String(required || "").trim()) return "incomplete_app_update_config";

  if (settings.downloadMode === "direct_url" && !validHttpUrl(settings.directUrl, false)) {
    return "invalid_app_download_url";
  }
  if (settings.downloadMode === "cdn_proxy_url" && !validHttpUrl(settings.cdnSourceUrl, false)) {
    return "invalid_cdn_source_url";
  }
  if (settings.downloadMode === "r2") {
    if (!validHttpUrl(settings.r2BaseUrl, true) || /(^|\.)r2\.dev$/i.test(new URL(settings.r2BaseUrl).hostname)) {
      return "invalid_r2_base_url";
    }
  }
  if (settings.downloadMode === "local_file" && !validHttpUrl(settings.localFileBaseUrl, true)) {
    return "invalid_local_file_base_url";
  }
  return "";
}

export function initializeAppUpdateSettings() {
  const mode = document.getElementById("downloadMode");
  if (mode) mode.addEventListener("change", updateModeFields);
  ["input", "change"].forEach(function(type) {
    document.addEventListener(type, function(event) {
      if (!event.target.closest || !event.target.closest('[data-panel="update-management"]')) return;
      clearDraftPreview();
    });
  });

  const copyButton = document.getElementById("copyAppDownloadUrl");
  if (copyButton) copyButton.addEventListener("click", async function() {
    const url = value("appDownloadUrlPreview");
    if (!url) return;
    try {
      await navigator.clipboard.writeText(url);
      show("已复制客户端最终下载地址");
    } catch (_) {
      const input = document.getElementById("appDownloadUrlPreview");
      if (!input) return;
      input.focus();
      input.select();
      show("浏览器未授予剪贴板权限，请手动复制地址", true);
    }
  });

  const openButton = document.getElementById("openAppDownloadUrl");
  if (openButton) openButton.addEventListener("click", function() {
    const url = value("appDownloadUrlPreview");
    if (url) window.open(url, "_blank", "noopener,noreferrer");
  });
}

export function clearDraftPreview() {
  setValue("appDownloadUrlPreview", "");
  setValue("r2ObjectPath", "");
  setValue("localFilePath", "");
  setPreviewActions(false);
  const sourcePreview = document.getElementById("cdnProxySourcePreview");
  if (sourcePreview) sourcePreview.hidden = true;
  const status = document.getElementById("appDownloadPreviewStatus");
  if (status) status.textContent = "保存成功后刷新预览。";
}

function validHttpUrl(rawValue, isBase) {
  try {
    const url = new URL(String(rawValue || "").trim());
    if (!new Set(["http:", "https:"]).has(url.protocol) || !url.hostname || url.username || url.password) return false;
    return !isBase || (!url.search && !url.hash);
  } catch (_) {
    return false;
  }
}

function updateModeFields() {
  const mode = value("downloadMode") || "direct_url";
  document.querySelectorAll("[data-download-mode-fields]").forEach(function(section) {
    section.hidden = section.dataset.downloadModeFields !== mode;
  });
}

function updateSavedSourcePreview(settings) {
  const preview = document.getElementById("cdnProxySourcePreview");
  const link = document.getElementById("cdnProxySourceLink");
  if (!preview || !link) return;
  const showSource = settings.downloadMode === "cdn_proxy_url" && Boolean(settings.cdnSourceUrl);
  preview.hidden = !showSource;
  if (showSource) {
    link.href = settings.cdnSourceUrl;
    link.textContent = settings.cdnSourceUrl;
  }
}

function setPreviewStatus(settings) {
  const status = document.getElementById("appDownloadPreviewStatus");
  const cdnStatus = document.getElementById("cdnProxyStatus");
  const messages = {
    ready: "已就绪。客户端会直接打开该地址。",
    version_not_configured: "尚未配置最新应用版本。",
    download_source_incomplete: "当前生效模式缺少必要下载地址。",
    worker_public_url_not_configured: "Worker 公开服务地址未配置，CDN 加速链接不可用。",
    worker_connection_not_configured: "Linux 后端尚未配置现有 Worker 管理连接。",
    worker_sync_required: "Worker 配置尚未同步，CDN 加速链接不可用。",
    invalid_download_mode: "下载模式无效。",
  };
  if (status) status.textContent = messages[settings.cdnProxyStatus] || "保存后显示客户端实际获得的地址。";
  if (cdnStatus) {
    cdnStatus.textContent = settings.cdnProxyStatus === "ready"
      ? "现有 Worker 已就绪；更换来源后保存即可同步，无需重启或重新部署。"
      : messages[settings.cdnProxyStatus] || "保存后由后端生成 Worker 加速地址。";
    cdnStatus.classList.toggle("error", Boolean(settings.cdnProxyStatus && settings.cdnProxyStatus !== "ready" &&
      settings.cdnProxyStatus !== "version_not_configured"));
  }
}

function setPreviewActions(enabled) {
  const copyButton = document.getElementById("copyAppDownloadUrl");
  const openButton = document.getElementById("openAppDownloadUrl");
  if (copyButton) copyButton.disabled = !enabled;
  if (openButton) openButton.disabled = !enabled;
}
