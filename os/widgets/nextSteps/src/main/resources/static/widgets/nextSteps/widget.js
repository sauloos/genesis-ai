// Next steps: the few things the client should do next. Reads GET /api/client/next-steps.
import { getJson, bindBus } from '../client-data.js';
import { renderLoading, renderEmpty, renderError } from '../states.js';

const SAMPLE = [
  { id: 's1', title: 'Choose your direction', body: 'Your brand is ready. Pick the option that feels right.', ctaLabel: 'See your directions', ctaUrl: '#', kind: 'brand' },
  { id: 's2', title: '1 decision is waiting for you', body: 'Look over what is ready and approve it.', ctaLabel: 'Open your inbox', ctaUrl: '#', kind: 'decision' },
  { id: 's3', title: 'Download your brand book', body: 'Your logo, colours, fonts and words in one place.', ctaLabel: 'Open your brand', ctaUrl: '#', kind: 'brand' },
];

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

// Only same-site paths are followed from server data.
function safeUrl(u) {
  return typeof u === 'string' && /^\/(?!\/)/.test(u) ? u : null;
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const heading = (typeof cfg.heading === 'string' && cfg.heading.trim()) || "What's next";
  const parsed = parseInt(cfg.limit, 10);
  const limit = Number.isFinite(parsed) ? Math.min(Math.max(parsed, 1), 10) : 3;

  container.classList.add('nsteps-panel');
  container.innerHTML = '';
  container.appendChild(el('h2', 'nsteps-heading', heading));
  const body = el('div', 'nsteps-body');
  container.appendChild(body);

  function render(steps) {
    body.innerHTML = '';
    if (!steps || !steps.length) {
      renderEmpty(body, "You're all caught up.");
      return;
    }
    const list = el('ol', 'nsteps-list');
    steps.forEach(s => {
      const li = el('li', 'nsteps-item');
      const text = el('div', 'nsteps-text');
      text.appendChild(el('div', 'nsteps-title', s.title || ''));
      if (s.body) text.appendChild(el('div', 'nsteps-note', s.body));
      li.appendChild(text);
      const url = safeUrl(s.ctaUrl);
      if (s.ctaLabel && url) {
        const a = el('a', 'nsteps-cta', s.ctaLabel);
        a.href = ctx.simulate ? '#' : url;
        if (ctx.simulate) a.addEventListener('click', e => e.preventDefault());
        li.appendChild(a);
      }
      list.appendChild(li);
    });
    body.appendChild(list);
  }

  if (ctx.simulate) { render(SAMPLE.slice(0, limit)); return; }

  async function load() {
    try {
      render(await getJson(`/api/client/next-steps?limit=${limit}`));
    } catch (err) {
      if (err.status === 401) { renderEmpty(body, 'Sign in to see your next steps.'); return; }
      if (!body.querySelector('.nsteps-list, .w-state-empty')) renderError(body, 'Could not load your next steps right now.', () => { renderLoading(body); load(); });
    }
  }

  renderLoading(body);
  bindBus(ctx.bus);
  if (ctx.bus) ctx.bus.on('decisions.changed', () => { if (container.isConnected) load(); });
  await load();
}
