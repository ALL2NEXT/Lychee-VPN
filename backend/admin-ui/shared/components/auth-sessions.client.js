import { esc } from "../util/format.client.js";

const labels = {
  login_success: "登录成功",
  register_success: "注册成功",
  login_failed: "登录失败",
  login_account_banned: "封禁账户登录被拒绝",
  device_banned: "设备封禁",
  device_binding_conflict: "设备绑定冲突",
  device_limit_reached: "设备数量已达上限",
  device_key_changed: "设备密钥已更换",
  refresh_reuse: "刷新凭据重用 · 会话已撤销",
  login_state_changed: "登录期间账户状态变化",
  password_change_failed: "密码验证失败",
  email_delivery_failed: "邮件投递失败",
  admin_revoked: "管理员强制下线",
  account_banned: "账户封禁 · 会话已撤销",
  password_changed: "密码变更 · 会话已撤销",
  logout: "退出登录",
  logout_all: "全部设备退出",
  device_revoked: "设备会话已撤销",
};

function time(value) {
  const date = new Date(value || "");
  return Number.isFinite(date.getTime()) ? date.toLocaleString("zh-CN", { hour12: false }) : "—";
}

function deviceName(device) {
  return [device.brand, device.model].filter(Boolean).join(" ") || device.deviceId;
}

function renderSessions(data, device) {
  const sessions = data.sessions;
  const rows = sessions.map((session) =>
    "<tr><td>" + esc(deviceName(session)) + "<br><code>" + esc(session.deviceId) + "</code></td><td>" +
    esc(time(session.createdAt)) + "</td><td>" + esc(time(session.lastUsedAt)) + "</td><td>" +
    esc(time(session.refreshExpiresAt)) + "</td><td>" + esc(time(session.absoluteExpiresAt)) + "</td>" +
    (device ? "" : '<td><button class="danger" type="button" data-revoke-session="' + esc(session.id) +
      '">强制下线</button></td>') + "</tr>"
  ).join("");
  const bindings = data.devices.map((binding) => "<li>" + esc(deviceName(binding)) + " · " +
    (binding.keyBoundAt ? "密钥绑定于 " + esc(time(binding.keyBoundAt)) : "未绑定密钥") + "</li>").join("");
  const events = data.events.map((event) =>
    "<li>" + esc(time(event.occurredAt)) + " · " + esc(labels[event.event] || event.event) +
    (event.deviceId ? " · <code>" + esc(event.deviceId) + "</code>" : "") + "</li>"
  ).join("");
  return (device ? "" : "<p>" + (data.verification ? "邮箱已于 " + esc(time(data.verification.verifiedAt)) + " 验证" : "邮箱尚未验证") + "</p>") +
    "<h3>当前有效会话（" + sessions.length + "）</h3>" +
    (rows ? '<div class="traffic-detail-wrap"><table class="traffic-detail-table"><thead><tr>' +
      "<th>设备</th><th>登录时间</th><th>最近活动</th><th>空闲到期</th><th>绝对到期</th>" +
      (device ? "" : "<th>操作</th>") + "</tr></thead><tbody>" + rows + "</tbody></table></div>" +
      '<p><button class="danger" type="button" data-revoke-session="">' +
      (device ? "强制此设备下线" : "强制全部设备下线") + "</button></p>" : "<p>暂无有效会话</p>") +
    "<h3>设备密钥</h3>" + (bindings ? "<ul>" + bindings + "</ul>" : "<p>暂无设备</p>") +
    "<h3>最近认证事件</h3>" + (events ? "<ul>" + events + "</ul>" : "<p>暂无认证事件</p>");
}

export async function openAuthSessions({ title, path, device, api, changed }) {
  const dialog = document.createElement("dialog");
  dialog.className = "user-admin-column-dialog auth-sessions-dialog";
  dialog.setAttribute("aria-label", title);
  dialog.innerHTML = '<div class="user-admin-column-dialog-header"><strong></strong>' +
    '<button class="secondary" type="button">关闭</button></div><div class="auth-sessions-body" aria-live="polite"></div>';
  dialog.querySelector("strong").textContent = title;
  dialog.querySelector("button").addEventListener("click", () => dialog.close());
  dialog.addEventListener("close", () => dialog.remove(), { once: true });
  document.body.append(dialog);
  dialog.showModal();

  const body = dialog.querySelector(".auth-sessions-body");
  async function load() {
    body.textContent = "正在读取认证状态…";
    body.innerHTML = renderSessions(await api(path), device);
  }

  let busy = false;
  body.addEventListener("click", async (event) => {
    const button = event.target.closest("button[data-revoke-session]");
    if (!button || busy || !confirm("确定" + button.textContent + "？")) return;
    const id = button.dataset.revokeSession;
    busy = true;
    button.disabled = true;
    try {
      await api(id ? path + "/sessions/" + encodeURIComponent(id) : path, "DELETE");
      changed?.();
      if (dialog.open) await load();
    } catch (error) {
      if (dialog.open) {
        const status = document.createElement("p");
        status.setAttribute("role", "alert");
        status.textContent = error.message;
        body.prepend(status);
        button.disabled = false;
      }
    } finally {
      busy = false;
    }
  });
  try {
    await load();
  } catch (error) {
    body.textContent = error.message;
  }
}
