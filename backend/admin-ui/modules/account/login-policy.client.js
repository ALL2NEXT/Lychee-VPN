import { bindActions } from "../../shared/util/actions.client.js";
import { ADMIN_API_BASE, headers, parseResponseJson, adminErrorMessage } from "../../core/network/admin-api.client.js";
import { el, value } from "../../shared/util/dom.client.js";
import { show } from "../../shared/components/status.client.js";

let adminDeviceLoginPolicyLoading = false;

async function readAdminDeviceLoginPolicyApi(options) {
  const response = await fetch(ADMIN_API_BASE + '/device-login-policy', Object.assign({headers: headers()}, options || {}));
  const data = parseResponseJson(await response.text());
  if (!response.ok) throw new Error(adminErrorMessage(data.error, '操作失败（HTTP ' + response.status + '）'));
  return data;
}

export async function loadAdminDeviceLoginPolicy() {
  if (adminDeviceLoginPolicyLoading) return false;
  adminDeviceLoginPolicyLoading = true;
  try {
    const data = await readAdminDeviceLoginPolicyApi();
    const policy = data.policy || {};
    const enabled = el('deviceLoginLimitEnabled');
    const standard = el('deviceLoginStandardLimit');
    const vip = el('deviceLoginVipLimit');
    if (enabled) enabled.checked = policy.enabled === true;
    if (standard) standard.value = String(policy.standardMaxDevices || 3);
    if (vip) vip.value = String(policy.vipMaxDevices || 5);
    return true;
  } catch (error) {
    show(error.message || '设备登录策略读取失败', true);
    return false;
  } finally {
    adminDeviceLoginPolicyLoading = false;
  }
}

export function openAdminDeviceLoginPolicy() {
  void loadAdminDeviceLoginPolicy();
}

export function resetAdminDeviceLoginPolicy() {
  adminDeviceLoginPolicyLoading = false;
  const enabled = el('deviceLoginLimitEnabled');
  const standard = el('deviceLoginStandardLimit');
  const vip = el('deviceLoginVipLimit');
  if (enabled) enabled.checked = false;
  if (standard) standard.value = '3';
  if (vip) vip.value = '5';
}

async function saveAdminDeviceLoginPolicy() {
  const standardMaxDevices = Number(value('deviceLoginStandardLimit'));
  const vipMaxDevices = Number(value('deviceLoginVipLimit'));
  if (![standardMaxDevices, vipMaxDevices].every(function(count) {
    return Number.isSafeInteger(count) && count >= 1 && count <= 1000;
  })) {
    show('普通用户和 VIP 用户上限都必须是 1 至 1000 的整数', true);
    return false;
  }
  try {
    await readAdminDeviceLoginPolicyApi({
      method: 'PATCH',
      body: JSON.stringify({
        enabled: Boolean(el('deviceLoginLimitEnabled') && el('deviceLoginLimitEnabled').checked),
        standardMaxDevices: standardMaxDevices,
        vipMaxDevices: vipMaxDevices,
      }),
    });
    show('设备登录策略已保存');
    return true;
  } catch (error) {
    show(error.message || '设备登录策略保存失败', true);
    return false;
  }
}

export function initializeAdminDeviceLoginPolicy() {
  bindActions('click', 'data-login-policy-action', {save: saveAdminDeviceLoginPolicy});
}
