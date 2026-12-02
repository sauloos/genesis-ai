/**
 * Brand Results widget (Genesis Brands) — starts the questionnaire-answers-to-three-directions
 * pipeline for this flow session. While it runs it mounts the core workProgress widget (live steps,
 * estimate, read-back); when that announces `work.done` on the bus (all three directions ready, so
 * they reveal together) it hands over to the core variantChooser widget, which owns comparing,
 * looking inside and choosing. A failure is shown by workProgress with a Contact us link: a client
 * can never start a retry. Blocks the page until a direction is chosen, then advances.
 */
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

export function mount(container, widget, ctx) {
  ctx.requireCompletion?.();
  let off = null;

  const showError = (message) => {
    container.replaceChildren(el('div', 'br-error', message));
  };

  // Each child is its own widget, never a copy of it: the same modules the loader gives any host.
  const mountChild = async (type, config) => {
    container.replaceChildren();
    const slot = el('div', 'widget-' + type.replace(/[A-Z]/g, c => '-' + c.toLowerCase()));
    container.appendChild(slot);
    const { mountWidget } = await import('/widgets/loader.js');
    await mountWidget(type, slot,
      { id: widget.id, slotKey: widget.slotKey, orderInSlot: widget.orderInSlot, widgetType: type, config }, ctx);
  };

  const renderDirections = async (engagementId) => {
    try {
      await mountChild('variantChooser', { workItemId: engagementId });
    } catch (e) {
      showError('We could not show your brand directions. Please reload the page.');
    }
  };

  const renderProgress = async (engagementId) => {
    try {
      if (ctx.bus) {
        off = ctx.bus.on('work.done', (p) => {
          if (p && p.id && p.id !== engagementId) return;
          off?.();
          renderDirections(engagementId);
        });
      }
      await mountChild('workProgress', { workItemId: engagementId });
    } catch (e) {
      showError('We could not show your progress. Please reload the page.');
    }
  };

  const start = async () => {
    container.replaceChildren(el('div', 'br-status', 'Getting started…'));
    try {
      const res = await fetch(
        `/api/public/brand-results/flow-sessions/${ctx.session?.token}/widgets/${widget.id}/start`,
        { method: 'POST', headers: HEADERS });
      if (!res.ok) {
        // The server's plain customer message (for example the free-run limit), when it sent one.
        let message = null;
        try { message = (await res.json()).message; } catch (_) { /* no body */ }
        showError(message || 'We could not start your brand. Please reload the page.');
        return;
      }
      renderProgress((await res.json()).engagementId);
    } catch (e) {
      showError('We could not start your brand. Please reload the page.');
    }
  };

  if (ctx.simulate) {
    // The pipeline needs a real, signed-in session, which simulated sessions never have, so the
    // admin preview shows the progress widget's own simulated run instead.
    mountChild('workProgress', {}).catch(() => showError('Progress preview is not available.'));
    return;
  }
  start();
  return () => off?.();
}
