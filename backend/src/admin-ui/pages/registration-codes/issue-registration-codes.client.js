
async function issueRegistrationCodes() {
  const count = Number(value('registrationCodeCount') || 1);
  const maxUses = Number(value('registrationCodeMaxUses') || 1);
  if (!Number.isInteger(count) || count < 1 || count > 100) {
    return show('一次最多发放 100 个注册码', true);
  }
  if (!Number.isInteger(maxUses) || maxUses < 1 || maxUses > 1000) {
    return show('单个注册码可用次数必须是 1 到 1000 之间的整数', true);
  }
  const response = await fetch(ADMIN_API_BASE + '/registration-codes', {
    method: 'POST',
    headers: headers(),
    body: JSON.stringify({count: count, maxUses: maxUses})
  });
  const data = await response.json();
  if (!response.ok) return show(adminErrorMessage(data.error, '注册码发放失败'), true);
  show('已发放 ' + (data.codes || []).length + ' 个注册码，每码可用 ' + maxUses + ' 次');
  await loadRegistrationCodes();
}
