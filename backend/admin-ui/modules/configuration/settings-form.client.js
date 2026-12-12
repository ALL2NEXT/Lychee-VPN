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
const page = { open: false, panel: "remote_url", published: null, remoteDraft: null, distributionDraft: "direct", github: { phase: "idle" } };
const resourceSources = ["remote_url", "r2", "local_file"];

export function fillAboutSettings(settings) {
  aboutFields.forEach((field) => setValue(field, settings[field]));
}

export function fillAppUpdateSettings(settings, { preserveDraft = false } = {}) {
  const firstLoad = !page.published;
  fillPublishedAppUpdateSummary(settings);
  if (firstLoad) selectResourcePanel(resourceSources.includes(settings.resourceSource) ? settings.resourceSource : "remote_url");
  if (!preserveDraft && !["loading", "choose"].includes(page.github.phase)) {
    const draft = {
      latestAppVersion: settings.remoteAppVersion || (settings.resourceSource === "remote_url" ? settings.latestAppVersion : "") || "",
      remoteSourceUrl: settings.remoteSourceUrl || "",
    };
    if (!page.remoteDraft || Object.keys(draft).some((key) => page.remoteDraft[key] !== draft[key])) {
      setValue("latestAppVersion", draft.latestAppVersion);
      setValue("remoteSourceUrl", draft.remoteSourceUrl);
      page.remoteDraft = draft;
    }
    page.distributionDraft = settings.distributionStrategy === "cdn_proxy" ? "cdn_proxy" : "direct";
    setValue("distributionStrategy", page.distributionDraft);
  }
  renderGithub();
  renderVersionNotice();
  renderDistributionHint();
}

export function fillPublishedAppUpdateSummary(settings) {
  page.published = settings;
  const version = settings.latestAppVersion || "";
  const downloadUrl = safeHttpUrl(settings.appDownloadUrl);
  const sourceNames = { remote_url: "远程链接", r2: "Cloudflare R2", local_file: "本机文件" };
  const strategyNames = { direct: "原始链接", cdn_proxy: "CDN 代理加速" };
  setText("currentAppVersion", version || "未发布");
  setText("currentAppSource", version ? sourceNames[settings.resourceSource] || "待确认" : "—");
  setText("currentAppStrategy", version ? strategyNames[settings.distributionStrategy] || "—" : "—");
  setText("currentDistributionUrl", downloadUrl || "尚未生成");
  const messages = {
    version_not_configured: "尚未发布应用版本。",
    download_source_incomplete: "当前发布缺少源文件 URL。",
    worker_public_url_not_configured: "Worker 公开服务地址未配置。",
    worker_connection_not_configured: "Linux 后端尚未配置 Worker 管理连接。",
    worker_sync_required: "Worker 分发授权需要同步。",
    managed_storage_not_configured: "所选托管存储未配置。",
    managed_storage_unavailable: "暂时无法读取所选托管存储。",
    managed_resource_unavailable: "在当前资源来源中找不到已发布对象。",
    managed_publication_integrity_failed: "当前对象身份或可信校验记录不匹配。请重新校验并重新发布。",
    managed_public_url_not_configured: "当前资源来源的公开下载域名未配置。",
    apk_local_file_not_supported: "Worker 环境不支持本机文件来源。",
    resource_source_migration_pending: "旧托管来源无法可靠确认，请选择真实来源并完成重新校验和发布。",
    remote_source_conflict: "迁移发现远程源地址冲突，请检查源 URL 后保存。",
  };
  setText("appUpdateDistributionStatus", downloadUrl ? "" : messages[settings.cdnProxyStatus] || "");
  const migration = get("managedMigrationNotice");
  const migrationMessages = {
    managed_migration_pending: "旧托管发布需要在对应存储来源中重新校验并显式发布。",
    resource_source_migration_pending: "旧记录缺少可靠的存储来源标识，当前不会下发旧分发地址。",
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
  };
  page.distributionDraft = value("distributionStrategy") === "cdn_proxy" ? "cdn_proxy" : "direct";
  return {
    resourceSource: "remote_url",
    distributionStrategy: page.distributionDraft,
    latestAppVersion: page.remoteDraft.latestAppVersion,
    remoteSourceUrl: page.remoteDraft.remoteSourceUrl,
    remoteAppVersion: page.remoteDraft.latestAppVersion,
  };
}

export function validateAppUpdateSettings(settings) {
  const version = String(settings.latestAppVersion || "").trim();
  const source = String(settings.remoteSourceUrl || "").trim();
  if (version && !semverPattern.test(version)) return "invalid_latest_app_version";
  if (version && !source) return "incomplete_app_update_config";
  if (source && !safeHttpUrl(source)) return "invalid_remote_source_url";
  return "";
}

export function setAppUpdatePageActive(active) {
  page.open = active;
  setManagedApkPanelActive(active && page.panel !== "remote_url", page.panel);
}

export function isManagedAppUpdatePanel() {
  return page.panel !== "remote_url";
}

export function refreshAppUpdateInventory() {
  return refreshManagedApks();
}

function selectResourcePanel(source) {
  if (!resourceSources.includes(source)) return;
  page.panel = source;
  const shownPanel = source === "remote_url" ? "remote_url" : "managed";
  for (const panel of document.querySelectorAll("[data-resource-panel]")) {
    panel.hidden = panel.dataset.resourcePanel !== shownPanel;
  }
  for (const button of document.querySelectorAll("[data-resource-source-tab]")) {
    const selected = button.dataset.resourceSourceTab === source;
    button.setAttribute("aria-selected", String(selected));
    button.tabIndex = selected ? 0 : -1;
  }
  setText("managedSourceTitle", source === "r2" ? "Cloudflare R2 安装包" : "本机文件安装包");
  setManagedApkPanelActive(page.open && source !== "remote_url", source);
  document.dispatchEvent?.(new Event("lychee:app-update-panel-changed"));
  renderDistributionHint();
  renderGithub();
}

export function resetAppUpdateSettings() {
  page.open = false;
  page.published = null;
  page.remoteDraft = null;
  page.distributionDraft = "direct";
  page.github.request?.abort();
  page.github = { phase: "idle" };
  resetManagedApks();
  selectResourcePanel("remote_url");
  fillAppUpdateSettings({});
  page.published = null;
}

export function initializeAppUpdateSettings() {
  const tabs = Array.from(document.querySelectorAll("[data-resource-source-tab]"));
  for (const button of tabs) {
    button.addEventListener("click", () => selectResourcePanel(button.dataset.resourceSourceTab));
    button.addEventListener("keydown", (event) => {
      const index = resourceSources.indexOf(button.dataset.resourceSourceTab);
      const keys = { ArrowLeft: (index + resourceSources.length - 1) % resourceSources.length,
        ArrowRight: (index + 1) % resourceSources.length, Home: 0, End: resourceSources.length - 1 };
      if (!Object.hasOwn(keys, event.key)) return;
      event.preventDefault();
      tabs[keys[event.key]].focus();
      selectResourcePanel(resourceSources[keys[event.key]]);
    });
  }
  for (const id of ["latestAppVersion", "remoteSourceUrl"]) {
    get(id)?.addEventListener("input", (event) => {
      readAppUpdateSettings();
      if (page.github.phase !== "idle") {
        const wasLoading = page.github.phase === "loading";
        page.github.request?.abort();
        page.github = wasLoading ? { phase: "error", message: "获取期间配置已更改，请重新获取。" } : { phase: "idle" };
      }
      renderVersionNotice();
      renderGithub();
    });
  }
  get("distributionStrategy")?.addEventListener("change", () => {
    page.distributionDraft = value("distributionStrategy") === "cdn_proxy" ? "cdn_proxy" : "direct";
    renderDistributionHint();
  });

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
    distributionStrategy: () => value("distributionStrategy") === "cdn_proxy" ? "cdn_proxy" : "direct",
    currentResourceSource: () => page.published?.resourceSource || "",
    isRollback: (version) => {
      const current = page.published?.latestAppVersion || "";
      return semverPattern.test(current) && compareVersions(version, current) < 0;
    },
  });
}

function renderDistributionHint() {
  const strategy = value("distributionStrategy") || page.distributionDraft;
  const source = page.panel;
  const hint = source === "local_file" && strategy === "cdn_proxy"
    ? "本机文件需要配置公开 APK 域名，并在 Worker 可访问后才能发布 CDN 地址。"
    : source === "r2" && strategy === "cdn_proxy"
      ? "R2 需要配置公开下载域名，Worker 会按对象身份检查分发源。"
      : strategy === "cdn_proxy"
        ? "远程链接将通过现有 Worker CDN 代理分发。"
        : "客户端将直接访问来源解析出的下载地址。";
  setText("distributionStrategyHint", hint);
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
  button.disabled = !repo || phase === "loading" || !hasAdminSession() || page.panel !== "remote_url";
  button.textContent = phase === "loading" ? "正在获取…" : "从 GitHub 导入";
  setText("githubReleaseHint", !repo ? "输入 GitHub 仓库或 Release 地址。"
    : !source.trim() ? "留空时查询 Lychee VPN 官方仓库。" : "支持仓库、Release 或 APK 附件地址。");
  setText("githubReleaseStatus", message || "");
  get("githubReleaseStatus")?.classList.toggle("error", phase === "error");
  const picker = get("githubReleaseAssetPicker");
  const pickerWasHidden = picker?.hidden;
  if (picker) picker.hidden = phase !== "choose";
  const apply = get("applyGithubReleaseAsset");
  if (apply) apply.disabled = phase !== "choose" || !hasAdminSession();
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
  if (!repository || page.github.phase === "loading" || !hasAdminSession() || page.panel !== "remote_url") return;
  const request = new AbortController();
  page.github = { phase: "loading", request, message: "正在查询 GitHub 最新正式版本…" };
  renderGithub();
  try {
    const url = ADMIN_API_BASE + ADMIN_GITHUB_RELEASE_PATH.slice(ADMIN_API_PREFIX.length);
    const release = await adminJsonRequest(url, { method: "POST", body: JSON.stringify(repository), signal: request.signal });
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
    // Repository and Release links use the existing release lookup API.
  } else if (suffix.length >= 4 && suffix[0] === "releases" && suffix[1] === "download" &&
      Boolean(suffix[2]) && /\.apk$/i.test(suffix[suffix.length - 1])) {
    preferredAssetName = suffix[suffix.length - 1];
  } else return null;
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
  if (!asset || typeof asset.name !== "string" || !/\.apk$/i.test(asset.name) || typeof asset.browserDownloadUrl !== "string") return false;
  try {
    const url = new URL(asset.browserDownloadUrl);
    return url.protocol === "https:" && url.hostname.toLowerCase() === "github.com" && !url.port &&
      !url.username && !url.password && !url.search && !url.hash;
  } catch (_) { return false; }
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, (character) =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" })[character]);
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
