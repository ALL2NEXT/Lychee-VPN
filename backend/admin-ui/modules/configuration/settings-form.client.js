import { setValue, value } from "../../shared/util/dom.client.js";
import { show } from "../../shared/components/status.client.js";
import { ADMIN_API_PREFIX, ADMIN_GITHUB_RELEASE_PATH } from "../../../contracts/admin-api.ts";
import { adminApiUrl, headers } from "../../core/network/admin-api.client.js";

const aboutFields = ["websiteUrl", "feedbackEmail", "feedbackUrl", "githubUrl", "telegramUrl"];
const updateFields = ["latestAppVersion", "downloadMode", "directUrl", "cdnSourceUrl", "r2BaseUrl", "localFileBaseUrl"];
const semverPattern = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
const defaultGithubRepository = { owner: "ALL2NEXT", repo: "Lychee-VPN", preferredAssetName: "" };
let refreshGithubReleaseAvailability = function() {};

export function fillAboutSettings(settings) {
  aboutFields.forEach(function(field) { setValue(field, settings[field]); });
}

export function fillAppUpdateSettings(settings) {
  updateFields.forEach(function(field) { setValue(field, settings[field]); });
  setValue("r2ObjectPath", settings.r2ObjectPath);
  setValue("localFilePath", settings.localFilePath);
  setValue("appDownloadUrlPreview", settings.appDownloadUrl);
  updateModeFields();
  refreshGithubReleaseAvailability();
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
  initializeGithubReleaseLookup();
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

export function parseGithubRepositoryUrl(rawValue) {
  const raw = String(rawValue || "").trim();
  if (!raw) return { ...defaultGithubRepository };
  let url;
  try { url = new URL(raw); } catch (_) { return null; }
  if (url.protocol !== "https:" || url.hostname.toLowerCase() !== "github.com" || url.port || url.username || url.password) return null;

  let parts;
  try { parts = url.pathname.split("/").filter(Boolean).map(decodeURIComponent); } catch (_) { return null; }
  if (parts.length < 2) return null;
  const owner = parts[0];
  const repo = parts[1];
  if (!/^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$/.test(owner) ||
      !/^[A-Za-z0-9_.-]{1,100}$/.test(repo) || repo === "." || repo === "..") return null;

  let preferredAssetName = "";
  const suffix = parts.slice(2);
  if (suffix.length === 0 || (suffix.length === 1 && suffix[0] === "releases") ||
      (suffix.length === 2 && suffix[0] === "releases" && suffix[1] === "latest") ||
      (suffix.length === 3 && suffix[0] === "releases" && suffix[1] === "tag" && Boolean(suffix[2]))) {
    // 仓库、Release 列表、最新 Release 和指定标签地址均只需要 owner/repository。
  } else if (suffix.length >= 4 && suffix[0] === "releases" && suffix[1] === "download" &&
      Boolean(suffix[2]) && /\.apk$/i.test(suffix[suffix.length - 1])) {
    preferredAssetName = suffix[suffix.length - 1];
  } else {
    return null;
  }
  return { owner, repo, preferredAssetName };
}

function initializeGithubReleaseLookup() {
  const sourceInput = document.getElementById("cdnSourceUrl");
  const lookupButton = document.getElementById("fetchGithubRelease");
  const status = document.getElementById("githubReleaseStatus");
  const hint = document.getElementById("githubReleaseHint");
  const picker = document.getElementById("githubReleaseAssetPicker");
  const assetSelect = document.getElementById("githubReleaseAssetSelect");
  const applyButton = document.getElementById("applyGithubReleaseAsset");
  if (!sourceInput || !lookupButton) return;

  let loading = false;
  let pendingRelease = null;
  function updateAvailability() {
    const repository = parseGithubRepositoryUrl(sourceInput.value);
    lookupButton.disabled = loading || !repository;
    if (hint) {
      hint.textContent = repository
        ? String(sourceInput.value || "").trim()
          ? "将通过后端查询该 GitHub 仓库的最新正式 Release。"
          : "当前输入为空，将使用 ALL2NEXT/Lychee-VPN 官方仓库。"
        : "当前内容不是受支持的 GitHub 仓库或 Release 地址；仍可手动填写直链并使用 CDN 加速。";
    }
  }
  refreshGithubReleaseAvailability = updateAvailability;
  function clearPicker() {
    pendingRelease = null;
    if (picker) picker.hidden = true;
    if (assetSelect) assetSelect.innerHTML = "";
    if (applyButton) applyButton.disabled = true;
  }
  function setLoading(next) {
    loading = next;
    lookupButton.disabled = loading || !parseGithubRepositoryUrl(sourceInput.value);
    lookupButton.textContent = loading ? "正在获取…" : "获取 GitHub 最新版本";
  }

  ["input", "change"].forEach(function(type) {
    sourceInput.addEventListener(type, function() {
      clearPicker();
      updateAvailability();
    });
  });
  if (assetSelect) assetSelect.addEventListener("change", function() {
    if (applyButton) applyButton.disabled = !pendingRelease || !pendingRelease.assets[Number(assetSelect.value)];
  });
  if (applyButton) applyButton.addEventListener("click", function() {
    if (!pendingRelease || !assetSelect) return;
    const asset = pendingRelease.assets[Number(assetSelect.value)];
    if (asset) applyGithubRelease(pendingRelease, asset, status, clearPicker);
  });

  lookupButton.addEventListener("click", async function() {
    if (loading) return;
    const repository = parseGithubRepositoryUrl(sourceInput.value);
    if (!repository) {
      if (status) status.textContent = "请输入支持的 GitHub 仓库或 Release 地址。";
      updateAvailability();
      return;
    }
    const requestedSourceUrl = sourceInput.value.trim();
    clearPicker();
    setLoading(true);
    if (status) status.textContent = "正在从 GitHub 官方 API 获取最新正式版本…";
    try {
      const releaseApiPath = ADMIN_GITHUB_RELEASE_PATH.slice(ADMIN_API_PREFIX.length);
      const response = await fetch(adminApiUrl(releaseApiPath), {
        method: "POST",
        headers: headers(),
        body: JSON.stringify(repository),
        cache: "no-store",
      });
      const data = await response.json();
      if (!response.ok) throw new Error(githubReleaseErrorMessage(data.error));
      if (sourceInput.value.trim() !== requestedSourceUrl) {
        throw new Error("原始下载地址在获取过程中已更改，请确认当前地址后重新获取。");
      }
      if (!semverPattern.test(String(data.version || "")) || !Array.isArray(data.assets) || !data.assets.length) {
        throw new Error(githubReleaseErrorMessage("github_release_invalid_response"));
      }
      if (data.selectedAsset && isGithubApkAsset(data.selectedAsset)) {
        applyGithubRelease(data, data.selectedAsset, status, clearPicker);
      } else if (data.assets.every(isGithubApkAsset)) {
        pendingRelease = data;
        if (assetSelect) {
          assetSelect.innerHTML = data.assets.map(function(asset, index) {
            return '<option value="' + index + '">' + escapeHtml(asset.name) + "</option>";
          }).join("");
          assetSelect.value = "0";
        }
        if (picker) picker.hidden = false;
        if (applyButton) applyButton.disabled = !data.assets.length;
        if (status) status.textContent = "此 Release 含有多个 APK，无法自动确定目标文件，请选择后应用。";
      } else {
        throw new Error(githubReleaseErrorMessage("github_release_invalid_response"));
      }
    } catch (error) {
      if (status) status.textContent = error.message || githubReleaseErrorMessage("github_api_request_failed");
    } finally {
      setLoading(false);
      updateAvailability();
    }
  });
  updateAvailability();
}

function applyGithubRelease(release, asset, status, clearPicker) {
  const currentVersion = value("latestAppVersion").trim();
  if (semverPattern.test(currentVersion) && compareVersions(release.version, currentVersion) < 0 &&
      !window.confirm("GitHub 最新版本 " + release.version + " 低于当前配置 " + currentVersion + "。确认回退版本并填写吗？")) {
    if (status) status.textContent = "已取消填写，现有版本和下载直链保持不变。";
    return;
  }

  const versionInput = document.getElementById("latestAppVersion");
  const sourceInput = document.getElementById("cdnSourceUrl");
  if (!versionInput || !sourceInput) return;
  versionInput.value = release.version;
  sourceInput.value = asset.browserDownloadUrl;
  [versionInput, sourceInput].forEach(function(input) {
    input.dispatchEvent(new Event("input", { bubbles: true }));
  });
  clearPicker();
  if (status) status.textContent = "已填写版本 " + release.version + " 和 APK 原始下载地址；请按当前保存设置提交。";
}

function compareVersions(left, right) {
  const leftParts = left.split(".");
  const rightParts = right.split(".");
  for (let index = 0; index < 3; index += 1) {
    const a = leftParts[index];
    const b = rightParts[index];
    if (a.length !== b.length) return a.length > b.length ? 1 : -1;
    if (a !== b) return a > b ? 1 : -1;
  }
  return 0;
}

function isGithubApkAsset(asset) {
  if (!asset || typeof asset.name !== "string" || !/\.apk$/i.test(asset.name) ||
      typeof asset.browserDownloadUrl !== "string") return false;
  try {
    const url = new URL(asset.browserDownloadUrl);
    return url.protocol === "https:" && url.hostname.toLowerCase() === "github.com" && !url.port &&
      !url.username && !url.password && !url.search && !url.hash;
  } catch (_) {
    return false;
  }
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, function(character) {
    return { "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" }[character];
  });
}

function githubReleaseErrorMessage(code) {
  const messages = {
    invalid_github_repository: "GitHub owner 或 repository 格式无效。",
    github_api_unreachable: "无法连接 GitHub 官方 API，请检查后端网络后重试。",
    github_api_rate_limited: "GitHub API 请求受限；可稍后重试，或由部署环境配置可选 GITHUB_TOKEN。",
    github_api_request_failed: "GitHub 官方 API 请求失败，请检查仓库和网络后重试。",
    github_release_not_found: "未找到该仓库的最新正式 Release，请确认仓库公开且已发布正式版本。",
    github_release_invalid_version: "最新 Release 标签不符合项目三段式数字 SemVer 规则。",
    github_release_apk_not_found: "最新正式 Release 没有 APK 附件；现有配置保持不变。",
    github_release_invalid_response: "GitHub 返回的数据无效，现有配置保持不变。",
  };
  return messages[code] || "获取 GitHub Release 失败，请稍后重试；现有配置保持不变。";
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
