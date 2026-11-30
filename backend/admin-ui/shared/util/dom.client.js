export function el(id) { return document.getElementById(id); }
export function value(id) { return el(id).value.trim(); }
export function setValue(id, data) { el(id).value = data == null ? '' : data; }
