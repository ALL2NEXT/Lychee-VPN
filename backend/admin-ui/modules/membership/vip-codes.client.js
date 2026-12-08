import { hasAdminSession } from "../../core/session/admin-session.client.js";
import { bindActions } from "../../shared/util/actions.client.js";
import { ADMIN_API_BASE, headers, adminErrorMessage } from "../../core/network/admin-api.client.js";
import { el, value } from "../../shared/util/dom.client.js";
import { esc } from "../../shared/util/format.client.js";
import { show } from "../../shared/components/status.client.js";


function renderVipCodes(codes) {
  const host = el('vipCodesTable');
  if (!host) return;
  const rows = Array.isArray(codes) ? codes : [];
  if (!rows.length) {
    host.innerHTML = '<div class="loading-state">暂无 VIP 卡密</div>';
    return;
  }
  host.innerHTML = '<table class="security-account-table" aria-label="VIP 卡密">' +
    '<thead><tr><th>卡密</th><th>状态</th><th>有效时长</th><th>发放时间</th><th>兑换时间</th><th>使用账户 UID</th></tr></thead>' +
    '<tbody>' + rows.map(function(row) {
      return '<tr><td><span class="registration-code-cell"><code>' + esc(row.code || '') + '</code>' +
        '<button class="registration-code-copy" type="button" title="复制 VIP 卡密" aria-label="复制 VIP 卡密" data-vip-code="' + esc(row.code || '') + '" data-membership-action="copy"><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="8" y="8" width="12" height="12" rx="2"></rect><path d="M16 8V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h3"></path></svg></button></span></td>' +
        '<td>' + (row.used ? '已兑换' : '未使用') + '</td>' +
        '<td>' + Number(row.durationDays || 0) + ' 天</td>' +
        '<td>' + esc(row.createdAt || '-') + '</td>' +
        '<td>' + esc(row.usedAt || '-') + '</td>' +
        '<td><code>' + esc(row.usedByUid || '-') + '</code></td></tr>';
    }).join('') + '</tbody></table>';
}

export async function loadVipCodes() {
  const host = el('vipCodesTable');
  if (!host || !hasAdminSession()) return false;
  try {
    const response = await fetch(ADMIN_API_BASE + '/vip-codes?limit=200', {
      headers: headers(),
      cache: 'no-store'
    });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || ('HTTP ' + response.status));
    renderVipCodes(data.codes);
    return true;
  } catch (error) {
    host.innerHTML = '<div class="error-state">VIP 卡密读取失败</div>';
    return false;
  }
}

export function openVipCodes() {
  void loadVipCodes();
}

async function issueVipCodes() {
  const count = Number(value('vipCodeCount') || 1);
  const durationDays = Number(value('vipCodeDurationDays') || 30);
  if (!Number.isInteger(count) || count < 1 || count > 100) {
    return show('一次最多发放 100 个 VIP 卡密', true);
  }
  if (!Number.isInteger(durationDays) || durationDays < 1 || durationDays > 36500) {
    return show('VIP 有效天数必须是 1 到 36500 之间的整数', true);
  }
  const response = await fetch(ADMIN_API_BASE + '/vip-codes', {
    method: 'POST',
    headers: headers(),
    body: JSON.stringify({count: count, durationDays: durationDays})
  });
  const data = await response.json();
  if (!response.ok) return show(adminErrorMessage(data.error, 'VIP 卡密发放失败'), true);
  show('已发放 ' + (data.codes || []).length + ' 张 VIP 卡密，每张有效 ' + durationDays + ' 天');
  await loadVipCodes();
}

async function copyVipCode(code) {
  try {
    await navigator.clipboard.writeText(String(code || ''));
    show('VIP 卡密已复制');
  } catch (error) {
    show('复制失败，请手动复制 VIP 卡密', true);
  }
}

export function initializeVipCodes() {
  bindActions('click', 'data-membership-action', {
    issue: issueVipCodes,
    copy: function(button) { void copyVipCode(button.dataset.vipCode); },
  });
}
