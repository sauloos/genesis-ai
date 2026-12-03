// My products: the client's products on a shelf, a drawer per product, and ideas from their logo.
//   shelf  -> status chips (All / Included / Drafts / Ordered) -> product cards -> "Add a product"
//   ideas  -> the logo laid on product photos the client has no product for yet -> "Make it"
//   drawer -> photos and sides, artwork per side, what it was made from, order (resourceStudio)
// Backed by /api/client/products and /api/client/resources (os/fulfilment). Ordering mounts the
// resourceStudio widget in the drawer through ctx.mountWidget, never imports it. Listens for bus
// `resource.updated` / `order.placed`; "Ask about this" emits `consultant.open` with a prompt and
// the product's artwork as the asset. Answers 'product.available' {available}, 'product.create'
// {templateId, name}, 'product.withLogo' {version, label, colourway, imageUrl} (the catalogue with that
// logo version pinned for the designer) and 'product.open' {id} (sets handled), and opens ?make=<templateId> or
// ?open=<productId> on mount, so the catalogue and Consultant cards can send clients here.
// A Consultant card link to this page's ?open= opens the product in place ('consultant.link');
// a confirmed product card ('consultant.action.done', type product) reloads the shelf.
// Simulate mode (admin preview) shows sample products and sends nothing.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const FILTERS = [
  { key: 'all', label: 'All', test: () => true },
  { key: 'included', label: 'Included', test: p => p.status === 'INCLUDED' },
  { key: 'drafts', label: 'Drafts', test: p => p.status === 'DRAFT' },
  { key: 'ordered', label: 'Ordered', test: p => p.status === 'ORDERED' },
];
const STATUS = {
  INCLUDED: { label: 'Included', tone: 'ok' },
  DRAFT: { label: 'Draft', tone: 'warn' },
  READY: { label: 'Ready', tone: 'info' },
  ORDERED: { label: 'Ordered', tone: 'plain' },
  RETIRED: { label: 'Retired', tone: 'plain' },
};
const KIT_NAMES = { logo: 'Logo', colours: 'Colours', typography: 'Typography', words: 'Words' };
const IMG_ICON = '<svg viewBox="0 0 24 24" width="28" height="28" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.5"><rect x="3" y="4" width="18" height="16" rx="2"/><circle cx="9" cy="10" r="2"/><path d="m21 17-5-5-9 8"/></svg>';

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}
function button(text, cls, onclick) {
  const b = el('button', cls, text);
  b.type = 'button';
  if (onclick) b.addEventListener('click', onclick);
  return b;
}
const money = m => {
  try { return new Intl.NumberFormat(undefined, { style: 'currency', currency: m.currency || 'USD' }).format(Number(m.amount)); }
  catch (_) { return `${m.amount} ${m.currency || ''}`.trim(); }
};
const cap = s => (s ? s.charAt(0).toUpperCase() + s.slice(1) : s);
const sidesText = sides => (!sides || sides.length < 2 ? 'One side' : cap(sides.join(' and ')));

// Images need the key header, so they are fetched once per URL and shown as object URLs.
function imageCache() {
  const cache = new Map();
  return {
    get(url) {
      if (!cache.has(url)) {
        const pending = fetch(url, { headers: HEADERS })
          .then(r => (r.ok ? r.blob() : null))
          .then(b => (b ? URL.createObjectURL(b) : null))
          .catch(() => null)
          .then(u => { if (!u && cache.get(url) === pending) cache.delete(url); return u; });
        cache.set(url, pending);
      }
      return cache.get(url);
    },
    clear() { cache.forEach(p => p.then(u => { if (u) URL.revokeObjectURL(u); })); cache.clear(); },
  };
}

function paint(box, url, images, simulate, alt) {
  box.innerHTML = IMG_ICON;
  if (!url || simulate) return;
  images.get(url).then(u => {
    if (!u || !box.isConnected) return;
    const img = document.createElement('img');
    img.src = u;
    img.alt = alt || '';
    box.innerHTML = '';
    box.appendChild(img);
  });
}

function startDownload(url, filename) {
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  a.remove();
}

// ── Sample data for simulate mode ──────────────────────────────────────────────────────

function sample() {
  const base = { templateId: 't', category: 'stationery', artworkAssetId: 'a', previewUrl: null, photos: [], options: {}, retiredAt: null };
  const usages = (logoCurrent = true) => [
    { item: 'logo', version: 'v', current: logoCurrent }, { item: 'colours', version: 'v', current: true },
    { item: 'typography', version: 'v', current: true },
  ];
  return {
    products: [
      { ...base, id: 's1', name: 'Business card', templateName: 'Business card', status: 'INCLUDED', sides: ['front', 'back'],
        files: [{ key: 'print-pdf-front', mime: 'application/pdf' }, { key: 'print-pdf-back', mime: 'application/pdf' }],
        freeQty: 250, usages: usages(), outdated: false },
      { ...base, id: 's2', name: 'Tote bag', templateName: 'Tote bag', status: 'DRAFT', sides: ['front'],
        files: [{ key: 'png', mime: 'image/png' }], freeQty: 0, usages: usages(false), outdated: true },
      { ...base, id: 's3', name: 'Letterhead', templateName: 'Letterhead', status: 'ORDERED', sides: ['front'],
        files: [{ key: 'pdf', mime: 'application/pdf' }], freeQty: 0, usages: usages(), outdated: false },
    ],
    ideas: [
      { templateId: 'i1', name: 'Mug', category: 'merch', imageUrl: null },
      { templateId: 'i2', name: 'Cap', category: 'merch', imageUrl: null },
      { templateId: 'i3', name: 'Round sticker', category: 'stickers', imageUrl: null },
    ],
    allowance: { designsRemaining: 4, designsPerMonth: 5, enforced: true, credit: [] },
  };
}

// ── Widget ──────────────────────────────────────────────────────────────────────────────

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const simulate = !!ctx.simulate;
  const title = typeof cfg.title === 'string' ? cfg.title : 'My products';
  const showIdeas = !(cfg.showIdeas === false || cfg.showIdeas === 'false');
  const catalogueUrl = typeof cfg.catalogueUrl === 'string' ? cfg.catalogueUrl.trim() : '';
  const ordersUrl = typeof cfg.ordersUrl === 'string' && cfg.ordersUrl ? cfg.ordersUrl : '/live/orders';
  // limit: show only the newest N on the shelf, with a link to the full list (seeAllUrl).
  const limit = Math.max(0, parseInt(cfg.limit, 10) || 0);
  const seeAllUrl = typeof cfg.seeAllUrl === 'string' && cfg.seeAllUrl.trim().startsWith('/') ? cfg.seeAllUrl.trim() : '';
  const seeAllLabel = (typeof cfg.seeAllLabel === 'string' && cfg.seeAllLabel.trim()) || 'See all in Brand kit';
  // hidden: draw nothing; the widget only answers 'product.create' / 'product.open' for other widgets
  // on the page (the Shop page), so "Make it mine" opens the creation drawer there.
  const hostOnly = cfg.hostOnly === true || cfg.hostOnly === 'true';
  const images = imageCache();
  const st = {
    filter: FILTERS.some(f => f.key === cfg.defaultFilter) ? cfg.defaultFilter : 'all',
    products: [], retired: [], showRetired: false, ideas: [], allowance: null, loaded: false, error: null,
    consultant: false,
  };

  container.classList.add('mp-root');
  container.innerHTML = '';
  const head = el('div', 'mp-head');
  if (title) head.appendChild(el('h2', 'mp-title', title));
  const chips = el('div', 'mp-chips');
  chips.setAttribute('role', 'group');
  chips.setAttribute('aria-label', 'Show products');
  head.appendChild(chips);
  const shelf = el('div', 'mp-grid');
  const live = el('p', 'mp-live');
  live.setAttribute('role', 'status');
  const footer = el('div', 'mp-footer');
  const ideasBox = el('section', 'mp-ideas');
  const brandNote = el('div', 'mp-notice mp-brand-changed');
  brandNote.hidden = true;
  container.append(head, live, brandNote, shelf, footer, ideasBox);
  if (hostOnly) container.hidden = true;

  if (ctx.bus) {
    const probe = { available: false };
    ctx.bus.emit('consultant.available', probe);
    st.consultant = !!probe.available;
  }
  const ask = (prompt, p) => {
    if (!ctx.bus) return;
    const payload = { handled: false, prompt };
    if (p && p.artworkAssetId) payload.asset = { id: p.artworkAssetId, label: p.name };
    ctx.bus.emit('consultant.open', payload);
    if (!payload.handled) live.textContent = 'The Consultant is not available on this page.';
  };

  async function getJson(url, fallback) {
    try {
      const r = await fetch(url, { headers: HEADERS });
      return r.ok ? await r.json() : fallback;
    } catch (_) { return fallback; }
  }

  async function load() {
    if (simulate) {
      Object.assign(st, sample(), { loaded: true });
      render();
      return;
    }
    const [products, ideas, allowance] = await Promise.all([
      fetch('/api/client/products' + (st.showRetired ? '?all=true' : ''), { headers: HEADERS })
        .then(r => (r.ok ? r.json() : Promise.reject(r))).catch(() => null),
      showIdeas && !hostOnly ? getJson('/api/client/products/ideas', []) : Promise.resolve([]),
      getJson('/api/client/resources/allowance', null),
    ]);
    st.loaded = true;
    st.error = products ? null : 'Your products could not be loaded. Try again in a moment.';
    const all = Array.isArray(products) ? products : [];
    st.products = all.filter(p => p.status !== 'RETIRED');
    st.retired = all.filter(p => p.status === 'RETIRED');
    st.ideas = Array.isArray(ideas) ? ideas : [];
    st.allowance = allowance;
    render();
  }

  // ── Shelf ────────────────────────────────────────────────────────────────────────────
  function render() {
    renderChips();
    shelf.innerHTML = '';
    footer.innerHTML = '';
    if (!st.loaded) { shelf.appendChild(el('p', 'mp-muted', 'Loading your products…')); return; }
    if (st.error) {
      const p = el('p', 'mp-error', st.error);
      p.setAttribute('role', 'alert');
      shelf.appendChild(p);
      return;
    }
    renderBrandNote();
    const f = FILTERS.find(x => x.key === st.filter);
    const matching = st.products.filter(f.test);
    const shown = limit ? matching.slice(0, limit) : matching;
    shown.forEach(p => shelf.appendChild(card(p)));
    if (st.filter === 'all') shelf.appendChild(addCard());
    else if (!shown.length) shelf.appendChild(el('p', 'mp-muted mp-empty', `No ${f.label.toLowerCase()} products yet.`));
    if (seeAllUrl && st.products.length) {
      const a = el('a', 'mp-link mp-see-all', seeAllLabel);
      a.href = seeAllUrl;
      footer.appendChild(a);
    }
    if (!simulate && !limit) {
      const t = button(st.showRetired ? 'Hide retired products' : 'Show retired products', 'mp-link', () => {
        st.showRetired = !st.showRetired;
        load();
      });
      footer.appendChild(t);
      if (st.showRetired) {
        if (!st.retired.length) footer.appendChild(el('p', 'mp-muted', 'Nothing retired.'));
        else {
          const g = el('div', 'mp-grid mp-grid-retired');
          st.retired.forEach(p => g.appendChild(card(p)));
          footer.appendChild(g);
        }
      }
    }
    renderIdeas();
  }

  // ── Your brand changed ──────────────────────────────────────────────────────────────
  const changedItems = p => (p.usages || []).filter(u => !u.current).map(u => (KIT_NAMES[u.item] || u.item).toLowerCase());
  const outdatedProducts = () => st.products.filter(p => p.outdated && p.status !== 'DRAFT');

  function renderBrandNote() {
    brandNote.innerHTML = '';
    const list = outdatedProducts();
    brandNote.hidden = !list.length;
    if (!list.length) return;
    const items = [...new Set(list.flatMap(changedItems))];
    brandNote.appendChild(el('p', null, `Your ${listText(items.length ? items : ['brand'])} changed after `
      + `${list.length === 1 ? 'one of your products was' : `${list.length} of your products were`} made. `
      + `${list.length === 1 ? 'It still prints' : 'They still print'} as before.`));
    brandNote.appendChild(button(list.length === 1 ? 'Review it' : 'Review them', 'mp-btn mp-btn-small', () => openBrandReview(list)));
  }

  // Pick which products get a new draft from the current brand. Each uses one design; the old
  // products stay as they are until the client accepts the new drafts.
  function openBrandReview(list) {
    if (!ctx.panel) return;
    ctx.panel.open({
      title: 'Your brand changed',
      mount(body) {
        body.classList.add('mp-drawer');
        body.appendChild(el('p', 'mp-muted', 'Choose the products to update. Each gets a new draft from your current brand with the same content. '
          + 'The old ones stay as they are, so you can still order them until you accept the new drafts.'));
        const a = st.allowance;
        const limit = a && a.enforced && a.designsRemaining != null ? a.designsRemaining : Infinity;
        const picks = new Set(list.slice(0, Math.max(0, Math.min(list.length, limit))).map(p => p.id));
        const rows = el('div', 'mp-review-list');
        const go = button('', 'mp-btn mp-btn-primary', () => run());
        const cost = el('p', 'mp-muted');
        const msg = el('p', 'mp-muted');
        msg.setAttribute('role', 'status');
        const sync = () => {
          const n = picks.size;
          go.textContent = n === 1 ? 'Make 1 updated draft' : `Make ${n} updated drafts`;
          go.disabled = n === 0 || n > limit;
          cost.textContent = limit === Infinity ? (n ? `Uses ${n} design${n === 1 ? '' : 's'}.` : '')
            : n > limit ? `You have ${limit} design${limit === 1 ? '' : 's'} left this month. Choose fewer products.`
              : `Uses ${n} of your ${limit} design${limit === 1 ? '' : 's'} left this month.`;
        };
        list.forEach((p, i) => {
          const row = el('label', 'mp-review-row');
          const box = document.createElement('input');
          box.type = 'checkbox';
          box.id = `mp-review-${widget && widget.id ? widget.id : 'w'}-${i}`;
          box.checked = picks.has(p.id);
          box.addEventListener('change', () => { if (box.checked) picks.add(p.id); else picks.delete(p.id); sync(); });
          const thumb = el('div', 'mp-thumb mp-thumb-small');
          paint(thumb, (p.photos && p.photos[0]) || p.previewUrl, images, simulate, p.name);
          const text = el('span', 'mp-review-text');
          text.append(el('span', 'mp-card-name', p.name),
            el('span', 'mp-card-sub', `${cap(listText(changedItems(p)) || 'Brand')} changed · ${(STATUS[p.status] || {}).label || p.status}`));
          row.append(box, thumb, text);
          rows.appendChild(row);
        });
        const actions = el('div', 'mp-actions');
        actions.appendChild(go);
        body.append(rows, cost, actions, msg);
        sync();

        async function run() {
          if (simulate) { msg.textContent = 'Preview: nothing is made.'; return; }
          const ids = list.map(p => p.id).filter(id => picks.has(id));
          go.disabled = true;
          rows.querySelectorAll('input').forEach(x => { x.disabled = true; });
          let made = 0;
          for (const id of ids) {
            msg.textContent = `Making draft ${made + 1} of ${ids.length}. This can take a minute each…`;
            try {
              await send('POST', `/api/client/products/${encodeURIComponent(id)}/refresh`);
              made++;
            } catch (e) {
              msg.textContent = `${made ? `${made} made. ` : ''}${failText(e, 'Making the updated draft')}`;
              break;
            }
          }
          if (made) {
            changed(null);
            st.filter = 'drafts';
            if (made === ids.length) {
              if (ctx.panel) ctx.panel.close();
              live.textContent = made === 1 ? 'Your updated draft is under Drafts.' : `Your ${made} updated drafts are under Drafts.`;
            }
          } else {
            go.disabled = false;
            rows.querySelectorAll('input').forEach(x => { x.disabled = false; });
          }
        }
      },
    });
  }

  function renderChips() {
    chips.innerHTML = '';
    if (limit) { chips.hidden = true; return; }
    FILTERS.forEach(f => {
      const n = st.products.filter(f.test).length;
      const b = button(`${f.label} ${n}`, 'mp-chip', () => { st.filter = f.key; render(); });
      b.setAttribute('aria-pressed', String(st.filter === f.key));
      chips.appendChild(b);
    });
  }

  function pill(status) {
    const s = STATUS[status] || { label: status, tone: 'plain' };
    return el('span', `mp-pill mp-pill-${s.tone}`, s.label);
  }

  function subline(p) {
    if (p.status === 'DRAFT') return 'Review draft';
    if (p.status === 'ORDERED') return 'Order again';
    if (p.status === 'INCLUDED' && p.freeQty > 0) return `${sidesText(p.sides)} · ${p.freeQty} free`;
    if (p.status === 'RETIRED') return 'Retired';
    return `${sidesText(p.sides)} · Ready to order`;
  }

  function card(p) {
    const c = button('', 'mp-card');
    c.setAttribute('aria-label', `${p.name}, ${(STATUS[p.status] || {}).label || p.status}. Open`);
    const thumb = el('div', 'mp-thumb');
    paint(thumb, (p.photos && p.photos[0]) || p.previewUrl, images, simulate);
    if (p.outdated) thumb.appendChild(el('span', 'mp-flag', 'Logo changed'));
    const body = el('div', 'mp-card-body');
    const row = el('div', 'mp-card-row');
    row.append(el('span', 'mp-card-name', p.name), pill(p.status));
    body.append(row, el('span', 'mp-card-sub', subline(p)));
    c.append(thumb, body);
    c.addEventListener('click', () => openProduct(p));
    return c;
  }

  function addCard() {
    const c = button('', 'mp-card mp-add');
    c.appendChild(el('span', 'mp-add-plus', '+'));
    c.appendChild(el('span', 'mp-card-name', 'Add a product'));
    c.appendChild(el('span', 'mp-card-sub', 'Pick from the catalogue. We put your brand on it.'));
    c.addEventListener('click', openCatalogue);
    return c;
  }

  // ── Ideas for your brand ────────────────────────────────────────────────────────────
  function allowanceLine() {
    const a = st.allowance;
    if (!a || a.designsPerMonth == null || a.designsRemaining == null) return '';
    return a.designsRemaining > 0
      ? `Making one uses 1 of your ${a.designsRemaining} designs left this month.`
      : `You have used all ${a.designsPerMonth} designs for this month.`;
  }
  const outOfDesigns = () => !!(st.allowance && st.allowance.enforced && st.allowance.designsRemaining != null
    && st.allowance.designsRemaining <= 0);

  function renderIdeas() {
    ideasBox.innerHTML = '';
    ideasBox.hidden = !showIdeas || !st.ideas.length;
    if (ideasBox.hidden) return;
    const h = el('div', 'mp-ideas-head');
    h.append(el('h3', 'mp-subtitle', 'Ideas for your brand'), el('span', 'mp-pill mp-pill-info', 'Preview'));
    ideasBox.appendChild(h);
    ideasBox.appendChild(el('p', 'mp-muted', `Your logo placed on products you don't have yet. Make one when you like it. ${allowanceLine()}`.trim()));
    const msg = el('p', 'mp-muted');
    msg.setAttribute('role', 'status');
    const row = el('div', 'mp-ideas-row');
    st.ideas.forEach(i => {
      const tile = el('div', 'mp-idea');
      const thumb = el('div', 'mp-thumb');
      paint(thumb, i.imageUrl, images, simulate, `${i.name} with your logo`);
      const make = button('Make it', 'mp-btn mp-btn-primary', () => design(i.templateId, i.name));
      make.disabled = outOfDesigns();
      make.setAttribute('aria-label', `Make a ${i.name}`);
      tile.append(thumb, el('span', 'mp-card-name', i.name), make);
      row.appendChild(tile);
    });
    ideasBox.append(row, msg);
    const all = button('See the whole catalogue', 'mp-link', openCatalogue);
    ideasBox.appendChild(all);
  }

  // "Make it" from an idea or the catalogue opens the creation drawer on that product.
  function design(templateId, name, logo) {
    createFlow({ templateId, name, logo: logo || null });
  }

  // ── Creation drawer: choose → what it should look like → review the draft ───────────
  // Backed by /api/client/products/new/{templateId}, POST /drafts, /{id}/changes, /{id}/accept
  // and DELETE /{id}. Each design and each round of changes uses one design from the allowance.
  async function send(method, url, payload) {
    const res = await fetch(url, { method, headers: HEADERS, body: payload ? JSON.stringify(payload) : undefined });
    if (res.ok) return res.status === 204 ? null : res.json();
    let text = '';
    try { text = (await res.json()).message || ''; } catch (_) { /* no body */ }
    const err = new Error(text);
    err.status = res.status;
    throw err;
  }
  const failText = (e, what) => (e && (e.status === 429 || e.status === 409 || e.status === 400) && e.message)
    ? e.message
    : e && e.status === 429 ? 'You have used this month\'s designs. More become available next month.'
      : `${what} did not work. Try again in a moment.`;

  function sampleSetup(templateId, name) {
    return {
      templateId, name: name || 'Classic tee', category: 'merch', size: '300 × 400 mm',
      sides: [{ key: 'front', label: 'Front', size: '300 × 400 mm' }, { key: 'back', label: 'Back', size: '300 × 400 mm' }],
      colours: [{ key: 'white', label: 'White' }, { key: 'black', label: 'Black' }, { key: 'navy', label: 'Navy' }],
      designable: true, designsRemaining: 4, designsPerMonth: 5,
    };
  }
  function sampleDraft(setup) {
    return { id: 'sd', templateId: setup.templateId, name: setup.name, templateName: setup.name, status: 'DRAFT',
      sides: setup.sides.map(s => s.key), files: [], photos: [], previewUrl: null, usages: [], outdated: false };
  }

  function roundsText(setup, verb) {
    if (setup.designsRemaining == null) return '';
    return setup.designsRemaining > 0
      ? `${verb} uses 1 design round (${setup.designsRemaining} left this month).`
      : `You have used all ${setup.designsPerMonth} design rounds for this month. More become available next month.`;
  }
  const spent = setup => setup.designsRemaining != null && setup.designsRemaining <= 0;

  const STARTERS = [
    { label: 'Logo only', text: 'Just the logo, centred, with plenty of space around it.' },
    { label: 'Logo + tagline', text: 'The logo with the tagline underneath it.' },
    { label: 'Pattern from palette', text: 'A pattern made from the brand colours, with the logo small.' },
    { label: 'Bold wordmark', text: 'The brand name large and bold in the headline font.' },
  ];

  const DRAWER_STEPS = ['Pick', 'Preview', 'Options', 'Order'];

  // After Pick and Preview: the order studio takes over the same drawer at Options.
  function toOrder(body, flow) {
    if (!ctx.mountWidget || !flow.product || !flow.product.id) { if (ctx.panel) ctx.panel.close(); return; }
    body.innerHTML = '';
    const host = el('div', 'mp-order');
    body.appendChild(host);
    ctx.mountWidget('resourceStudio', host, { resourceId: flow.product.id, title: '', ordersUrl, stepper: true, startStep: 'options' });
  }

  // Opens the drawer. `start` is { templateId, name, instructions? } for a new product, or { product } to review a draft.
  function createFlow(start) {
    if (!ctx.panel) return;
    const flow = { step: 1, setup: null, colour: null, instructions: start.instructions || '', product: start.product || null, busy: false,
      logo: start.logo || null };
    ctx.panel.open({
      title: start.product ? start.product.name : 'New product',
      mount(body) {
        body.classList.add('mp-drawer', 'mp-create');
        let gone = false;
        const draw = () => { if (!gone) paintStep(body, flow); };
        body.appendChild(el('p', 'mp-muted', 'Loading…'));
        (async () => {
          const templateId = start.product ? start.product.templateId : start.templateId;
          try {
            flow.setup = simulate ? sampleSetup(templateId, start.name)
              : await send('GET', `/api/client/products/new/${encodeURIComponent(templateId)}`);
          } catch (e) {
            flow.setup = null;
            flow.error = e && e.status === 404 ? 'That product is no longer in the catalogue.' : 'The product could not be loaded. Try again in a moment.';
          }
          if (flow.setup && !flow.colour) {
            const cs = Array.isArray(flow.setup.colours) ? flow.setup.colours : [];
            flow.colour = cs.length ? cs[0].key : null;
          }
          if (flow.product) flow.step = 3;
          flow.redraw = draw;
          openFlow = flow;
          draw();
        })();
        return () => { gone = true; if (openFlow === flow) openFlow = null; };
      },
    });
  }

  function paintStep(body, flow) {
    body.innerHTML = '';
    if (!flow.setup) {
      const p = el('p', 'mp-error', flow.error || 'The product could not be loaded.');
      p.setAttribute('role', 'alert');
      body.appendChild(p);
      return;
    }
    // The same four steps the order studio shows: Pick and Preview happen here, then the
    // studio takes over this drawer at Options (toOrder), so making and ordering read as one flow.
    const now = flow.step === 1 ? 0 : 1;
    const nav = el('ol', 'mp-stepnav');
    nav.setAttribute('aria-label', 'Steps');
    DRAWER_STEPS.forEach((label, i) => {
      const li = el('li', 'mp-stepnav-item' + (i < now ? ' mp-stepnav-done' : ''));
      if (i === now) li.setAttribute('aria-current', 'step');
      li.append(el('span', 'mp-stepnav-num', String(i + 1)), el('span', 'mp-stepnav-label', label));
      nav.appendChild(li);
    });
    body.appendChild(nav);
    const msg = el('p', 'mp-muted');
    msg.setAttribute('role', 'status');
    if (flow.step === 1) stepChoose(body, flow, msg);
    else if (flow.step === 2) stepLook(body, flow, msg);
    else stepReview(body, flow, msg);
    // the action bar is sticky at the bottom of the drawer, so the status line goes above it
    const bar = body.querySelector(':scope > .mp-actions');
    body.insertBefore(msg, bar);
    const h = body.querySelector('h3');
    if (h) { h.tabIndex = -1; h.focus({ preventScroll: true }); }
  }

  // A main image with a thumbnail strip, so every photo of a product can be seen (catalogue or mockups).
  function gallery(urls, alt) {
    const list = (urls || []).filter(Boolean);
    const wrap = el('div', 'mp-gallery');
    const stage = el('div', 'mp-stage');
    wrap.appendChild(stage);
    if (!list.length) return { wrap, stage };
    paint(stage, list[0], images, simulate, alt);
    if (list.length > 1) {
      const strip = el('div', 'mp-strip');
      strip.setAttribute('role', 'group');
      strip.setAttribute('aria-label', 'Photos');
      list.forEach((u, i) => {
        const b = button('', 'mp-strip-btn', () => {
          paint(stage, u, images, simulate, alt);
          strip.querySelectorAll('.mp-strip-btn').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
        });
        b.setAttribute('aria-label', `Photo ${i + 1} of ${list.length}`);
        b.setAttribute('aria-pressed', String(i === 0));
        const t = el('span', 'mp-thumb');
        paint(t, u, images, simulate, '');
        b.appendChild(t);
        strip.appendChild(b);
      });
      wrap.appendChild(strip);
    }
    return { wrap, stage };
  }

  function stepChoose(body, flow, msg) {
    const s = flow.setup;
    body.appendChild(el('h3', 'mp-subtitle', 'Choose the product'));
    if (s.photos && s.photos.length) body.appendChild(gallery(s.photos, s.name).wrap);
    const pick = el('div', 'mp-picked');
    pick.append(el('span', 'mp-card-name', s.name), el('span', 'mp-card-sub', [cap(s.category), s.size].filter(Boolean).join(' · ')));
    // openCatalogue's panel.open() takes the drawer over; an explicit close first would let its late
    // popstate close the catalogue.
    const other = button('Choose another', 'mp-link', () => openCatalogue(flow.logo));
    pick.appendChild(other);
    body.appendChild(pick);
    if (flow.logo) body.appendChild(logoPin(flow));

    const colours = Array.isArray(s.colours) ? s.colours : [];
    if (colours.length) {
      const sec = section(body, 'Colour');
      const row = el('div', 'mp-chips');
      row.setAttribute('role', 'group');
      row.setAttribute('aria-label', 'Colour');
      colours.forEach(c => {
        const b = button(c.label || c.key, 'mp-chip', () => {
          flow.colour = c.key;
          row.querySelectorAll('.mp-chip').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
        });
        b.setAttribute('aria-pressed', String(flow.colour === c.key));
        row.appendChild(b);
      });
      sec.append(row, el('p', 'mp-muted', 'Only colours our printers stock.'));
    }
    if (s.sides && s.sides.length) {
      const sec = section(body, 'Printed on');
      const row = el('div', 'mp-kit');
      s.sides.forEach(x => row.appendChild(el('span', 'mp-kit-chip', x.label || cap(x.key))));
      sec.appendChild(row);
    }
    const actions = el('div', 'mp-actions');
    actions.appendChild(button('Next: Preview', 'mp-btn mp-btn-primary', () => { flow.step = 2; flow.redraw(); }));
    body.appendChild(actions);
  }

  function stepLook(body, flow, msg) {
    const s = flow.setup;
    body.appendChild(el('h3', 'mp-subtitle', 'What should it look like?'));
    let area = null;
    if (s.designable) {
      body.appendChild(el('p', 'mp-muted', 'Optional. Leave it blank and the designer follows your brand book.'));
      const starters = el('div', 'mp-chips');
      starters.setAttribute('role', 'group');
      starters.setAttribute('aria-label', 'Starting points');
      const id = `mp-instr-${Math.random().toString(36).slice(2, 8)}`;
      area = el('textarea', 'mp-textarea');
      area.id = id;
      area.rows = 4;
      area.maxLength = 2000;
      area.placeholder = 'For example: small logo on the left chest, tagline across the back.';
      area.value = flow.instructions;
      area.addEventListener('input', () => { flow.instructions = area.value; });
      STARTERS.forEach(x => starters.appendChild(button(x.label, 'mp-chip', () => {
        area.value = x.text;
        flow.instructions = x.text;
        area.focus();
      })));
      const label = el('label', 'mp-heading', 'Instructions');
      label.htmlFor = id;
      body.append(starters, label, area);
    } else {
      body.appendChild(el('p', 'mp-muted', 'This product is laid out from your brand automatically.'));
    }
    if (flow.logo) body.appendChild(logoPin(flow));
    if (s.sides && s.sides.length) {
      const sec = section(body, 'Print areas we design for');
      const grid = el('div', 'mp-areas');
      s.sides.forEach(x => {
        const box = el('div', 'mp-side');
        box.append(el('span', 'mp-side-name', x.label || cap(x.key)), el('span', 'mp-card-sub', x.size || ''));
        grid.appendChild(box);
      });
      sec.appendChild(grid);
    }
    const rounds = roundsText(s, 'Making it');
    if (rounds) body.appendChild(el('p', 'mp-muted', rounds));
    const actions = el('div', 'mp-actions');
    actions.appendChild(button('Back', 'mp-btn', () => { flow.step = 1; flow.redraw(); }));
    const make = button('Make it', 'mp-btn mp-btn-primary', async () => {
      if (simulate) { flow.product = sampleDraft(s); flow.step = 3; flow.redraw(); return; }
      make.disabled = true;
      msg.textContent = `Designing your ${s.name.toLowerCase()}. This can take a minute…`;
      try {
        flow.product = await send('POST', '/api/client/products/drafts',
          { templateId: s.templateId, colour: flow.colour, instructions: area ? area.value : null,
            logoVersion: flow.logo ? flow.logo.version : null, colourway: flow.logo ? flow.logo.colourway : null });
        if (s.designsRemaining != null) s.designsRemaining = Math.max(0, s.designsRemaining - 1);
        flow.step = 3;
        changed(flow.product);
        flow.redraw();
      } catch (e) {
        msg.textContent = failText(e, 'Making it');
        make.disabled = false;
      }
    });
    make.disabled = spent(s);
    actions.appendChild(make);
    body.appendChild(actions);
  }

  function stepReview(body, flow, msg) {
    const s = flow.setup;
    const p = flow.product;
    const head = el('div', 'mp-drawer-top');
    head.append(el('h3', 'mp-subtitle', p.name), pill(p.status));
    body.appendChild(head);
    const draft = p.status === 'DRAFT';
    body.appendChild(el('p', 'mp-muted', draft
      ? 'Saved in My products as a draft. Accept it to make it ready to order.'
      : 'Accepted. Choose its options next, then order it.'));
    const shots = (p.photos && p.photos.length) ? p.photos : [p.previewUrl].filter(Boolean);
    const g = gallery(shots, `${p.name}`);
    if (!shots.length) g.stage.appendChild(el('span', 'mp-card-sub', 'The preview is made when you accept.'));
    body.appendChild(g.wrap);
    if (p.status === 'DRAFT' && p.rounds && p.rounds.length) body.appendChild(versions(flow, msg));

    const faces = new Set((p.files || []).map(f => f.key));
    const sides = (s.sides && s.sides.length) ? s.sides : (p.sides || []).map(k => ({ key: k, label: cap(k) }));
    if (sides.length) {
      const sec = section(body, 'Artwork made');
      const grid = el('div', 'mp-areas');
      sides.forEach(x => {
        const box = el('div', 'mp-side');
        const thumb = el('div', 'mp-thumb');
        const url = faces.has(`face-${x.key}`) && p.artworkAssetId
          ? `/api/client/library/assets/${encodeURIComponent(p.artworkAssetId)}/files/face-${encodeURIComponent(x.key)}?download=false`
          : null;
        paint(thumb, url, images, simulate, `${p.name}, ${x.label || x.key}`);
        box.append(thumb, el('span', 'mp-side-name', x.label || cap(x.key)));
        grid.appendChild(box);
      });
      sec.appendChild(grid);
    }
    if (!draft) {
      const actions = el('div', 'mp-actions');
      actions.appendChild(button('Later', 'mp-btn mp-btn-quiet', () => { if (ctx.panel) ctx.panel.close(); }));
      if (ctx.mountWidget) actions.appendChild(button('Next: Options', 'mp-btn mp-btn-primary', () => toOrder(body, flow)));
      body.appendChild(actions);
      return;
    }

    let area = null;
    if (s.designable) {
      const sec = section(body, 'Ask for changes');
      const id = `mp-fb-${Math.random().toString(36).slice(2, 8)}`;
      area = el('textarea', 'mp-textarea');
      area.id = id;
      area.rows = 3;
      area.maxLength = 2000;
      area.placeholder = 'For example: make the tagline bigger and use the darker blue.';
      area.setAttribute('aria-label', 'What should change');
      sec.appendChild(area);
      const rounds = roundsText(s, 'Each round of changes');
      if (rounds) sec.appendChild(el('p', 'mp-muted', rounds));
    }
    const actions = el('div', 'mp-actions');
    const all = [];
    const lock = on => all.forEach(b => { b.disabled = on || (b === changeBtn && spent(s)); });
    const accept = button(ctx.mountWidget ? 'Accept · Next: Options' : 'Accept', 'mp-btn mp-btn-primary', async () => {
      if (simulate) { toOrder(body, flow); return; }
      lock(true);
      msg.textContent = 'Making the proof…';
      try {
        flow.product = await send('POST', `/api/client/products/${encodeURIComponent(p.id)}/accept`);
        changed(flow.product);
        live.textContent = `Your ${p.name.toLowerCase()} is ready to order.`;
        toOrder(body, flow);
      } catch (e) {
        msg.textContent = failText(e, 'Accepting');
        lock(false);
      }
    });
    let changeBtn = null;
    if (area) {
      changeBtn = button('Send changes', 'mp-btn', async () => {
        if (!area.value.trim()) { msg.textContent = 'Say what to change first.'; area.focus(); return; }
        if (simulate) { msg.textContent = 'Preview: nothing changes.'; return; }
        lock(true);
        msg.textContent = 'Making the changes. This can take a minute…';
        try {
          flow.product = await send('POST', `/api/client/products/${encodeURIComponent(p.id)}/changes`, { feedback: area.value });
          if (s.designsRemaining != null) s.designsRemaining = Math.max(0, s.designsRemaining - 1);
          changed(flow.product);
          flow.redraw();
        } catch (e) {
          msg.textContent = failText(e, 'Changing it');
          lock(false);
        }
      });
    }
    if (s.designable && st.consultant) {
      // The Consultant can refine it too; its changes land here as a new version (see consultant.action.done).
      const refine = button('Refine with the Consultant', 'mp-link', () => {
        flow.awaitingConsultant = true;
        ask(`About my ${p.name.toLowerCase()} draft: `, p);
      });
      body.appendChild(refine);
    }
    const discard = button('Discard', 'mp-btn mp-btn-quiet', async () => {
      if (simulate) { msg.textContent = 'Preview: nothing changes.'; return; }
      if (!window.confirm(`Discard this ${p.name.toLowerCase()} draft?`)) return;
      lock(true);
      try {
        await send('DELETE', `/api/client/products/${encodeURIComponent(p.id)}`);
        changed(null);
        if (ctx.panel) ctx.panel.close();
        live.textContent = 'Draft discarded.';
      } catch (e) {
        msg.textContent = failText(e, 'Discarding');
        lock(false);
      }
    });
    all.push(accept, discard);
    if (changeBtn) all.push(changeBtn);
    lock(false);
    actions.append(discard, ...(changeBtn ? [changeBtn] : []), accept);
    body.appendChild(actions);
  }

  // Earlier rounds of a draft (v1, v2…) and the current one; picking an earlier one makes it current
  // (no design round used) and keeps the others, so the client can compare and switch back.
  function versions(flow, msg) {
    const p = flow.product;
    const sec = el('div', 'mp-versions');
    sec.appendChild(el('span', 'mp-heading', 'Versions'));
    const row = el('div', 'mp-chips');
    row.setAttribute('role', 'group');
    row.setAttribute('aria-label', 'Versions');
    const current = p.rounds.length ? p.rounds[p.rounds.length - 1].version + 1 : 1;
    p.rounds.forEach(r => {
      const b = button(`v${r.version}`, 'mp-chip mp-version', async () => {
        if (simulate) { msg.textContent = 'Preview: nothing changes.'; return; }
        row.querySelectorAll('button').forEach(x => { x.disabled = true; });
        msg.textContent = `Going back to version ${r.version}…`;
        try {
          flow.product = await send('POST', `/api/client/products/${encodeURIComponent(p.id)}/rounds/${encodeURIComponent(r.assetId)}/use`);
          changed(flow.product);
          flow.redraw();
        } catch (e) {
          msg.textContent = failText(e, 'Switching versions');
          row.querySelectorAll('button').forEach(x => { x.disabled = false; });
        }
      });
      if (r.previewUrl) {
        const t = el('span', 'mp-thumb mp-version-thumb');
        paint(t, r.previewUrl, images, simulate, '');
        b.prepend(t);
      }
      b.setAttribute('aria-label', `Use version ${r.version}`);
      row.appendChild(b);
    });
    const now = el('span', 'mp-chip mp-version');
    now.setAttribute('aria-current', 'true');
    now.textContent = `v${current} · current`;
    row.appendChild(now);
    sec.appendChild(row);
    return sec;
  }

  // The logo version the client started from ("Make something with this" in the Brand kit).
  // The designer builds the product around it; "Let the designer choose" unpins it.
  function logoPin(flow) {
    const box = el('div', 'mp-logo-pin');
    if (flow.logo.imageUrl) {
      const pic = el('span', 'mp-logo-pin-pic');
      const img = el('img');
      img.alt = '';
      img.src = flow.logo.imageUrl;
      pic.appendChild(img);
      box.appendChild(pic);
    }
    box.appendChild(el('span', 'mp-card-sub', `Built around your ${(flow.logo.label || flow.logo.version).toLowerCase()} logo`));
    box.appendChild(button('Let the designer choose', 'mp-link', () => { flow.logo = null; flow.redraw(); }));
    return box;
  }

  // The Consultant changed a product while its draft drawer is open: show the new version in place.
  let openFlow = null;
  async function refreshOpenDraft() {
    const flow = openFlow;
    if (!flow || !flow.product || !flow.product.id || flow.step !== 3 || !flow.redraw) return;
    const fresh = await getJson(`/api/client/products/${encodeURIComponent(flow.product.id)}`, null);
    if (!fresh || openFlow !== flow) return;
    flow.product = fresh;
    flow.awaitingConsultant = false;
    flow.redraw();
  }

  // Tells the page a product changed; the shelf reloads through its own bus subscription.
  function changed(product) {
    if (ctx.bus) ctx.bus.emit('resource.updated', { resourceId: product && product.id });
    else load();
  }

  // ── Catalogue (Add a product) ──────────────────────────────────────────────────────
  // `logo` (optional) is a pinned logo version: { version, label, colourway, imageUrl }.
  function openCatalogue(logo) {
    if (catalogueUrl && !logo) { window.location.href = catalogueUrl; return; }
    if (!ctx.panel) return;
    ctx.panel.open({
      title: logo ? `Make something with your ${(logo.label || logo.version).toLowerCase()} logo` : 'Add a product',
      mount(body) {
        body.classList.add('mp-drawer');
        body.appendChild(el('p', 'mp-muted', 'Loading the catalogue…'));
        let gone = false;
        (async () => {
          const templates = simulate
            ? [{ id: 'c1', name: 'Mug', category: 'Merch', digitalOnly: false, photos: [] }, { id: 'c2', name: 'Poster', category: 'Posters', digitalOnly: false, photos: [] }]
            : await getJson('/api/client/templates', []);
          if (gone) return;
          const have = new Set(logo ? [] : st.products.map(p => p.templateId));
          const list = (Array.isArray(templates) ? templates : []).filter(t => !t.digitalOnly && !have.has(t.id));
          body.innerHTML = '';
          const line = allowanceLine();
          if (line) body.appendChild(el('p', 'mp-muted', line));
          const msg = el('p', 'mp-muted');
          msg.setAttribute('role', 'status');
          body.appendChild(msg);
          if (!list.length) { body.appendChild(el('p', 'mp-muted', 'You already have every product in the catalogue.')); return; }
          const grid = el('div', 'mp-grid mp-grid-tight');
          list.forEach(t => {
            const tile = el('div', 'mp-idea');
            const thumb = el('div', 'mp-thumb');
            paint(thumb, (t.photos && t.photos[0]) || t.previewUrl, images, simulate);
            const sub = [t.category, t.fromPrice ? `from ${money(t.fromPrice)}` : null].filter(Boolean).join(' · ');
            const make = button('Make it', 'mp-btn mp-btn-primary', () => design(t.id, t.name, logo));
            make.disabled = outOfDesigns();
            make.setAttribute('aria-label', `Make a ${t.name}`);
            tile.append(thumb, el('span', 'mp-card-name', t.name), el('span', 'mp-card-sub', sub), make);
            grid.appendChild(tile);
          });
          body.appendChild(grid);
        })();
        return () => { gone = true; };
      },
    });
  }

  // ── Product drawer ──────────────────────────────────────────────────────────────────
  function openProduct(p) {
    if (!ctx.panel) return;
    if (p.status === 'DRAFT') { createFlow({ product: p }); return; }
    ctx.panel.open({ title: p.name, mount: body => drawer(body, p) });
  }

  function drawer(body, p) {
    body.classList.add('mp-drawer');
    const top = el('div', 'mp-drawer-top');
    top.append(pill(p.status), el('span', 'mp-muted', p.templateName && p.templateName !== p.name ? p.templateName : sidesText(p.sides)));
    body.appendChild(top);

    // Stage: product photos first, then each printed side flat.
    const views = [];
    (p.photos || []).forEach((u, i) => views.push({ label: (p.photos.length > 1 ? `Photo ${i + 1}` : 'On the product'), url: u }));
    const faceKeys = new Set((p.files || []).map(f => f.key));
    (p.sides || []).forEach(s => {
      const url = faceKeys.has(`face-${s}`) && p.artworkAssetId
        ? `/api/client/library/assets/${encodeURIComponent(p.artworkAssetId)}/files/face-${encodeURIComponent(s)}?download=false`
        : (p.sides.length === 1 ? p.previewUrl : null);
      if (url) views.push({ label: cap(s), url });
    });
    if (!views.length && p.previewUrl) views.push({ label: 'Artwork', url: p.previewUrl });
    const stage = el('div', 'mp-stage');
    body.appendChild(stage);
    if (views.length > 1) {
      const vchips = el('div', 'mp-chips');
      vchips.setAttribute('role', 'group');
      vchips.setAttribute('aria-label', 'Views');
      views.forEach((v, i) => {
        const b = button(v.label, 'mp-chip', () => {
          vchips.querySelectorAll('.mp-chip').forEach((x, j) => x.setAttribute('aria-pressed', String(j === i)));
          paint(stage, v.url, images, simulate, `${p.name}, ${v.label}`);
        });
        b.setAttribute('aria-pressed', String(i === 0));
        vchips.appendChild(b);
      });
      body.appendChild(vchips);
    }
    paint(stage, views[0] && views[0].url, images, simulate, views[0] ? `${p.name}, ${views[0].label}` : '');

    // Artwork: one card per side with its files.
    const art = section(body, 'Artwork');
    const files = p.files || [];
    const sides = p.sides && p.sides.length ? p.sides : ['front'];
    const sideOf = key => sides.find(s => key.endsWith('-' + s));
    sides.forEach(s => {
      const mine = files.filter(f => !f.key.startsWith('face-') && (sideOf(f.key) === s || (!sideOf(f.key) && sides.length === 1)));
      const box = el('div', 'mp-side');
      box.appendChild(el('span', 'mp-side-name', sides.length > 1 ? cap(s) : 'Artwork'));
      const links = el('div', 'mp-side-files');
      if (!mine.length) links.appendChild(el('span', 'mp-muted', 'Made when the proof is ready.'));
      mine.forEach(f => {
        const label = fileLabel(f);
        links.appendChild(button(label, 'mp-btn mp-btn-small', () => {
          if (simulate || !p.artworkAssetId) { live.textContent = 'Downloads are off in preview'; return; }
          const ext = f.mime === 'application/pdf' ? 'pdf' : (f.mime || '').split('/')[1] || 'bin';
          startDownload(`/api/client/library/assets/${encodeURIComponent(p.artworkAssetId)}/files/${encodeURIComponent(f.key)}`,
            `${slug(p.name)}-${s}.${ext.replace('svg+xml', 'svg').replace('jpeg', 'jpg')}`);
        }));
      });
      box.appendChild(links);
      art.appendChild(box);
    });

    // Made from: the Brand kit items this product uses.
    if (p.usages && p.usages.length) {
      const made = section(body, 'Made from');
      const row = el('div', 'mp-kit');
      p.usages.forEach(u => {
        const c = el('span', 'mp-kit-chip' + (u.current ? '' : ' mp-kit-old'), KIT_NAMES[u.item] || cap(u.item));
        if (!u.current) c.title = 'Changed since this product was made';
        row.appendChild(c);
      });
      made.appendChild(row);
      if (p.outdated) {
        const changed = p.usages.filter(u => !u.current).map(u => (KIT_NAMES[u.item] || u.item).toLowerCase());
        const note = el('div', 'mp-notice');
        note.appendChild(el('p', null, `Your ${listText(changed)} changed after this product was made. It still prints as it is.`));
        if (p.status !== 'RETIRED') note.appendChild(button('Make an updated draft', 'mp-btn mp-btn-small', () => openBrandReview([p])));
        made.appendChild(note);
      }
    }

    // Order: resourceStudio in the drawer.
    const order = section(body, 'Order');
    if (p.status === 'INCLUDED' && p.freeQty > 0) order.appendChild(el('p', 'mp-perk', `${p.freeQty} free with your package.`));
    const orderHost = el('div', 'mp-order');
    order.appendChild(orderHost);
    const actions = el('div', 'mp-actions');
    let studio = false;
    const orderBtn = button(p.status === 'INCLUDED' && p.freeQty > 0 ? `Order ${p.freeQty} free`
      : p.status === 'ORDERED' ? 'Order again' : p.status === 'DRAFT' ? 'Review and order' : 'Order', 'mp-btn mp-btn-primary', () => {
      if (studio || !ctx.mountWidget) return;
      studio = true;
      orderBtn.hidden = true;
      ctx.mountWidget('resourceStudio', orderHost, { resourceId: p.id, title: '', ordersUrl, stepper: true });
    });
    orderBtn.hidden = p.status === 'RETIRED' || !ctx.mountWidget;
    actions.appendChild(orderBtn);
    if (st.consultant && p.status !== 'RETIRED') {
      actions.appendChild(button('Ask about this', 'mp-btn', () => ask(`About my ${p.name.toLowerCase()}: `, p)));
      actions.appendChild(button('Ask for changes', 'mp-btn', () => ask(`Please change my ${p.name.toLowerCase()}: `, p)));
    }
    const msg = el('p', 'mp-muted');
    msg.setAttribute('role', 'status');
    const retire = button(p.status === 'RETIRED' ? 'Restore' : 'Retire', 'mp-btn mp-btn-quiet', async () => {
      if (simulate) { msg.textContent = 'Preview: nothing changes.'; return; }
      const going = p.status !== 'RETIRED';
      if (going && !window.confirm(`Retire your ${p.name.toLowerCase()}? It leaves your shelf; you can restore it from "Show retired products".`)) return;
      retire.disabled = true;
      try {
        const r = await fetch(`/api/client/products/${encodeURIComponent(p.id)}/${going ? 'retire' : 'restore'}`, { method: 'POST', headers: HEADERS });
        if (!r.ok) throw new Error();
        if (ctx.panel) ctx.panel.close();
        live.textContent = going ? `${p.name} retired.` : `${p.name} is back on your shelf.`;
        await load();
      } catch (_) {
        msg.textContent = 'That did not work. Try again in a moment.';
        retire.disabled = false;
      }
    });
    actions.appendChild(retire);
    body.append(actions, msg);
  }

  function section(body, heading) {
    const s = el('section', 'mp-section');
    s.appendChild(el('h4', 'mp-heading', heading));
    body.appendChild(s);
    return s;
  }

  // ── Bus ─────────────────────────────────────────────────────────────────────────────
  const offs = [];
  if (ctx.bus) {
    offs.push(ctx.bus.on('resource.updated', e => { if (!(e && e.simulated)) load(); }));
    offs.push(ctx.bus.on('order.placed', () => load()));
    offs.push(ctx.bus.on('consultant.ready', e => { if (e && e.available && !st.consultant) { st.consultant = true; } }));
    offs.push(ctx.bus.on('product.available', e => { if (e && ctx.panel) e.available = true; }));
    offs.push(ctx.bus.on('product.create', e => {
      if (!e || e.handled || !e.templateId || !ctx.panel) return;
      e.handled = true;
      createFlow({ templateId: String(e.templateId), name: e.name ? String(e.name) : '',
        instructions: typeof e.instructions === 'string' ? e.instructions.slice(0, 500) : '' });
    }));
    offs.push(ctx.bus.on('product.withLogo', e => {
      if (!e || e.handled || !e.version || !ctx.panel) return;
      e.handled = true;
      openCatalogue({ version: String(e.version), label: e.label ? String(e.label) : '',
        colourway: e.colourway ? String(e.colourway) : null, imageUrl: typeof e.imageUrl === 'string' ? e.imageUrl : null });
    }));
    offs.push(ctx.bus.on('product.open', e => {
      if (!e || e.handled || !e.id || !ctx.panel) return;
      e.handled = true;
      openById(String(e.id));
    }));
    offs.push(ctx.bus.on('consultant.link', e => {
      if (!e || e.handled || typeof e.url !== 'string' || !ctx.panel) return;
      const id = ownOpenParam(e.url);
      if (!id) return;
      e.handled = true;
      if (ctx.panel.isOpen && ctx.panel.isOpen()) ctx.panel.close();
      openById(id, true);
    }));
    offs.push(ctx.bus.on('consultant.action.done', e => {
      if (e && e.type === 'product' && !simulate) {
        load();
        refreshOpenDraft();
      }
    }));
    ctx.bus.emit('product.ready', { available: !!ctx.panel });
  }

  // A link to this same page with ?open=<id>: the product id, else null.
  function ownOpenParam(url) {
    try {
      const u = new URL(url, location.href);
      if (u.origin !== location.origin || u.pathname !== location.pathname) return null;
      return u.searchParams.get('open');
    } catch (_) { return null; }
  }

  // Opens a product by id, reloading first when it is not on the shelf yet (just made elsewhere).
  async function openById(id, fresh) {
    let p = [...st.products, ...st.retired].find(x => x.id === id);
    if (!p || fresh) {
      await load();
      p = [...st.products, ...st.retired].find(x => x.id === id);
    }
    if (p) openProduct(p);
    else live.textContent = 'That product is no longer on your shelf.';
  }

  // ?make=<templateId> starts a product; ?open=<productId> opens one. Both are removed from the
  // address afterwards so a reload does not reopen the drawer.
  function fromAddress() {
    let params;
    try { params = new URLSearchParams(location.search); } catch (_) { return; }
    const make = params.get('make');
    const open = params.get('open');
    if (!make && !open) return;
    try {
      const u = new URL(location.href);
      u.searchParams.delete('make');
      u.searchParams.delete('open');
      history.replaceState(history.state, '', u.pathname + u.search + u.hash);
    } catch (_) { /* the drawer still opens */ }
    if (open) openById(open);
    else if (make && ctx.panel) createFlow({ templateId: make, name: '' });
  }

  render();
  await load();
  if (!simulate) fromAddress();
  return () => { offs.forEach(off => { if (typeof off === 'function') off(); }); images.clear(); };
}

function fileLabel(f) {
  const kind = f.mime === 'application/pdf' ? 'PDF' : f.mime === 'image/png' ? 'PNG'
    : f.mime === 'image/svg+xml' ? 'SVG' : f.mime === 'image/jpeg' ? 'JPG' : (f.key || 'File').toUpperCase();
  return f.key && f.key.startsWith('print-') ? `Print ${kind}` : kind;
}
function listText(items) {
  if (items.length < 2) return items.join('');
  return items.slice(0, -1).join(', ') + ' and ' + items[items.length - 1];
}
function slug(s) {
  return String(s || 'product').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'product';
}
