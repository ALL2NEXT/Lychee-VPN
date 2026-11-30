import { setValue, value } from "../../shared/util/dom.client.js";

const aboutFields = ['websiteUrl', 'feedbackEmail', 'feedbackUrl', 'githubUrl', 'telegramUrl'];
const updateFields = ['latestAppVersion', 'appDownloadUrl'];

export function fillAboutSettings(settings) {
  aboutFields.forEach(function(field) { setValue(field, settings[field]); });
}

export function fillAppUpdateSettings(settings) {
  updateFields.forEach(function(field) { setValue(field, settings[field]); });
}

export function readAboutSettings() {
  return Object.fromEntries(aboutFields.map(function(field) { return [field, value(field)]; }));
}

export function readAppUpdateSettings() {
  return Object.fromEntries(updateFields.map(function(field) { return [field, value(field)]; }));
}
