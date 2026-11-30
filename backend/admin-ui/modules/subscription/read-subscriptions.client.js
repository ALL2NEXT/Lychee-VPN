import { getSubscriptionGroupRows } from "./subscriptions.client.js";

function readSubscriptionSource(row, index) {
    const sourceType = row.querySelector('[data-field="sourceType"]').value;
    const url = row.querySelector('[data-field="url"]').value.trim();
    const content = row.querySelector('[data-field="content"]').value.trim();
    return {
      id: row.dataset.sourceId || undefined,
      contentKey: row.dataset.contentKey || undefined,
      name: row.querySelector('[data-field="name"]').value.trim() || '订阅' + (index + 1),
      url: sourceType === 'url' ? url : '',
      sourceType: sourceType,
      enabled: row.querySelector('[data-field="enabled"]').checked,
      updateEnabled: sourceType === 'url' && row.querySelector('[data-field="updateEnabled"]').checked,
      cacheMinutes: sourceType === 'url' ? Number(row.querySelector('[data-field="cacheMinutes"]').value || 30) : 30,
      autoRename: sourceType === 'url' && row.querySelector('[data-field="autoRename"]').checked,
      deduplicate: sourceType === 'url' && row.querySelector('[data-field="deduplicate"]').checked,
      content: sourceType === 'content' ? content : '',
      remark: row.querySelector('[data-field="remark"]').value.trim()
    };
}
function readEnabledSubscriptionFilter(group, toggleField, valuesField, allowedValues) {
  const toggle = group.querySelector('[data-field="' + toggleField + '"]');
  if (!toggle.checked) return allowedValues.slice();
  return Array.from(group.querySelectorAll('[data-field="' + valuesField + '"]:checked'))
    .map(function(input) { return input.value; });
}
export function readSubscriptionGroups() {
  return getSubscriptionGroupRows().map(function(group, groupIndex) {
    const sources = Array.from(group.querySelectorAll('[data-group-sources] > .source-row'))
      .map(readSubscriptionSource);
    return {
      id: group.dataset.groupId || String(groupIndex + 1),
      name: group.querySelector('[data-field="groupName"]').value.trim() || '分组' + (groupIndex + 1),
      enabled: group.querySelector('[data-field="groupEnabled"]').checked,
      allowedStatuses: readEnabledSubscriptionFilter(group, 'allowedStatusesFilterEnabled', 'allowedStatuses', ['normal', 'banned']),
      allowedIdentityTypes: readEnabledSubscriptionFilter(group, 'allowedIdentityTypesFilterEnabled', 'allowedIdentityTypes', ['human', 'bot']),
      allowedMembershipTypes: readEnabledSubscriptionFilter(group, 'allowedMembershipTypesFilterEnabled', 'allowedMembershipTypes', ['member', 'non_member']),
      versionFilterEnabled: group.querySelector('[data-field="versionFilterEnabled"]').checked,
      minAppVersion: group.querySelector('[data-field="versionFilterEnabled"]').checked
        ? group.querySelector('[data-field="minAppVersion"]').value.trim() : '',
      maxAppVersion: group.querySelector('[data-field="versionFilterEnabled"]').checked
        ? group.querySelector('[data-field="maxAppVersion"]').value.trim() : '',
      subscriptions: sources
    };
  });
}
