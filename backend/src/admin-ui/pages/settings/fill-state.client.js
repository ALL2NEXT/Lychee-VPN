function fillState(state, section) {
  currentState = state || {};
  settingsFilling = true;
  try {
    const settings = currentState.settings || {};
    if (!section || section === 'subscriptions') {
      renderSubscriptionGroups(Array.isArray(currentState.subscriptionGroups) ? currentState.subscriptionGroups : []);
    }
    if (!section || section === 'about-page') {
      setValue('websiteUrl', settings.websiteUrl);
      setValue('feedbackEmail', settings.feedbackEmail);
      setValue('feedbackUrl', settings.feedbackUrl);
      setValue('githubUrl', settings.githubUrl);
      setValue('telegramUrl', settings.telegramUrl);
    }
    if (!section || section === 'update-management') {
      setValue('latestAppVersion', settings.latestAppVersion);
      setValue('appDownloadUrl', settings.appDownloadUrl);
    }
    if (!section || section === 'registration-control') {
      const registrationMode = settings.registrationEnabled === false
        ? 'closed'
        : settings.requireAdminRegistrationCode === true
          ? 'code'
          : 'normal';
      setRegistrationMode(registrationMode);
      loadRegistrationCodes();
      loadVipCodes();
    }
  } finally {
    settingsFilling = false;
  }
  if (!section) resetSettingsDrafts();
  updateSettingsSaveControls();
  if (!section || section === 'subscriptions') loadSubscriptionTraffic();
}
