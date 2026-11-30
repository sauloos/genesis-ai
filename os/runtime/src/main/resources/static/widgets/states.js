/*
 * Shared loading / empty / error states for customer widgets (core, imported as '../states.js').
 * Each call replaces the container's children. Styles live in /widgets/host.css (.w-state*).
 */
function node(tag, cls, text) {
  const n = document.createElement(tag);
  n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

export function renderLoading(container, label = 'Loading…') {
  const box = node('div', 'w-state w-state-loading');
  box.setAttribute('role', 'status');
  box.setAttribute('aria-busy', 'true');
  const bars = node('div', 'w-state-skeleton');
  bars.setAttribute('aria-hidden', 'true');
  bars.append(node('span', 'w-state-bar'), node('span', 'w-state-bar w-state-bar-short'));
  box.append(bars, node('span', 'w-state-label', label));
  container.replaceChildren(box);
  return box;
}

export function renderEmpty(container, text) {
  const box = node('div', 'w-state w-state-empty', text);
  box.setAttribute('role', 'status');
  container.replaceChildren(box);
  return box;
}

export function renderError(container, message, onRetry) {
  const box = node('div', 'w-state w-state-error');
  box.setAttribute('role', 'alert');
  box.append(node('span', 'w-state-label', message || 'Something went wrong. Please try again.'));
  if (typeof onRetry === 'function') {
    const retry = node('button', 'w-state-retry', 'Retry');
    retry.type = 'button';
    retry.addEventListener('click', () => onRetry());
    box.append(retry);
  }
  container.replaceChildren(box);
  return box;
}
