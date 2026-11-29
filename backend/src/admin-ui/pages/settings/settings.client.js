async function pushSection(section) {
  if (section === 'users') {
    if (await loadUsers()) show('用户表单已刷新');
    return;
  }

  if (!currentState || settingsSaveInFlight || !SETTINGS_SECTIONS.includes(section)) return false;
  const session = settingsSession;
  const version = settingsDraftVersions.get(section) || 0;
  let saveSucceeded = false;
  settingsSaveInFlight = section;
  settingsSaveMessages.delete(section);
  updateSettingsSaveControls();
  try {
    const form = formState();
    if (section === 'subscriptions') {
      const versionError = validateSubscriptionGroupVersions(form.subscriptionGroups);
      if (versionError) throw new Error(versionError);
    }
    const settings = section === 'about-page'
        ? Object.assign({}, currentState.settings, {
          websiteUrl: form.settings.websiteUrl,
          feedbackEmail: form.settings.feedbackEmail,
          feedbackUrl: form.settings.feedbackUrl,
          githubUrl: form.settings.githubUrl,
          telegramUrl: form.settings.telegramUrl
        })
      : section === 'update-management'
        ? Object.assign({}, currentState.settings, {
          latestAppVersion: form.settings.latestAppVersion,
          appDownloadUrl: form.settings.appDownloadUrl
        })
      : section === 'registration-control'
        ? Object.assign({}, currentState.settings, {
          registrationEnabled: form.settings.registrationEnabled,
          requireAdminRegistrationCode: form.settings.requireAdminRegistrationCode
        })
        : currentState.settings;
    const state = {
      subscriptionGroups: section === 'subscriptions' ? form.subscriptionGroups : currentState.subscriptionGroups,
      settings: settings
    };
    const response = await fetch(ADMIN_API_BASE + '/state', {
      method: 'PUT',
      headers: headers(),
      body: JSON.stringify(state)
    });
    const data = await response.json();
    if (session !== settingsSession) return false;
    if (!response.ok) throw new Error(adminErrorMessage(data.error, '保存失败'));
    currentState = data.state;
    if ((settingsDraftVersions.get(section) || 0) === version) {
      fillState(data.state, section);
      settingsDirtySections.delete(section);
      settingsSaveMessages.set(section, {text: '已保存' + (data.state.updatedAt ? ' · ' + data.state.updatedAt.replace('T', ' ') : ''), error: false});
    } else {
      settingsSaveMessages.set(section, {text: '正在保存最新修改…', error: false});
    }
    saveSucceeded = true;
    return true;
  } catch (error) {
    if (session !== settingsSession) return false;
    const message = error.message || '保存失败，请检查网络后重试';
    settingsSaveMessages.set(section, {text: message, error: true});
    show(message, true);
    return false;
  } finally {
    if (session === settingsSession) {
      settingsSaveInFlight = '';
      updateSettingsSaveControls();
      resumePendingSettingsSaves(section, version, saveSucceeded);
    }
  }
}
initializeGrowthRange();
initializeActivityRange();
initializeTrafficRange();
initializeSubscriptionManager();
initializeSettingsDrafts();
const subscriptionTabButton = document.querySelector('[data-tab="subscriptions"]');
if (subscriptionTabButton) subscriptionTabButton.addEventListener('click', loadSubscriptionTraffic);
