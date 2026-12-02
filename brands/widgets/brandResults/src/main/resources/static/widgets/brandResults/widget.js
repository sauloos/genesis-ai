/**
 * Brand Results widget (Genesis Brands) — starts the questionnaire-answers-to-three-directions
 * pipeline for this flow session. While it runs it mounts the core workProgress widget (live steps,
 * estimate, read-back); when that announces `work.done` on the bus (all three directions ready, so
 * they reveal together) it hands over to the core variantChooser widget, which owns comparing,
 * looking inside and choosing. A failure is shown by workProgress with a Contact us link: a client
 * can never start a retry. Blocks the page until a direction is chosen, then advances.
 */
import { saveChoice } from '../journey-choice.js';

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
  let offChosen = null;
  let currentEngagement = null;

  const showError = (message) => {
    container.replaceChildren(el('div', 'br-error', message));
  };

  // The children must not end the page themselves: a pick is not the end (a package comes next), so
  // `next` from a child is swallowed and `complete` waits for "Choose a package". `later` is
  // forwarded, or, when the page has no such outcome, sends the client to Home.
  const childCtx = {
    ...ctx,
    complete: () => {},
    onOutcome: (key) => {
      if (key !== 'later') return;
      const hasLater = Array.isArray(ctx.outcomes) && ctx.outcomes.some(o => o.key === 'later');
      if (hasLater) ctx.onOutcome?.('later');
      else if (!ctx.simulate) window.location.href = '/live/home';
    },
  };

  // Each child is its own widget, never a copy of it: the same modules the loader gives any host.
  const mountChild = async (type, config) => {
    container.replaceChildren();
    const slot = el('div', 'widget-' + type.replace(/[A-Z]/g, c => '-' + c.toLowerCase()));
    container.appendChild(slot);
    const { mountWidget } = await import('/widgets/loader.js');
    await mountWidget(type, slot,
      { id: widget.id, slotKey: widget.slotKey, orderInSlot: widget.orderInSlot, widgetType: type, config }, childCtx);
  };

  const renderDirections = async (engagementId) => {
    currentEngagement = engagementId;
    try {
      await mountChild('variantChooser', {
        workItemId: engagementId, reveal: true, compare: true, allowLater: true, previewOnly: true, lookInside: true,
      });
    } catch (e) {
      showError('We could not show your brand directions. Please reload the page.');
    }
  };

  // A short landing after a pick: saved, then a package, or change it. The chooser owns the heading
  // while choosing; this landing is its own single heading.
  const renderChosen = (p) => {
    saveChoice({ label: p.label });
    ctx.saveContext?.({ chosenDirection: p.key, chosenDirectionLabel: p.label, chosenWorkItemId: p.itemId });
    const wrap = el('div', 'br-chosen');
    wrap.append(el('h2', 'br-heading', 'Your pick is saved'));
    const card = el('div', 'br-chosen-card');
    const colours = (p.palette || []).slice(0, 5);
    if (colours.length) {
      const dots = el('div', 'br-chosen-dots');
      colours.forEach(h => { const s = el('i'); s.style.background = h; dots.appendChild(s); });
      card.appendChild(dots);
    }
    const name = el('b', 'br-chosen-name', p.label || 'Your direction');
    card.appendChild(name);
    if (p.tagline) {
      const tag = el('span', 'br-chosen-tag', `“${p.tagline}”`);
      if (p.font && /^[A-Za-z0-9 ]{2,40}$/.test(p.font)) tag.style.fontFamily = `"${p.font}", Georgia, serif`;
      card.appendChild(tag);
    }
    wrap.append(card, el('p', 'br-status', 'A package comes next. Nothing is charged yet, and you can change your pick until you pay.'));
    const actions = el('div', 'br-chosen-actions');
    const next = el('button', 'br-btn br-btn-primary', 'Choose a package');
    next.type = 'button';
    next.onclick = () => { ctx.complete?.(); ctx.onOutcome?.('next'); };
    const change = el('button', 'br-btn', 'Change my pick');
    change.type = 'button';
    change.onclick = () => { renderDirections(currentEngagement || p.itemId); };
    actions.append(next, change);
    wrap.appendChild(actions);
    container.replaceChildren(wrap);
  };

  if (ctx.bus) {
    offChosen = ctx.bus.on('variant.chosen', (p) => { if (p) renderChosen(p); });
  }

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
    // admin preview shows the chooser's own simulated directions (look inside, compare, confirm and
    // the pick-saved landing all work); workProgress has its own preview.
    renderDirections('simulate');
    return () => offChosen?.();
  }
  start();
  return () => { off?.(); offChosen?.(); };
}
