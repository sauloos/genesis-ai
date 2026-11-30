/**
 * Genesis Brands extension for the core variantChooser widget.
 * Adds a "Share" icon button to each direction card. Clicking it copies the
 * public share page URL to the clipboard and shows a brief toast.
 *
 * In simulate mode the button is visible but clicking shows an informational
 * message instead of copying.
 *
 * mount(container, widget, ctx, base) — WidgetExtension contract.
 * base(container, widget, ctx) mounts the core chooser; this layer decorates it.
 */

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

/** Show a brief floating toast message anchored to the container. */
function showToast(container, message, isError) {
  const existing = container.querySelector('.vc-share-toast');
  if (existing) existing.remove();
  const toast = el('div', 'vc-share-toast' + (isError ? ' vc-share-toast-error' : ''), message);
  container.appendChild(toast);
  // Trigger fade-in by forcing a reflow before adding the visible class.
  // eslint-disable-next-line no-unused-expressions
  toast.offsetHeight;
  toast.classList.add('vc-share-toast-visible');
  setTimeout(() => {
    toast.classList.remove('vc-share-toast-visible');
    setTimeout(() => toast.remove(), 400);
  }, 2200);
}

/**
 * Walk the rendered cards and inject a share button into each one's action row.
 * Runs after base mounts, retrying briefly in case the DOM is not settled yet.
 */
function injectShareButtons(container, workItemId, simulate) {
  const cards = container.querySelectorAll('.vc-card');
  if (!cards.length) return;

  cards.forEach(card => {
    // The card's key is in data-key (set by the base widget).
    const directionKey = card.dataset.key;
    if (!directionKey) return;
    // Don't add a second button on subsequent renders.
    if (card.querySelector('.vc-share-btn')) return;

    const actionsRow = card.querySelector('.vc-actions');
    if (!actionsRow) return;

    const shareBtn = el('button', 'vc-btn vc-share-btn', '');
    shareBtn.type = 'button';
    shareBtn.setAttribute('aria-label', `Share ${directionKey} direction`);
    shareBtn.title = 'Share this direction';
    // Share icon SVG (inline, no external deps).
    shareBtn.innerHTML =
      '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' +
      '<circle cx="18" cy="5" r="3"/><circle cx="6" cy="12" r="3"/><circle cx="18" cy="19" r="3"/>' +
      '<line x1="8.59" y1="13.51" x2="15.42" y2="17.49"/><line x1="15.41" y1="6.51" x2="8.59" y2="10.49"/>' +
      '</svg><span class="vc-share-btn-label">Share</span>';

    shareBtn.onclick = () => {
      // The chooser marks each card with its work item; a configured one is only the fallback.
      const itemId = card.dataset.item || workItemId;
      if (simulate) {
        showToast(container, 'Share link available once brand directions are ready.', false);
        return;
      }
      if (!itemId) {
        showToast(container, 'Share link not available yet.', true);
        return;
      }
      const url = window.location.origin + '/share/' + encodeURIComponent(itemId) + '/' + encodeURIComponent(directionKey);
      if (navigator.clipboard) {
        navigator.clipboard.writeText(url).then(
          () => showToast(container, 'Link copied!', false),
          () => {
            // Fallback for browsers that reject clipboard write without user gesture.
            fallbackCopy(url);
            showToast(container, 'Link copied!', false);
          }
        );
      } else {
        fallbackCopy(url);
        showToast(container, 'Link copied!', false);
      }
    };

    actionsRow.appendChild(shareBtn);
  });
}

function fallbackCopy(text) {
  const ta = document.createElement('textarea');
  ta.value = text;
  ta.style.position = 'fixed';
  ta.style.opacity = '0';
  document.body.appendChild(ta);
  ta.focus();
  ta.select();
  try { document.execCommand('copy'); } catch (_) { /* silent */ }
  ta.remove();
}

export function mount(container, widget, ctx, base) {
  // Let the core chooser render first, then decorate.
  base(container, widget, ctx);

  const config = widget.config || {};
  const workItemId = config.workItemId || null;

  // The base widget renders asynchronously. We use a MutationObserver so we
  // inject buttons as soon as the cards land in the DOM, without polling.
  let injected = false;
  const tryInject = () => {
    if (injected && container.querySelectorAll('.vc-card').length > 0) return;
    if (container.querySelectorAll('.vc-card').length > 0) {
      injectShareButtons(container, workItemId, !!ctx.simulate);
      injected = true;
    }
  };

  const observer = new MutationObserver(() => tryInject());
  observer.observe(container, { childList: true, subtree: true });
  // Disconnect after the cards are there (or after 10 s).
  const cleanup = setTimeout(() => observer.disconnect(), 10000);
  tryInject();

  // If the base widget re-renders (e.g. simulate mode), re-inject.
  // We watch for the vc-cards container being replaced.
  const cleanupFn = () => {
    clearTimeout(cleanup);
    observer.disconnect();
  };
  container.addEventListener('vc-rerender', cleanupFn, { once: true });
}
