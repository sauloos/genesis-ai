const HEADERS = { 'X-Api-Key': 'genesis-ai-key' };

function esc(s) {
  if (!s) return '';
  return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

/**
 * Resolves the one (engagementId, direction) slot this client's agent cards act on: the
 * most recent unlocked, finished work item with a chosen variant. Live Dashboard always has
 * an owning Engagement to fall back on (unlike Playground), so each agent's view module
 * never needs a brief/questionnaire form — just this slot. Sourced from the core
 * ClientWorkspaceProvider SPI (/api/client/workspace), not a genesis-brands endpoint
 * directly — this widget is core and must not know what a "work item" is made of.
 */
async function resolveTarget() {
  const res = await fetch('/api/client/workspace', { headers: HEADERS });
  if (!res.ok) throw new Error(String(res.status));
  const items = await res.json();
  // The provider flags the newest delivered item `current`; regeneration targets that one.
  // A provider that does not set it falls back to the first (newest) eligible item.
  const eligible = items.filter(i => i.unlocked && (i.variants || []).some(v => v.chosen));
  const item = eligible.find(i => i.current) || eligible[0];
  if (!item) return null;
  return { engagementId: item.id, direction: item.variants.find(v => v.chosen).key };
}

function openAgentDialog(agentId, displayName, target, ctx, opener) {
  const titleId = `da-title-${agentId}-${Date.now()}`;
  const backdrop = document.createElement('div');
  backdrop.className = 'da-dialog-backdrop';
  backdrop.innerHTML = `
    <div class="da-dialog" role="dialog" aria-modal="true" aria-labelledby="${titleId}" tabindex="-1">
      <div class="da-dialog-header">
        <div class="da-dialog-title" id="${titleId}">${esc(displayName)}</div>
        <button class="da-dialog-close" type="button" aria-label="Close">&times;</button>
      </div>
      <div class="da-dialog-body"><div class="da-dialog-body-inner"></div></div>
    </div>
  `;
  document.body.appendChild(backdrop);
  backdrop.classList.add('open');

  const dialog = backdrop.querySelector('.da-dialog');
  const onKey = (e) => {
    if (e.key === 'Escape') { e.stopPropagation(); close(); return; }
    if (e.key !== 'Tab') return;
    const f = [...dialog.querySelectorAll('button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])')]
      .filter(n => !n.disabled && n.offsetParent !== null);
    if (!f.length) { e.preventDefault(); dialog.focus(); return; }
    const first = f[0], last = f[f.length - 1];
    if (e.shiftKey && (document.activeElement === first || document.activeElement === dialog)) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  };
  let closed = false;
  function close() {
    if (closed) return;
    closed = true;
    document.removeEventListener('keydown', onKey, true);
    backdrop.remove();
    if (opener && opener.isConnected) opener.focus();
  }
  document.addEventListener('keydown', onKey, true);
  backdrop.querySelector('.da-dialog-close').onclick = close;
  backdrop.querySelector('.da-dialog-close').focus();
  backdrop.onclick = (e) => { if (e.target === backdrop) close(); };

  import('/widgets/agent-loader.js').then(({ mountAgentLiveView }) => {
    // Pass the inner div, not .da-dialog-body itself — every agent view module does
    // `container.className = '...'` on mount, which would otherwise wipe the shell's
    // own scroll/flex class and silently break scrolling for longer content.
    mountAgentLiveView(agentId, backdrop.querySelector('.da-dialog-body-inner'),
      { agentId, engagementId: target.engagementId, direction: target.direction },
      {
        simulate: ctx.simulate,
        onClose: close,
        onAssetGenerated: () => window.dispatchEvent(new CustomEvent('genesis:assets-updated')),
      });
  });
}

export async function mount(container, widget, ctx) {
  container.classList.add('da-panel');
  container.innerHTML = `
    <div class="da-panel-label">Brand Agents</div>
    <div class="da-list"><div class="da-empty">Loading…</div></div>
  `;
  const listEl = container.querySelector('.da-list');

  try {
    const [agentsRes, target] = await Promise.all([
      fetch('/api/agents/live-view', { headers: HEADERS }),
      resolveTarget(),
    ]);
    if (!agentsRes.ok) throw new Error(String(agentsRes.status));
    // An agent with no live view (e.g. a standing-only agent, surfaced by agentSubscriptions)
    // has nothing to open here.
    const agents = (await agentsRes.json()).filter(a => a.hasLiveView);
    if (agents.length === 0) {
      listEl.innerHTML = '<div class="da-empty">No agents available yet.</div>';
      return;
    }

    listEl.innerHTML = '';
    agents.forEach(a => {
      const clickable = a.hasLiveView && (!a.requiresEngagementContext || !!target);
      const name = a.customerLabel || a.displayName;
      const desc = a.customerDescription || a.description;
      const card = document.createElement('button');
      card.type = 'button';
      card.className = clickable ? 'da-card clickable' : 'da-card';
      card.innerHTML = `
        <span class="da-name">${esc(name)}</span>
        <span class="da-desc">${esc(desc)}</span>
        ${clickable ? '' : '<span class="da-badge">Available once your brand is ready</span>'}
      `;
      if (clickable) {
        card.onclick = () => openAgentDialog(a.agentId, name, target || {}, ctx || {}, card);
      } else {
        card.disabled = true;
      }
      listEl.appendChild(card);
    });
  } catch (err) {
    listEl.innerHTML = '<div class="da-empty">Could not load agents right now.</div>';
  }
}
