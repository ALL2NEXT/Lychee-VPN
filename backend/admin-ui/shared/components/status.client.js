import { el } from "../util/dom.client.js";

export function show(message, error) {
  const status = el('status');
  status.textContent = message;
  status.style.color = error ? '#c42b1c' : '#107c10';
}
