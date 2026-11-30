/**
 * Choosing or switching a work item's variant from anywhere on a page (the in-page chooser, the
 * drawer, the brand kit's alternates shelf). A choice changes what every widget shows and the
 * client's own theme, so the page reloads after it. A switch leaves an Undo toast that survives
 * that reload (sessionStorage, one minute); showPendingUndo() renders it on the next page.
 */
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };
const UNDO_KEY = 'vc-undo';
const UNDO_TTL_MS = 60_000;

function loadCss() {
  if (document.querySelector('link[data-vc-switch]')) return;
  const link = document.createElement('link');
  link.rel = 'stylesheet';
  link.href = '/widgets/variantChooser/switch.css';
  link.dataset.vcSwitch = '';
  document.head.appendChild(link);
}

async function post(itemId, key) {
  const res = await fetch(`/api/client/workspace/${encodeURIComponent(itemId)}/variants/${encodeURIComponent(key)}/choose`,
    { method: 'POST', headers: HEADERS });
  if (!res.ok) {
    const err = new Error('choose failed');
    err.status = res.status;
    throw err;
  }
}

/** A same-site path ("/live/deliverables"), or null: never another origin. */
function safePath(url) {
  return typeof url === 'string' && /^\/(?!\/)[^\s\\]*$/.test(url.trim()) ? url.trim() : null;
}

/**
 * Chooses key for itemId, then reloads, or goes to `then` (a same-site path) when given. When it
 * replaces another choice (previous), the next page offers Undo. Throws on failure (err.status
 * 409 when the package allows no switch).
 */
export async function chooseVariant(itemId, key, { previous, label, previousLabel, then } = {}) {
  await post(itemId, key);
  if (previous && previous.toUpperCase() !== key.toUpperCase()) {
    try {
      sessionStorage.setItem(UNDO_KEY, JSON.stringify({ itemId, previous, label, previousLabel, at: Date.now() }));
    } catch (_) { /* no storage: the switch still happened, just without Undo */ }
  }
  const next = safePath(then);
  if (next && next !== location.pathname) location.assign(next);
  else location.reload();
}

/** Shows the Undo toast for a switch made just before this page loaded, once. */
export function showPendingUndo() {
  let pending = null;
  try {
    pending = JSON.parse(sessionStorage.getItem(UNDO_KEY) || 'null');
    sessionStorage.removeItem(UNDO_KEY);
  } catch (_) { return; }
  if (!pending || !pending.itemId || !pending.previous || Date.now() - (pending.at || 0) > UNDO_TTL_MS) return;
  loadCss();
  const toast = document.createElement('div');
  toast.className = 'vc-toast';
  toast.setAttribute('role', 'status');
  const text = document.createElement('span');
  text.textContent = `Your brand now follows ${pending.label || 'the new direction'}.`;
  const undo = document.createElement('button');
  undo.type = 'button';
  undo.className = 'vc-toast-btn';
  undo.textContent = 'Undo';
  const close = document.createElement('button');
  close.type = 'button';
  close.className = 'vc-toast-close';
  close.setAttribute('aria-label', 'Dismiss');
  close.textContent = '×';
  const dismiss = () => toast.remove();
  const timer = setTimeout(dismiss, 12_000);
  close.onclick = () => { clearTimeout(timer); dismiss(); };
  undo.onclick = async () => {
    clearTimeout(timer);
    undo.disabled = true;
    try {
      await post(pending.itemId, pending.previous);
      location.reload();
    } catch (_) {
      undo.disabled = false;
      text.textContent = 'We could not switch back. Try again.';
    }
  };
  toast.append(text, undo, close);
  document.body.appendChild(toast);
}
