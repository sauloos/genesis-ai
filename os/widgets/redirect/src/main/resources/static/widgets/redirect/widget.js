/**
 * Redirect widget — sends the visitor to `targetUrl`. Alone on a page it forwards
 * immediately; next to other widgets it lets the rest of the page show for a moment first.
 * With a `heading` or `message` it is a success card: a tick, the text and a Go now button,
 * and it redirects after `delaySeconds` (default 4). Never redirects in an admin simulation,
 * so the author can still step through the flow.
 */
export function mount(container, widget, ctx) {
  const cfg = widget.config || {};
  const target = cfg.targetUrl;
  if (!target) return;
  const card = !!(cfg.heading || cfg.message);
  if (card) {
    container.classList.add('redirect-card');
    container.setAttribute('role', 'status');
    const add = (cls, text, tag) => { const n = document.createElement(tag || 'div'); n.className = cls; n.textContent = text; container.appendChild(n); return n; };
    add('redirect-tick', '\u2713').setAttribute('aria-hidden', 'true');
    if (cfg.heading) add('redirect-heading', cfg.heading, 'h2');
    if (cfg.message) add('redirect-message', cfg.message, 'p');
    const btn = add('redirect-go', cfg.buttonLabel || 'Continue', 'button');
    btn.type = 'button';
    btn.addEventListener('click', () => { if (!ctx.simulate) window.location.assign(target); });
  }
  if (ctx.simulate) {
    if (!card) container.textContent = 'Redirects to ' + target;
    else container.appendChild(Object.assign(document.createElement('div'), { className: 'redirect-note', textContent: 'Redirects to ' + target }));
    return;
  }
  const go = () => window.location.assign(target);
  if (card) {
    const secs = Number(cfg.delaySeconds);
    setTimeout(go, (secs >= 0 && cfg.delaySeconds !== undefined && cfg.delaySeconds !== '' ? secs : 4) * 1000);
  } else if ((ctx.page?.widgetCount ?? 1) <= 1) go();
  else setTimeout(go, 1500);
}
