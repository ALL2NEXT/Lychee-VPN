import { setValue, value } from "../../shared/util/dom.client.js";
import { show } from "../../shared/components/status.client.js";
import { ADMIN_API_PREFIX, ADMIN_GITHUB_RELEASE_PATH } from "../../../contracts/admin-api.ts";
import { ADMIN_API_BASE, adminJsonRequest } from "../../core/network/admin-api.client.js";
import { hasAdminSession } from "../../core/session/admin-session.client.js";
import {
  initializeManagedApkManagement, refreshManagedApks, resetManagedApks, setManagedApkPanelActive,
} from "./managed-apks.client.js";

const aboutFields = ["websiteUrl", "feedbackEmail", "feedbackUrl", "githubUrl", "telegramUrl"];
const semverPattern = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
const defaultGithubRepository = { owner: "ALL2NEXT", repo: "Lychee-VPN", preferredAssetName: "" };
const get = (id) => document.getElementById(id);
const page = { open: false, panel: "remote", published: null, remoteDraft: null, github: { phase: "idle" } };
const tabModes = ["remote", "managed"];

export function fillAboutSettings(settings) {
  aboutFields.forEach((field) => setValue(field, settings[field]));
}

export function fillAppUpdateSettings(settings, { preserveDraft = false } = {}) {
  const firstLoad = !page.published;
  fillPublishedAppUpdateSummary(settings);
  if (firstLoad) selectResourcePanel(settings.resourceMode === "managed" ? "managed" : "remote");
  if (!preserveDraft && !["loading", "choose"].includes(page.github.phase)) {
    const draft = {
      latestAppVersion: settings.remoteAppVersion ?? (settings.resourceMode === "managed" ? "" : settings.latestAppVersion) ?? "",
      remoteSourceUrl: settings.remoteSourceUrl || "",
      cdnEnabled: Boolean(settings.cdnEnabled),
    };
    if (!page.remoteDraft || Object.keys(draft).some((key) => page.remoteDraft[key] !== draft[key])) {
      setValue("latestAppVersion", draft.latestAppVersion);
      setValue("remoteSourceUrl", draft.remoteSourceUrl);
      const toggle = get("cdnEnabled");
      if (toggle) toggle.checked = draft.cdnEnabled;
      page.remoteDraft = draft;
    }
  }
  renderGithub();
  renderVersionNotice();
}

export function fillPublishedAppUpdateSummary(settings) {
  page.published = settings;
  const version = settings.latestAppVersion || "";
  const managed = settings.resourceMode === "managed";
  const downloadUrl = safeHttpUrl(settings.appDownloadUrl);
  const strategy = managed
    ? { r2: "Cloudflare R2", filesystem: "Linux 文件系统" }[settings.storageBackend] || "托管存储"
    : settings.cdnEnabled ? "CDN 代理" : "直接下载";
  setText("currentAppVersion", version || "未发布");
  setText("currentAppSource", version ? (managed ? "托管资源" : "远程资源") : "—");
  setText("currentAppStrategy", version ? strategy : "—");
  setText("currentDistributionUrl", downloadUrl || "尚未生成");
  const messages = {
    download_source_incomplete: "当前发布缺少源文件 URL。",
    worker_public_url_not_configured: "Worker 公开服务地址未配置。",
    worker_connection_not_configured: "Linux 后端尚未配置 Worker 管理连接。",
    worker_sync_required: "Worker 分发授权需要同步。",
    managed_storage_not_configured: "托管存储未配置。",
    managed_storage_unavailable: "暂时无法读取托管存储。",
    managed_resource_unavailable: "在存储中找不到当前发布对象。",
    managed_publication_integrity_failed: "当前发布对象与可信校验记录或已发布摘要不匹配。请重新校验对象并执行重新发布。",
    managed_public_url_not_configured: "托管存储公开下载域名未配置。",
  };
  setText("appUpdateDistributionStatus", downloadUrl ? "" : messages[settings.cdnProxyStatus] || "");
  const migration = get("managedMigrationNotice");
  const migrationMessages = {
    managed_migration_pending: "当前仍使用迁移前的分发地址。校验并发布托管安装包后完成切换。",
    remote_source_conflict: "迁移发现多个远程源地址。请检查源文件 URL 后保存。",
  };
  if (migration) {
    migration.textContent = migrationMessages[settings.migrationStatus] || "";
    migration.hidden = !migration.textContent;
  }
  for (const id of ["copyAppDownloadUrl", "openAppDownloadUrl"]) {
    const button = get(id);
    if (button) button.disabled = !downloadUrl;
  }
}

export function readAboutSettings() {
  return Object.fromEntries(aboutFields.map((field) => [field, value(field)]));
}

export function readAppUpdateSettings() {
  page.remoteDraft = {
    latestAppVersion: value("latestAppVersion"),
    remoteSourceUrl: value("remoteSourceUrl"),
    cdnEnabled: Boolean(get("cdnEnabled")?.checked),
  };
  return { ...page.remoteDraft, resourceMode: "remote" };
}

export function validateAppUpdateSettings(settings) {
  const version = settings.latestAppVersion.trim();
  const source = settings.remoteSourceUrl.trim();
  if (version && !semverPattern.test(version)) return "invalid_latest_app_version";
  if (version && !source) return "incomplete_app_update_config";
  if (source && !safeHttpUrl(source)) return "invalid_remote_source_url";
  return "";
}

export function setAppUpdatePageActive(active) {
  page.open = active;
  setManagedApkPanelActive(active && page.panel === "managed");
}

export function isManagedAppUpdatePanel() {
  return page.panel === "managed";
}

export function refreshAppUpdateInventory() {
  return refreshManagedApks();
}

function selectResourcePanel(mode) {
  page.panel = mode;
  for (const panel of document.querySelectorAll("[data-resource-panel]")) {
    panel.hidden = panel.dataset.resourcePanel !== mode;
  }
  for (const button of document.querySelectorAll("[data-resource-mode]")) {
    const selected = button.dataset.resourceMode === mode;
    button.setAttribute("aria-selected", String(selected));
    button.tabIndex = selected ? 0 : -1;
  }
  setManagedApkPanelActive(page.open && mode === "managed");
  document.dispatchEvent?.(new Event("lychee:app-update-panel-changed"));
}

export function resetAppUpdateSettings() {
  page.open = false;
  page.published = null;
  page.remoteDraft = null;
  page.github.request?.abort();
  page.github = { phase: "idle" };
  resetManagedApks();
  selectResourcePanel("remote");
  fillAppUpdateSettings({});
  page.published = null;
}

export function initializeAppUpdateSettings() {
  const tabs = Array.from(document.querySelectorAll("[data-resource-mode]"));
  for (const button of tabs) {
    button.addEventListener("click", () => selectResourcePanel(button.dataset.resourceMode));
    button.addEventListener("keydown", (event) => {
      const index = tabModes.indexOf(button.dataset.resourceMode);
      const keys = { ArrowLeft: 1 - index, ArrowRight: 1 - index, Home: 0, End: 1 };
      if (!Object.hasOwn(keys, event.key)) return;
      event.preventDefault();
      tabs[keys[event.key]].focus();
      selectResourcePanel(tabModes[keys[event.key]]);
    });
  }
  for (const id of ["latestAppVersion", "remoteSourceUrl", "cdnEnabled"]) {
    get(id)?.addEventListener("input", (event) => {
      readAppUpdateSettings();
      if (event.target.id !== "cdnEnabled" && page.github.phase !== "idle") {
        const wasLoading = page.github.phase === "loading";
        page.github.request?.abort();
        page.github = wasLoading
          ? { phase: "error", message: "获取期间配置已更改，请重新获取。" }
          : { phase: "idle" };
      }
      renderVersionNotice();
      renderGithub();
    });
  }

  get("copyAppDownloadUrl")?.addEventListener("click", async () => {
    const url = safeHttpUrl(page.published?.appDownloadUrl);
    if (!url) return;
    try {
      await navigator.clipboard.writeText(url);
      show("已复制分发地址");
    } catch {
      const range = document.createRange();
      range.selectNodeContents(get("currentDistributionUrl"));
      const selection = window.getSelection();
      selection.removeAllRanges();
      selection.addRange(range);
      show("请手动复制选中的地址", true);
    }
  });
  get("openAppDownloadUrl")?.addEventListener("click", () => {
    const url = safeHttpUrl(page.published?.appDownloadUrl);
    if (url) window.open(url, "_blank", "noopener,noreferrer");
  });
  get("fetchGithubRelease")?.addEventListener("click", loadGithubRelease);
  get("applyGithubReleaseAsset")?.addEventListener("click", () => {
    const release = page.github.release;
    const asset = release?.assets[Number(get("githubReleaseAssetSelect").value)];
    if (page.github.phase === "choose" && asset) applyGithubRelease(release, asset);
  });
  renderGithub();
  initializeManagedApkManagement({
    onPublication: fillPublishedAppUpdateSummary,
    currentVersion: () => page.published?.latestAppVersion || "",
    isRollback: (version) => {
      const current = page.published?.latestAppVersion || "";
      return semverPattern.test(current) && compareVersions(version, current) < 0;
    },
  });
}

function setText(id, message) {
  const element = get(id);
  if (element) element.textContent = message;
}

function safeHttpUrl(value) {
  if (!value) return "";
  try {
    const url = new URL(value);
    return ["http:", "https:"].includes(url.protocol) && !url.username && !url.password ? value : "";
  } catch {
    return "";
  }
}

function renderVersionNotice() {
  const notice = get("githubVersionNotice");
  if (!notice) return;
  const source = value("remoteSourceUrl");
  let tag = "";
  if (parseGithubRepositoryUrl(source) && source) {
    const parts = new URL(source).pathname.split("/").filter(Boolean).map(decodeURIComponent);
    if (parts[2] === "releases" && ["tag", "download"].includes(parts[3])) tag = parts[4]?.replace(/^v/, "") || "";
  }
  const version = value("latestAppVersion").trim();
  notice.textContent = semverPattern.test(tag) && semverPattern.test(version) && tag !== version
    ? "GitHub Release 标签 v" + tag + " 与应用版本 " + version + " 不一致，请检查。" : "";
}

function renderGithub() {
  const { phase, message, release } = page.github;
  const source = value("remoteSourceUrl");
  const repo = parseGithubRepositoryUrl(source);
  const button = get("fetchGithubRelease");
  if (!button) return;
  button.disabled = !repo || phase === "loading" || !hasAdminSession();
  button.textContent = phase === "loading" ? "正在获取…" : "获取 GitHub 最新版本";
  setText("githubReleaseHint", !repo ? "当前链接支持手动填写直链。"
    : !source.trim() ? "留空时查询 Lychee VPN 官方仓库。" : "");
  setText("githubReleaseStatus", message || "");
  get("githubReleaseStatus")?.classList.toggle("error", phase === "error");
  const picker = get("githubReleaseAssetPicker");
  const pickerWasHidden = picker?.hidden;
  if (picker) picker.hidden = phase !== "choose";
  const apply = get("applyGithubReleaseAsset");
  if (apply) apply.disabled = phase !== "choose";
  const select = get("githubReleaseAssetSelect");
  if (select && phase !== "choose") select.innerHTML = "";
  if (select && phase === "choose" && pickerWasHidden) {
    select.innerHTML = release.assets.map((asset, index) =>
      '<option value="' + index + '">' + escapeHtml(asset.name) + '</option>').join("");
    select.value = "0";
  }
}

async function loadGithubRelease() {
  const repository = parseGithubRepositoryUrl(value("remoteSourceUrl"));
  if (!repository || page.github.phase === "loading" || !hasAdminSession()) return;
  const request = new AbortController();
  page.github = { phase: "loading", request, message: "正在查询 GitHub 最新正式版本…" };
  renderGithub();
  try {
    const url = ADMIN_API_BASE + ADMIN_GITHUB_RELEASE_PATH.slice(ADMIN_API_PREFIX.length);
    const release = await adminJsonRequest(url, {
      method: "POST",
      body: JSON.stringify(repository),
      signal: request.signal,
    });
    if (page.github.request !== request) return;
    if (!semverPattern.test(release.version || "") || !Array.isArray(release.assets) ||
        !release.assets.length || !release.assets.every(isGithubApkAsset)) {
      throw Object.assign(new Error(), { code: "github_release_invalid_response" });
    }
    const selected = release.selectedAsset && release.assets.find((asset) =>
      asset.browserDownloadUrl === release.selectedAsset.browserDownloadUrl);
    if (selected || release.assets.length === 1) {
      page.github = { phase: "idle" };
      applyGithubRelease(release, selected || release.assets[0]);
    } else {
      page.github = { phase: "choose", release, message: "此版本有多个 APK，请选择要使用的附件。" };
      renderGithub();
    }
  } catch (error) {
    if (page.github.request !== request) return;
    page.github = { phase: "error", message: githubReleaseErrorMessage(error.code) };
    renderGithub();
  }
}

function applyGithubRelease(release, asset) {
  const currentVersion = value("latestAppVersion").trim();
  const currentSource = value("remoteSourceUrl").trim();
  if (currentVersion === release.version && currentSource === asset.browserDownloadUrl) {
    page.github = { phase: "success", message: "当前配置已使用最新版本 " + release.version + "。" };
    renderGithub();
    return;
  }
  if (semverPattern.test(currentVersion) && compareVersions(release.version, currentVersion) < 0 &&
      !window.confirm("GitHub 最新版本 " + release.version + " 低于当前配置 " + currentVersion + "。确认填写回退版本？")) {
    page.github = { ...page.github, message: "已取消填写。" };
    renderGithub();
    return;
  }
  const sourceInput = get("remoteSourceUrl");
  setValue("latestAppVersion", release.version);
  setValue("remoteSourceUrl", asset.browserDownloadUrl);
  page.github = { phase: "idle" };
  sourceInput.dispatchEvent(new Event("input", { bubbles: true }));
  page.github = { phase: "success", message: "已填入版本 " + release.version + " 和 APK 下载地址。" };
  renderGithub();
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
