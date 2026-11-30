import { fetchEngagementDetail, findDirectionOutput, submitRegeneration, pollRegeneration, renderApprovalGate, openPendingDraft }
  from '/agent-views/_shared/regenerate.js';

function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

export async function mount(container, agent, ctx) {
  container.className = 'av-view';
  container.innerHTML = '<div class="av-value">Loading current logo…</div>';

  let detail, dir;
  try {
    detail = await fetchEngagementDetail(agent.engagementId);
    dir = findDirectionOutput(detail, agent.direction);
  } catch (err) {
    container.innerHTML = `<div class="av-error">Could not load current output: ${esc(err.message)}</div>`;
    return;
  }
  if (!dir || !dir.logo) {
    container.innerHTML = '<div class="av-value">No logo generated yet for this direction.</div>';
    return;
  }

  render(container, agent, ctx, dir.logo);
}

function renderFields(el, logo) {
  let preview = '<div class="av-value">No preview available.</div>';
  if (logo.method === 'SVG_CONCEPT' && logo.svgMarkup) {
    preview = `<div class="av-logo-svg">${logo.svgMarkup}</div>`;
  } else if (logo.imageUrl) {
    preview = `<img class="av-logo-image" src="${esc(logo.imageUrl)}" alt="Logo preview">`;
  }
  const symbol = logo.symbolImageUrl
    ? `<div class="av-section"><div class="av-label">Symbol</div><img class="av-logo-image av-logo-symbol" src="${esc(logo.symbolImageUrl)}" alt="Logo symbol"></div>`
    : '';

  el.innerHTML = `
    <div class="av-section"><div class="av-label">Logo</div>${preview}</div>
    ${symbol}
    <div class="av-section"><div class="av-label">Concept</div><div class="av-value">${esc(logo.conceptDescription)}</div></div>
    <div class="av-section"><div class="av-label">Symbolism</div><div class="av-value">${esc(logo.symbolism)}</div></div>
  `;
}

function render(container, agent, ctx, logo) {
  container.innerHTML = `
    <div class="av-fields"></div>
    <div class="av-cascade">Regenerating your logo will also update your Playbook, Brand Book, and Logo package.</div>
    <div class="av-section">
      <div class="av-label">Feedback for this regeneration (optional)</div>
      <textarea class="av-feedback" placeholder="e.g. Simplify the mark, less literal…"></textarea>
    </div>
    <div class="av-footer">
      <button class="av-submit" type="button">Regenerate</button>
      <span class="av-status"></span>
    </div>
  `;
  renderFields(container.querySelector('.av-fields'), logo);
  wireSubmit(container, agent, ctx);
}

function wireSubmit(container, agent, ctx) {
  const button = container.querySelector('.av-submit');
  const status = container.querySelector('.av-status');
  const feedback = container.querySelector('.av-feedback');
  openPendingDraft(agent.engagementId, agent.agentId, agent.direction, button, status);

  button.onclick = async () => {
    button.disabled = true;
    status.textContent = 'Queuing…';
    container.querySelector('.av-error')?.remove();
    try {
      const queued = await submitRegeneration(agent.engagementId, agent.agentId, agent.direction, feedback.value.trim());
      const job = await pollRegeneration(agent.engagementId, queued.id, (j) => {
        status.textContent = j.status === 'RUNNING' ? 'Regenerating…' : 'Queued…';
      });
      renderApprovalGate(container, {
        engagementId: agent.engagementId,
        job,
        renderDraft: (el, draft) => renderFields(el, draft.logo),
        onApprove: async () => {
          ctx.onAssetGenerated?.();
          const detail = await fetchEngagementDetail(agent.engagementId);
          const dir = findDirectionOutput(detail, agent.direction);
          render(container, agent, ctx, dir.logo);
        },
        onDiscard: async () => {
          const detail = await fetchEngagementDetail(agent.engagementId);
          const dir = findDirectionOutput(detail, agent.direction);
          render(container, agent, ctx, dir.logo);
        },
      });
    } catch (err) {
      button.disabled = false;
      status.textContent = '';
      const errEl = document.createElement('div');
      errEl.className = 'av-error';
      errEl.textContent = err.message || 'Regeneration failed.';
      container.querySelector('.av-footer').after(errEl);
    }
  };
}
