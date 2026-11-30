export function bindActions(type, attribute, handlers) {
  document.addEventListener(type, function(event) {
    const element = event.target?.closest?.('[' + attribute + ']');
    if (!element) return;
    const action = element.getAttribute(attribute);
    if (Object.hasOwn(handlers, action)) handlers[action](element, event);
  });
}
