// Next steps: the few things most worth doing next, as cards, and a few more ideas behind
// "Show more". Reads GET /api/client/next-steps; every module adds its own steps server-side.
import { getJson, bindBus } from '../client-data.js';
import { renderLoading, renderEmpty, renderError } from '../states.js';

const SAMPLE = [
  { id: 's1', tag: 'Free in your kit', title: 'Your 250 business cards are waiting', body: 'We design it in your brand and check every proof before it goes to print.', value: 'Already paid for', ctaLabel: 'Design it', ctaUrl: '#', kind: 'product' },
  { id: 's2', tag: 'Your creative director', title: 'Plan your next launch', body: 'Talk through a launch, a new product name or a campaign idea. It knows your brand, your words and your colours.', ctaLabel: 'Start a chat', ctaUrl: '#', kind: 'consultant' },
  { id: 's3', tag: 'Worth a second look', title: 'Your apron design has an open note', body: 'Our design check flagged something it could not settle. Look at it and refine it in one round.', value: '1 refine included', ctaLabel: 'Refine it', ctaUrl: '#', kind: 'product' },
  { id: 's4', title: 'Make something for the holidays', body: 'A new product design for the holidays, in your brand.', ctaLabel: 'Ask for a design', ctaUrl: '#', kind: 'product' },
  { id: 's5', title: 'Order your printed brand book', body: 'A hardcover copy of your brand book, made from your PDF.', ctaLabel: 'See the book', ctaUrl: '#', kind: 'product' },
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

function count(v, dflt, min, max) {
  const n = parseInt(v, 10);
  return Number.isFinite(n) ? Math.min(Math.max(n, min), max) : dflt;
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const heading = (typeof cfg.heading === 'string' && cfg.heading.trim()) || "What's next";
  const limit = count(cfg.limit, 3, 1, 10);
  const more = count(cfg.more, 3, 0, 10);
  let open = false;

  container.classList.add('nsteps-panel');
  container.innerHTML = '';
  container.appendChild(el('h2', 'nsteps-heading', heading));
  const body = el('div', 'nsteps-body');
  container.appendChild(body);

  // The button: emits the step's page topic first (e.g. open the Consultant drawer), else follows the link.
  function cta(s, cls) {
    const url = safeUrl(s.ctaUrl);
    const topic = typeof s.ctaTopic === 'string' && s.ctaTopic ? s.ctaTopic : null;
    if (!s.ctaLabel || !(url || topic)) return null;
    const a = el('a', cls, s.ctaLabel);
    a.href = ctx.simulate || !url ? '#' : url;
    a.addEventListener('click', e => {
      if (ctx.simulate) { e.preventDefault(); return; }
      if (topic && ctx.bus) {
        const p = { handled: false };
        ctx.bus.emit(topic, p);
        if (p.handled) { e.preventDefault(); return; }
      }
      if (!url) e.preventDefault();
    });
    return a;
  }

  function card(s) {
    const li = el('li', 'nsteps-card');
    if (s.kind) li.dataset.kind = s.kind;
    if (s.tag) li.appendChild(el('span', 'nsteps-tag', s.tag));
    li.appendChild(el('h3', 'nsteps-title', s.title || ''));
    if (s.body) li.appendChild(el('p', 'nsteps-note', s.body));
    if (s.value) li.appendChild(el('span', 'nsteps-value', s.value));
    const b = cta(s, 'nsteps-cta nsteps-cta-primary');
    if (b) li.appendChild(b);
    return li;
  }

  function row(s) {
    const li = el('li', 'nsteps-item');
    const text = el('div', 'nsteps-text');
    text.appendChild(el('div', 'nsteps-row-title', s.title || ''));
    if (s.body) text.appendChild(el('div', 'nsteps-row-note', s.body));
    li.appendChild(text);
    const b = cta(s, 'nsteps-cta');
    if (b) li.appendChild(b);
    return li;
  }

  function render(steps) {
    body.innerHTML = '';
    if (!steps || !steps.length) {
      renderEmpty(body, "You're all caught up.");
      return;
    }
    const top = steps.slice(0, limit);
    const rest = steps.slice(limit, limit + more);
    const cards = el('ol', 'nsteps-cards');
    top.forEach(s => cards.appendChild(card(s)));
    body.appendChild(cards);

    // Dot indicators for the phone swipe carousel (CSS hides them on desktop).
    if (top.length > 1) {
      const dots = el('div', 'nsteps-dots');
      dots.setAttribute('aria-hidden', 'true');
      top.forEach((_, i) => dots.appendChild(el('span', i === 0 ? 'nsteps-dot active' : 'nsteps-dot')));
      body.appendChild(dots);
      let frame = 0;
      cards.addEventListener('scroll', () => {
        cancelAnimationFrame(frame);
        frame = requestAnimationFrame(() => {
          const perCard = top.length ? cards.scrollWidth / top.length : 1;
          const idx = Math.min(top.length - 1, Math.round(cards.scrollLeft / perCard));
          dots.querySelectorAll('.nsteps-dot').forEach((d, i) => d.classList.toggle('active', i === idx));
        });
      }, { passive: true });
    }

    if (!rest.length) return;
    const list = el('ul', 'nsteps-list');
    list.id = `nsteps-more-${(widget && widget.id) || 'w'}`;
    rest.forEach(s => list.appendChild(row(s)));
    list.hidden = !open;
    const toggle = el('button', 'nsteps-toggle');
    toggle.type = 'button';
    toggle.setAttribute('aria-controls', list.id);
    const label = () => {
      toggle.textContent = open ? 'Show less' : rest.length === 1 ? 'Show 1 more idea' : `Show ${rest.length} more ideas`;
      toggle.setAttribute('aria-expanded', open ? 'true' : 'false');
    };
    label();
    toggle.addEventListener('click', () => { open = !open; list.hidden = !open; label(); });
    body.appendChild(list);
    body.appendChild(toggle);
  }

  if (ctx.simulate) { render(SAMPLE.slice(0, limit + more)); return; }

  async function load() {
    try {
      render(await getJson(`/api/client/next-steps?limit=${limit + more}`));
    } catch (err) {
      if (err.status === 401) { renderEmpty(body, 'Sign in to see your next steps.'); return; }
      if (!body.querySelector('.nsteps-cards, .w-state-empty')) renderError(body, 'Could not load your next steps right now.', () => { renderLoading(body); load(); });
    }
  }

  renderLoading(body);
  bindBus(ctx.bus);
  if (ctx.bus) ctx.bus.on('decisions.changed', () => { if (container.isConnected) load(); });
  await load();
}
