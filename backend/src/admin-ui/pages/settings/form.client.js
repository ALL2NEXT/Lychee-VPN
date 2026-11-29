function formState() {
  const subscriptionGroups = readSubscriptionGroups();
  const registrationMode = selectedRegistrationMode();
  return {
    subscriptionGroups: subscriptionGroups,
    settings: {
      websiteUrl: value('websiteUrl'),
      feedbackEmail: value('feedbackEmail'),
      feedbackUrl: value('feedbackUrl'),
      githubUrl: value('githubUrl'),
      telegramUrl: value('telegramUrl'),
      latestAppVersion: value('latestAppVersion'),
      appDownloadUrl: value('appDownloadUrl'),
      registrationEnabled: registrationMode !== 'closed',
      requireAdminRegistrationCode: registrationMode === 'code'
    }
  };
}
