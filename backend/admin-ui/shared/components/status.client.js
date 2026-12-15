import { el } from "../util/dom.client.js";

let messageTimer;

export function showToolbarMessage(message, error = false) {
  const target = el('toolbarMessage');
  clearTimeout(messageTimer);
  target.textContent = message;
  target.classList.toggle('error', error);
  messageTimer = setTimeout(() => {
    target.textContent = '';
    messageTimer = undefined;
  }, 3000);
}

export function show(message, error) {
  if (!message && messageTimer !== undefined) {
    clearTimeout(messageTimer);
    messageTimer = undefined;
    el('toolbarMessage').textContent = '';
  }
  const status = el('status');
  status.textContent = message;
  status.style.color = error ? '#c42b1c' : '#107c10';
}
