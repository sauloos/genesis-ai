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
// Notes closed by the client, by key, for as long as the page is open.
const closedNotes = new Set();
// A note the client can close; a closed one leaves a small chip that brings it back.
function closable(flag, key, reopenLabel) {
  const wrap = el('div', 'mp-note');
  const close = button('×', 'mp-flag-close');
  close.setAttribute('aria-label', 'Close this note');
  const chip = button(reopenLabel, 'mp-note-chip');
  chip.setAttribute('aria-label', 'Show the note: ' + reopenLabel);
  const show = open => {
    flag.hidden = !open;
    chip.hidden = open;
    if (open) closedNotes.delete(key); else closedNotes.add(key);
  };
  close.addEventListener('click', () => { show(false); chip.focus(); });
  chip.addEventListener('click', () => { show(true); close.focus(); });
  flag.classList.add('mp-flag-closable');
  flag.appendChild(close);
  wrap.append(flag, chip);
  show(!closedNotes.has(key));
  return wrap;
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
  box.classList.remove('mp-loading');
  box.removeAttribute('aria-busy');
  if (!url || simulate) return;
  // A photo in a new logo colour can take a while to make: show that it is coming.
  box.classList.add('mp-loading');
  box.setAttribute('aria-busy', 'true');
  box.dataset.painting = url;
  images.get(url).then(u => {
    if (box.dataset.painting !== url) return;
    box.classList.remove('mp-loading');
    box.removeAttribute('aria-busy');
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
  // homeUrl: where "Done, show it on Home" goes when this page has no shelf (the Shop page).
  const homeUrl = typeof cfg.homeUrl === 'string' && cfg.homeUrl.trim().startsWith('/') ? cfg.homeUrl.trim() : '/live/home';
  const images = imageCache();
  const st = {
    filter: FILTERS.some(f => f.key === cfg.defaultFilter) ? cfg.defaultFilter : 'all',
    products: [], retired: [], showRetired: false, ideas: [], allowance: null, loaded: false, error: null,
    consultant: false, highlight: null,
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
    let matching = st.products.filter(f.test);
    // a just-published product goes first, so it is on screen even with a limit
    const lit = st.highlight && matching.find(p => p.id === st.highlight);
    if (lit) matching = [lit, ...matching.filter(p => p !== lit)];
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
    if (p.status === 'RETIRED') return 'Retired';
    const cs = p.options && Array.isArray(p.options.colours) && p.options.colours.length > 1 ? p.options.colours.length : 0;
    const sides = [sidesText(p.sides), cs ? `${cs} colours` : ''].filter(Boolean).join(' · ');
    if (p.status === 'INCLUDED' && p.freeQty > 0) return `${sides} · ${p.freeQty} free`;
    return `${sides} · Ready to order`;
  }

  // A colour key put on a photo URL in place of the one it has.
  function withColour(u, colour) {
    if (!u) return u;
    const clean = u.replace(/([?&])colour=[^&]*(&|$)/, (m, a, b) => (b ? a : '')).replace(/[?&]$/, '');
    return `${clean}${clean.includes('?') ? '&' : '?'}colour=${encodeURIComponent(colour)}`;
  }

  // The logo colour of a photo: the tone the design takes on that product colour (none when it is the design's own).
  function withTone(u, colour, report) {
    const clean = withColour(u, colour).replace(/([?&])tone=[^&]*(&|$)/, (m, a, b) => (b ? a : '')).replace(/[?&]$/, '');
    const c = report && report.supported && (report.colours || []).find(x => x.key === colour);
    return c && c.tone !== report.mainTone ? `${clean}&tone=${encodeURIComponent(c.tone)}` : clean;
  }
  const TONE_LABELS = { auto: 'Auto', brand: 'Brand colours', dark: 'Dark', light: 'Light' };
  // The product colours a buyer can get whose logo is hard to see on them.
  function hardColours(p, setup, report) {
    if (!report || !report.supported) return [];
    const o = p.options || {};
    const buyable = buyerColours(o, setup && setup.colours) || (o.colour ? [o.colour] : []);
    return (report.colours || []).filter(c => c.hardToSee && buyable.includes(c.key));
  }
  // The logo colour report for a product, fetched once per drawer (dropped when the logo colour changes).
  async function loadTones(flow) {
    const id = flow.product && flow.product.id;
    if (simulate || !id) return null;
    if (flow.tones && flow.tones.id === id) return flow.tones.report;
    let report = null;
    try { report = await send('GET', `/api/client/products/${encodeURIComponent(id)}/logo-tones`); } catch (e) { report = null; }
    flow.tones = { id, report };
    return report;
  }
  // Order, after a yes when the logo is hard to see on a colour that can be ordered.
  async function orderChecked(body, flow) {
    const hard = hardColours(flow.product, flow.setup, await loadTones(flow));
    if (hard.length && !window.confirm(`The logo is hard to see on ${hard.map(c => c.label || c.key).join(', ')}. `
      + 'You can change the logo colour on the Review step. Order anyway?')) {
      if (flow.step !== 3) { flow.step = 3; flow.redraw(); }
      return;
    }
    toOrder(body, flow);
  }

  // "Navy default · 3 colours · Cotton · Embroidered", or "Navy · Cotton" for a one-colour product.
  function optionsLine(o, setup) {
    const lbl = (list, key) => ((Array.isArray(list) ? list : []).find(x => x.key === key) || {}).label || key;
    const many = buyerColours(o, setup.colours);
    const decos = decorationsOf(setup);
    const deco = decos.length ? (o.decoration || decos[0].key) : null;
    return [o.colour && (lbl(setup.colours, o.colour) + (many ? ' default' : '')), many && `${many.length} colours`,
      o.stock && lbl(setup.stocks, o.stock), deco && lbl(decos, deco)].filter(Boolean).join(' · ');
  }

  // The ways the product can be made (embroidered or printed), default first; only listed when there is a choice.
  const decorationsOf = setup => (setup && Array.isArray(setup.decorations) && setup.decorations.length > 1 ? setup.decorations : []);
  // A different method (stitches vs print) has different layout limits, so the design is made again for it.
  const remakes = (setup, from, to) => {
    const list = decorationsOf(setup);
    const m = k => ((list.find(d => d.key === k) || list[0] || {}).method);
    return list.length > 0 && m(from) !== m(to);
  };

  function card(p) {
    const c = button('', 'mp-card' + (st.highlight && st.highlight === p.id ? ' mp-card-new' : ''));
    c.dataset.productId = p.id;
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
    c.addEventListener('click', () => openCatalogue());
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
    const all = button('See the whole catalogue', 'mp-link', () => openCatalogue());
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
  // A long wait under the host's busy veil, named for what it makes (absent in a host without ctx.busy).
  const waitFor = (label, work) => (ctx.busy ? ctx.busy(work, label) : work());
  const failText = (e, what) => (e && (e.status === 429 || e.status === 409 || e.status === 400) && e.message)
    ? e.message
    : e && e.status === 429 ? 'You have used this month\'s designs. More become available next month.'
      : `${what} did not work. Try again in a moment.`;

  function sampleSetup(templateId, name) {
    // A book printed from the brand book: nothing designed, and its pages to look inside.
    if (/book/i.test(name || '')) {
      return { templateId, name, category: 'books', size: '210 × 280 mm', sides: [{ key: 'front', label: 'Book', size: '210 × 280 mm' }],
        colours: [], stocks: [], decorations: [], designable: false, designsRemaining: null, designsPerMonth: null,
        photos: [], changesIncluded: 0, madeFrom: 'brand book', fileAssetId: 'sample', pageCount: 24 };
    }
    return {
      templateId, name: name || 'Classic tee', category: 'merch', size: '300 × 400 mm',
      sides: [{ key: 'front', label: 'Front', size: '300 × 400 mm' }, { key: 'back', label: 'Back', size: '300 × 400 mm' }],
      colours: [{ key: 'white', label: 'White' }, { key: 'black', label: 'Black' }, { key: 'navy', label: 'Navy' }],
      stocks: [{ key: 'cotton', label: 'Cotton' }, { key: 'organic', label: 'Organic cotton' }],
      // a hat is made two ways; other samples one way (no choice shown)
      decorations: /hat|cap/i.test(name || '') ? [{ key: 'embroidery', label: 'Embroidered', method: 'embroidery' },
        { key: 'dtf', label: 'Printed transfer (DTF)', method: 'print' }] : [],
      designable: true, designsRemaining: 4, designsPerMonth: 5, photos: [], changesIncluded: 2,
    };
  }
  function sampleDraft(setup) {
    return { id: 'sd', templateId: setup.templateId, name: setup.name, templateName: setup.name, status: 'DRAFT',
      sides: setup.sides.map(s => s.key), files: [], photos: [], previewUrl: null, usages: [], outdated: false,
      changesUsed: 0, changesIncluded: setup.changesIncluded || 2 };
  }

  const spent = setup => setup.designsRemaining != null && setup.designsRemaining <= 0;
  const included = (s, p) => (p && p.changesIncluded) || s.changesIncluded || 2;
  // The catalogue photos in the chosen colour (the server recolours the ones it can).
  const inColour = (urls, colour) => (urls || []).map(u => (colour ? `${u}${u.includes('?') ? '&' : '?'}colour=${encodeURIComponent(colour)}` : u));

  const STARTERS = [
    { label: 'Logo only', text: 'Just the logo, centred, with plenty of space around it.' },
    { label: 'Logo + tagline', text: 'The logo with the tagline underneath it.' },
    { label: 'Pattern from palette', text: 'A pattern made from the brand colours, with the logo small.' },
    { label: 'Bold wordmark', text: 'The brand name large and bold in the headline font.' },
  ];

  // Options, Design and Review happen here; Order is resourceStudio in the same drawer (toOrder).
  const DRAWER_STEPS = ['Options', 'Design', 'Review', 'Order'];

  // The order step: resourceStudio with only size, quantity, a live price, shipping and Order.
  // Its "Edit design" comes back to Review in this drawer.
  function toOrder(body, flow) {
    if (!ctx.mountWidget || !flow.product || !flow.product.id) { if (ctx.panel) ctx.panel.close(); return; }
    dropEditListener(flow);
    flow.step = 5;
    body.innerHTML = '';
    body.appendChild(stepNav(3));
    const host = el('div', 'mp-order');
    body.appendChild(host);
    if (ctx.bus) {
      flow.offEdit = ctx.bus.on('resource.editDesign', e => {
        if (!e || e.resourceId !== flow.product.id || e.handled) return;
        e.handled = true;
        flow.step = 3;
        flow.redraw();
      });
    }
    ctx.mountWidget('resourceStudio', host, { resourceId: flow.product.id, title: '', ordersUrl, orderOnly: true, editDesign: true,
      photos: orderPhotos(flow.product) });
  }
  // The product's photos for the order step, the flat print design last (as on Review).
  function orderPhotos(p) {
    return [...(p.photos || []), p.previewUrl].filter(Boolean);
  }
  function dropEditListener(flow) {
    if (typeof flow.offEdit === 'function') flow.offEdit();
    flow.offEdit = null;
  }

  // Opens the drawer. `start` is { templateId, name, instructions? } for a new product, or
  // { product, order? } to review a draft (or an approved product's design), `order` opening at Order.
  function createFlow(start) {
    if (!ctx.panel) return;
    const flow = { step: 1, setup: null, colour: null, stock: null, decoration: null, instructions: start.instructions || '', product: start.product || null,
      busy: false, logo: start.logo || null };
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
          if (gone) return;
          if (flow.setup) {
            const cs = Array.isArray(flow.setup.colours) ? flow.setup.colours : [];
            const ss = Array.isArray(flow.setup.stocks) ? flow.setup.stocks : [];
            const white = cs.find(c => /^white$/i.test(c.key) || /^white$/i.test(c.label || ''));
            flow.colour = cs.length ? (white || cs[0]).key : null;
            flow.stock = ss.length ? ss[0].key : null;
            // An existing product opens with its own colour and material.
            const o = (flow.product && flow.product.options) || {};
            if (o.colour && cs.some(c => c.key === o.colour)) flow.colour = o.colour;
            if (o.stock && ss.some(c => c.key === o.stock)) flow.stock = o.stock;
            const ds = decorationsOf(flow.setup);
            flow.decoration = ds.length ? ((ds.find(d => d.key === o.decoration) || ds[0]).key) : null;
            // Colours a buyer may choose at order; null means the product is always flow.colour.
            flow.colours = buyerColours(o, cs);
          }
          if (flow.product) flow.step = 3;
          flow.redraw = draw;
          openFlow = flow;
          if (start.order && flow.setup) orderChecked(body, flow);
          else draw();
        })();
        return () => { gone = true; dropEditListener(flow); if (openFlow === flow) openFlow = null; };
      },
    });
  }

  function stepNav(now) {
    const nav = el('ol', 'mp-stepnav');
    nav.setAttribute('aria-label', 'Steps');
    DRAWER_STEPS.forEach((label, i) => {
      const li = el('li', 'mp-stepnav-item' + (i < now ? ' mp-stepnav-done' : ''));
      if (i === now) li.setAttribute('aria-current', 'step');
      li.append(el('span', 'mp-stepnav-num', String(i + 1)), el('span', 'mp-stepnav-label', label));
      nav.appendChild(li);
    });
    return nav;
  }

  function paintStep(body, flow) {
    dropEditListener(flow);
    body.innerHTML = '';
    if (!flow.setup) {
      const p = el('p', 'mp-error', flow.error || 'The product could not be loaded.');
      p.setAttribute('role', 'alert');
      body.appendChild(p);
      return;
    }
    // Published sits on the last step: the next thing is ordering.
    body.appendChild(stepNav(Math.min(flow.step - 1, 3)));
    const msg = el('p', 'mp-muted');
    msg.setAttribute('role', 'status');
    if (flow.step === 1) stepOptions(body, flow, msg);
    else if (flow.step === 2) stepDesign(body, flow, msg);
    else if (flow.step === 3) stepReview(body, flow, msg);
    else stepPublished(body, flow, msg);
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

  // The photo id inside a catalogue photo or mockup URL (…/photos/{id} or …/mockups/{t}/{id}).
  const photoIdOf = u => { const m = /\/(?:photos|mockups\/[^/?]+)\/([^/?]+)/.exec(u || ''); return m ? decodeURIComponent(m[1]) : null; };

  // "Show it on…": the photos named for what they show (a coffee bag, a jar), when there are two or
  // more. Only the picture changes, never the design or the price. Fills in once the choices load.
  function showOnRow(templateId, currentId, onPick) {
    const box = el('fieldset', 'mp-showon');
    box.hidden = true;
    box.appendChild(el('legend', 'mp-heading', 'Show it on…'));
    const row = el('div', 'mp-chips');
    box.append(row, el('p', 'mp-muted', 'Only the photo changes. Your design prints the same.'));
    const sample = [{ photoId: 'p1', showsOn: 'Coffee bag' }, { photoId: 'p2', showsOn: 'Jar' }, { photoId: 'p3', showsOn: 'Just the label' }];
    const load = simulate || !templateId ? Promise.resolve(simulate ? sample : [])
      : fetch(`/api/client/templates/${encodeURIComponent(templateId)}/photo-choices`, { headers: HEADERS })
        .then(r => (r.ok ? r.json() : [])).catch(() => []);
    load.then(list => {
      if (!Array.isArray(list) || list.length < 2) return;
      let cur = list.some(c => c.photoId === currentId) ? currentId : null;
      list.forEach(c => {
        const b = button(c.showsOn, 'mp-chip', async () => {
          if (c.photoId === cur) return;
          const ok = await onPick(c.photoId);
          if (ok === false) return;
          cur = c.photoId;
          row.querySelectorAll('.mp-chip').forEach((x, j) => x.setAttribute('aria-pressed', String(list[j].photoId === cur)));
        });
        b.setAttribute('aria-pressed', String(c.photoId === cur));
        row.appendChild(b);
      });
      box.hidden = false;
    });
    return box;
  }

  // A row of choices; `swatch` gives each a colour dot when the product names its hex.
  function choiceRow(label, items, current, onPick, swatch) {
    const row = el('div', 'mp-chips');
    row.setAttribute('role', 'group');
    row.setAttribute('aria-label', label);
    items.forEach(c => {
      const b = button('', 'mp-chip' + (swatch ? ' mp-swatch' : ''), () => {
        row.querySelectorAll('.mp-chip').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
        onPick(c);
      });
      if (swatch) {
        const dot = el('span', 'mp-swatch-dot');
        if (c.hex) dot.style.setProperty('--mp-swatch', c.hex); // the product's own colour, from its data
        else dot.classList.add('mp-swatch-none');
        b.appendChild(dot);
      }
      b.appendChild(document.createTextNode(c.label || c.key));
      b.setAttribute('aria-pressed', String(current === c.key));
      row.appendChild(b);
    });
    return row;
  }

  // The colours a buyer may choose (two or more of the product's own), else null: always one colour.
  function buyerColours(o, colours) {
    const list = Array.isArray(o && o.colours) ? o.colours.filter(k => (colours || []).some(c => c.key === k)) : [];
    return list.length > 1 ? list : null;
  }

  const sameSet = (a, b) => {
    const x = (a || []).slice().sort().join('|');
    const y = (b || []).slice().sort().join('|');
    return x === y;
  };

  // "When someone buys it": always the chosen colour, or the buyer picks from colours the client ticks.
  function colourMode(sec, flow, colours, name) {
    const box = el('div', 'mp-colour-mode');
    sec.appendChild(box);
    const draw = () => {
      box.innerHTML = '';
      box.appendChild(el('span', 'mp-card-sub', 'When someone buys it'));
      const modes = [
        { key: 'fixed', label: `Always ${name(flow.colour)}` },
        { key: 'buyer', label: 'Let the buyer choose' },
      ];
      box.appendChild(choiceRow('When someone buys it', modes, flow.colours ? 'buyer' : 'fixed', m => {
        if (m.key === 'fixed') flow.colours = null;
        else if (!flow.colours) flow.colours = colours.map(c => c.key);
        draw();
      }));
      if (!flow.colours) {
        box.appendChild(el('p', 'mp-muted', `Every order is ${name(flow.colour)}.`));
        return;
      }
      const ticks = el('div', 'mp-chips');
      ticks.setAttribute('role', 'group');
      ticks.setAttribute('aria-label', 'Colours a buyer can choose');
      colours.forEach(c => {
        const isDefault = c.key === flow.colour;
        const on = isDefault || flow.colours.includes(c.key);
        const b = button('', 'mp-chip mp-swatch', () => {
          if (isDefault) return;
          const next = flow.colours.includes(c.key) ? flow.colours.filter(k => k !== c.key) : [...flow.colours, c.key];
          flow.colours = next.includes(flow.colour) ? next : [flow.colour, ...next];
          draw();
        });
        const dot = el('span', 'mp-swatch-dot');
        if (c.hex) dot.style.setProperty('--mp-swatch', c.hex); // the product's own colour, from its data
        else dot.classList.add('mp-swatch-none');
        b.append(dot, document.createTextNode((c.label || c.key) + (isDefault ? ' · default' : '')));
        b.setAttribute('aria-pressed', String(on));
        if (isDefault) b.setAttribute('aria-disabled', 'true');
        ticks.appendChild(b);
      });
      box.appendChild(ticks);
      const n = flow.colours.length;
      box.appendChild(el('p', 'mp-muted', n > 1
        ? `Buyers choose from ${n} colours. ${name(flow.colour)} is shown first. The design is made to read on all of them.`
        : 'Tick at least one more colour, or keep it one colour.'));
    };
    draw();
    return draw;
  }

  // Step 1, Options: what the product is (colour, material, logo). Size and quantity come at Order.
  function stepOptions(body, flow, msg) {
    const s = flow.setup;
    const colours = Array.isArray(s.colours) ? s.colours : [];
    const stocks = Array.isArray(s.stocks) ? s.stocks : [];
    body.appendChild(el('h3', 'mp-subtitle', s.name));
    // The product as the catalogue shows it; a book printed from the client's own file shows that
    // file on it from Design on.
    const catalogue = s.catalogPhotos || s.photos || [];
    let shots = gallery(inColour(catalogue, flow.colour), s.name);
    if (catalogue.length) {
      body.appendChild(shots.wrap);
      // Shows the shop photo picked here; the new product keeps it first (setShowOn at make).
      body.appendChild(showOnRow(s.templateId, flow.showOn || photoIdOf(catalogue[0]), id => {
        const u = inColour(catalogue, flow.colour).find(x => photoIdOf(x) === id);
        if (!u) return false;
        flow.showOn = id;
        paint(shots.stage, u, images, simulate, s.name);
        shots.wrap.querySelectorAll('.mp-strip-btn').forEach(x => x.setAttribute('aria-pressed', 'false'));
        return true;
      }));
    }
    const pick = el('div', 'mp-picked');
    pick.append(el('span', 'mp-card-sub', [cap(s.category), s.size].filter(Boolean).join(' · ')));
    // openCatalogue's panel.open() takes the drawer over; an explicit close first would let its late
    // popstate close the catalogue.
    const made = flow.product && flow.product.id ? flow.product : null;
    if (!made) pick.appendChild(button('Choose another product', 'mp-link', () => openCatalogue(flow.logo)));
    body.appendChild(pick);

    if (colours.length) {
      const sec = section(body, 'Colour');
      const head = sec.querySelector('.mp-heading');
      const name = c => (colours.find(x => x.key === c) || {}).label || c;
      head.textContent = `Colour · ${name(flow.colour)}`;
      if (colours.some(c => c.hex) && catalogue.length) head.appendChild(el('span', 'mp-note-tag', 'photos follow it'));
      let redrawMode = null;
      sec.appendChild(choiceRow('Colour', colours, flow.colour, c => {
        flow.colour = c.key;
        // the default is always one of the buyer's colours
        if (flow.colours && !flow.colours.includes(c.key)) flow.colours = [c.key, ...flow.colours];
        head.firstChild.textContent = `Colour · ${name(c.key)}`;
        if (redrawMode) redrawMode();
        if (catalogue.length) {
          const next = gallery(inColour(catalogue, flow.colour), s.name);
          shots.wrap.replaceWith(next.wrap);
          shots = next;
        }
      }, true));
      sec.appendChild(el('p', 'mp-muted', 'Only colours our printers stock. A photo we cannot recolour is shown as shot.'));
      if (colours.length > 1) redrawMode = colourMode(sec, flow, colours, name);
    }
    if (stocks.length > 1) {
      const sec = section(body, 'Material');
      sec.appendChild(choiceRow('Material', stocks, flow.stock, c => { flow.stock = c.key; }));
    } else if (stocks.length === 1) {
      section(body, 'Material').appendChild(el('span', 'mp-kit-chip', stocks[0].label || stocks[0].key));
    }
    const decorations = decorationsOf(s);
    if (decorations.length) {
      const sec = section(body, 'Decoration');
      const note = el('p', 'mp-muted');
      const was = made ? ((made.options || {}).decoration || decorations[0].key) : null;
      const explain = () => {
        const d = decorations.find(x => x.key === flow.decoration) || decorations[0];
        const how = d.method === 'embroidery'
          ? 'Stitched in thread: bold shapes, a few colours, no fine text.'
          : d.method === 'engraving' ? 'Engraved: one tone, cut into the surface.'
            : 'Printed in full colour: fine detail and small text hold up.';
        note.textContent = made && remakes(s, was, flow.decoration)
          ? `${how} Your design is made again to fit it, without using a design.` : how;
      };
      sec.appendChild(choiceRow('Decoration', decorations, flow.decoration, d => { flow.decoration = d.key; explain(); }));
      explain();
      sec.appendChild(note);
    }
    if (flow.logo && !made) {
      const sec = section(body, 'Logo');
      sec.appendChild(logoPin(flow));
    }
    const actions = el('div', 'mp-actions');
    if (!made) {
      actions.appendChild(el('p', 'mp-muted mp-actions-note', 'Size and quantity come when you order.'));
      actions.appendChild(button('Next: Design', 'mp-btn mp-btn-primary', () => { flow.step = 2; flow.redraw(); }));
      body.appendChild(actions);
      return;
    }
    // Already made: a new colour or material keeps the design and redraws the photos (no design used).
    const o = made.options || {};
    const wanted = () => (flow.colours && flow.colours.length > 1 ? flow.colours : null);
    const wasDecoration = decorations.length ? (o.decoration || decorations[0].key) : null;
    const decorationDiffers = () => (flow.decoration || null) !== wasDecoration;
    const differs = () => (flow.colour || null) !== (o.colour || null) || (flow.stock || null) !== (o.stock || null)
      || !sameSet(wanted(), buyerColours(o, colours)) || decorationDiffers();
    actions.appendChild(el('p', 'mp-muted mp-actions-note', made.status === 'DRAFT'
      ? 'Same design, new photos. No design used.'
      : 'Same design, no design used. A new colour, material, decoration or colour choice needs your approval again.'));
    const save = button('Back to review', 'mp-btn mp-btn-primary', async () => {
      if (!differs()) { flow.step = 3; flow.redraw(); return; }
      if (simulate) {
        const opts = { ...o, colour: flow.colour, stock: flow.stock };
        if (flow.decoration) opts.decoration = flow.decoration;
        if (wanted()) opts.colours = wanted(); else delete opts.colours;
        flow.product = { ...made, options: opts };
        flow.step = 3;
        flow.redraw();
        return;
      }
      save.disabled = true;
      const remake = decorationDiffers() && remakes(s, wasDecoration, flow.decoration);
      msg.textContent = remake ? 'Making your design again for the new decoration. This can take a minute…' : 'Updating the photos…';
      try {
        // A new decoration first: it may remake the design for its limits (never through the options PATCH).
        if (decorationDiffers()) {
          await send('POST', `/api/client/products/${encodeURIComponent(made.id)}/decoration`, { decoration: flow.decoration });
        }
        const next = { ...o };
        if (flow.colour) next.colour = flow.colour;
        if (flow.stock) next.stock = flow.stock;
        if (flow.decoration) next.decoration = flow.decoration;
        if (wanted()) next.colours = wanted(); else delete next.colours;
        await send('PATCH', `/api/client/resources/${encodeURIComponent(made.id)}`, next);
        flow.product = await send('GET', `/api/client/products/${encodeURIComponent(made.id)}`);
        changed(flow.product);
        flow.step = 3;
        flow.redraw();
      } catch (e) {
        msg.textContent = failText(e, 'Updating it');
        save.disabled = false;
      }
    });
    actions.appendChild(save);
    body.appendChild(actions);
  }

  // How many designs are left this month, as a bar of the month's designs.
  function creditMeter(s, inc) {
    const box = el('div', 'mp-meter');
    if (s.designsRemaining == null || !s.designsPerMonth) {
      box.appendChild(el('p', 'mp-muted', `Making this includes ${inc} rounds of changes.`));
      return box;
    }
    const left = Math.max(0, Number(s.designsRemaining));
    const total = Math.max(left, Number(s.designsPerMonth));
    if (total <= 24) {
      const bar = el('div', 'mp-meter-bar');
      bar.setAttribute('aria-hidden', 'true');
      for (let i = 0; i < total; i++) {
        // used first, then the one this design takes, then what is left after it
        const used = i < total - left;
        const next = i === total - left;
        bar.appendChild(el('span', 'mp-meter-seg' + (used ? ' mp-meter-used' : next ? ' mp-meter-next' : '')));
      }
      box.appendChild(bar);
    }
    const p = el('p', 'mp-muted');
    const b = el('b', null, `${left} of ${total}`);
    p.append(b, document.createTextNode(left > 0
      ? ` designs left this month. Making this uses 1, and includes ${inc} rounds of changes.`
      : ' designs left this month. More become available next month.'));
    box.appendChild(p);
    return box;
  }

  // Step 2, Design: what to tell the designer, and what making it costs.
  function stepDesign(body, flow, msg) {
    const s = flow.setup;
    const inc = included(s);
    const book = !!s.madeFrom;
    body.appendChild(el('h3', 'mp-subtitle', book ? 'Your book' : 'Design'));
    const strip = (s.photos || []).length ? gallery(inColour(s.photos, flow.colour).slice(0, book ? undefined : 4), s.name) : null;
    // A book shows the client's own file on it (front, back, open) at full size, then its pages.
    if (strip) { if (!book) strip.wrap.classList.add('mp-gallery-small'); body.appendChild(strip.wrap); }
    if (book && s.fileAssetId) body.appendChild(lookInside(s.fileAssetId, s.name, s.pageCount, s.templateId));
    let area = null;
    if (s.designable) {
      const id = `mp-instr-${Math.random().toString(36).slice(2, 8)}`;
      const label = el('label', 'mp-heading', 'Anything to tell the designer? (optional)');
      label.htmlFor = id;
      area = el('textarea', 'mp-textarea');
      area.id = id;
      area.rows = 4;
      area.maxLength = 2000;
      area.placeholder = 'For example: small symbol on the front, centred. Keep it quiet.';
      area.value = flow.instructions;
      area.addEventListener('input', () => { flow.instructions = area.value; });
      const starters = el('div', 'mp-chips');
      starters.setAttribute('role', 'group');
      starters.setAttribute('aria-label', 'Starting points');
      STARTERS.forEach(x => starters.appendChild(button(x.label, 'mp-chip', () => {
        area.value = x.text;
        flow.instructions = x.text;
        area.focus();
      })));
      // Same block as "Ask for a change" on Review: both are words for the designer.
      const card = el('div', 'mp-change');
      card.append(label, area, starters,
        el('p', 'mp-muted mp-change-note', 'Leave it blank and the designer follows your brand book.'));
      body.appendChild(card);
    } else if (book) {
      body.appendChild(el('p', 'mp-muted', `Printed from your ${s.madeFrom}, page for page. Nothing is designed, so it uses no design.`));
    } else {
      body.appendChild(el('p', 'mp-muted', 'This product is laid out from your brand automatically.'));
    }
    if (s.sides && s.sides.length) {
      const row = el('div', 'mp-kit');
      row.appendChild(el('span', 'mp-card-sub', 'Printed on'));
      s.sides.forEach(x => row.appendChild(el('span', 'mp-kit-chip', `${x.label || cap(x.key)}${x.size ? ` · ${x.size}` : ''}`)));
      body.appendChild(row);
    }
    if (!book) body.appendChild(creditMeter(s, inc));
    const actions = el('div', 'mp-actions');
    actions.appendChild(button('Back', 'mp-btn', () => { flow.step = 1; flow.redraw(); }));
    const make = button('', 'mp-btn mp-btn-primary mp-btn-stack', async () => {
      if (simulate) {
        flow.product = { ...sampleDraft(s), options: { ...(flow.colour ? { colour: flow.colour } : {}),
          ...(flow.colours && flow.colours.length > 1 ? { colours: flow.colours } : {}), ...(flow.stock ? { stock: flow.stock } : {}),
          ...(flow.decoration ? { decoration: flow.decoration } : {}) } };
        flow.step = 3;
        flow.redraw();
        return;
      }
      make.disabled = true;
      msg.textContent = book ? 'Preparing your book from your brand book…'
        : `Designing your ${s.name.toLowerCase()}. This can take a minute…`;
      try {
        flow.product = await waitFor(book ? 'Preparing your book' : `Making your ${s.name.toLowerCase()}`, () => send('POST', '/api/client/products/drafts',
          { templateId: s.templateId, colour: flow.colour, stock: flow.stock, decoration: flow.decoration,
            instructions: area ? area.value : null,
            colours: flow.colours && flow.colours.length > 1 ? flow.colours : null,
            logoVersion: flow.logo ? flow.logo.version : null, colourway: flow.logo ? flow.logo.colourway : null,
            photoId: flow.showOn || null }));
        if (s.designsRemaining != null) s.designsRemaining = Math.max(0, s.designsRemaining - 1);
        flow.step = 3;
        changed(flow.product);
        flow.redraw();
      } catch (e) {
        msg.textContent = failText(e, 'Making it');
        make.disabled = false;
      }
    });
    make.appendChild(document.createTextNode('Make it'));
    if (!book && s.designsRemaining != null) {
      make.appendChild(el('small', null, `Uses 1 design · ${Math.max(0, s.designsRemaining - 1)} left after`));
    }
    make.disabled = !book && spent(s);
    actions.appendChild(make);
    body.appendChild(actions);
  }

  // Step 3, Review: the design on every photo, its versions, changes, and Approve and publish.
  function stepReview(body, flow, msg) {
    const s = flow.setup;
    const p = flow.product;
    const draft = p.status === 'DRAFT';
    const inc = included(s, p);
    const used = Math.min(inc, Number(p.changesUsed) || 0);
    const head = el('div', 'mp-drawer-top');
    head.append(el('h3', 'mp-subtitle', p.name), pill(p.status));
    body.appendChild(head);
    // The photos first, then the flat design itself: what goes to the printer.
    const shots = (p.photos && p.photos.length) ? [...p.photos, p.previewUrl].filter(Boolean) : [p.previewUrl].filter(Boolean);
    const g = gallery(shots, `${p.name}`);
    if (!shots.length) {
      g.stage.appendChild(el('span', 'mp-card-sub', simulate
        ? 'Preview mode: no design is made here. In a live session the design appears on every photo of the product.'
        : 'The preview appears here.'));
    }
    body.appendChild(g.wrap);
    // The proof reviewer still doubted the last version: say so, so the client looks closely.
    if (p.reviewNote && p.status !== 'ORDERED' && p.status !== 'RETIRED') {
      const flag = el('div', 'mp-flag');
      flag.setAttribute('role', 'note');
      // One plain line; the reviewer's own words (often technical) only on request.
      const more = document.createElement('details');
      more.className = 'mp-flag-more';
      more.append(el('summary', '', 'What it noticed'), el('p', 'mp-muted', p.reviewNote));
      flag.append(el('strong', '', 'Worth a close look'),
        el('p', '', 'Our design check had one doubt it could not settle. Look at the photos before you order.'), more);
      body.appendChild(closable(flag, 'review:' + p.id + ':' + p.reviewNote, 'Design check note'));
    }
    const o = p.options || {};
    const offered = buyerColours(o, flow.setup.colours);
    const lbl = k => ((flow.setup.colours || []).find(x => x.key === k) || {}).label || k;
    const open = p.status !== 'ORDERED' && p.status !== 'RETIRED';
    // The colour whose logo the "on this colour only" control changes: the one picked in the strip.
    if (!flow.toneColour || !(offered || []).includes(flow.toneColour)) flow.toneColour = o.colour || null;
    let strip = null;
    let toneBox = null;
    // Sold in several colours: the design on each of them, so the client approves it on all.
    const paintStrip = report => {
      if (!strip) return;
      strip.innerHTML = '';
      const per = (report && report.setting && report.setting.colours) || {};
      offered.forEach(k => {
        const c = report && report.supported ? (report.colours || []).find(x => x.key === k) : null;
        const u = report ? withTone(shots[0], k, report) : (k === o.colour ? shots[0] : withColour(shots[0], k).replace(/&tone=[^&]*/, ''));
        const b = button('', 'mp-strip-btn', () => {
          paint(g.stage, u, images, simulate, `${p.name}, ${lbl(k)}`);
          strip.querySelectorAll('.mp-strip-btn').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
          flow.toneColour = k;
          if (toneBox && report) paintTones(report);
        });
        b.setAttribute('aria-label', lbl(k) + (c && c.hardToSee ? ', logo hard to see' : '') + (per[k] ? ', logo colour changed' : ''));
        b.setAttribute('aria-pressed', String(k === flow.toneColour));
        const t = el('span', 'mp-thumb');
        paint(t, u, images, simulate, '');
        // The badges sit beside the thumb, not in it: painting the picture replaces the thumb's content.
        const face = el('span', 'mp-strip-face');
        face.appendChild(t);
        if (c && c.hardToSee) face.appendChild(el('span', 'mp-strip-hard', 'Hard to see'));
        if (per[k]) face.appendChild(el('span', 'mp-strip-dot'));
        b.append(face, el('span', 'mp-strip-label', lbl(k)));
        strip.appendChild(b);
      });
    };
    if (offered && shots.length) {
      const each = el('div', 'mp-kit');
      each.appendChild(el('span', 'mp-card-sub', 'On every colour'));
      strip = el('div', 'mp-strip');
      strip.setAttribute('role', 'group');
      strip.setAttribute('aria-label', 'The design on each colour');
      each.appendChild(strip);
      body.appendChild(each);
      paintStrip(flow.tones && flow.tones.id === p.id ? flow.tones.report : null);
    }
    // The logo colour: Auto (what reads best on each colour), the logo's own colours, dark or light,
    // for every colour and for one colour on its own. Only for designs printed without a background.
    const saveTone = async (next, chips) => {
      if (simulate) { msg.textContent = 'Preview: nothing changes.'; return; }
      if (!draft && !window.confirm('Changing the logo colour means approving this product again before it can be ordered. Go ahead?')) return;
      toneBox.querySelectorAll('button').forEach(b => { b.disabled = true; });
      msg.textContent = 'Updating the photos…';
      try {
        flow.product = await waitFor('Changing the logo colour', async () => {
          await send('PATCH', `/api/client/resources/${encodeURIComponent(p.id)}`, { ...o, logoTone: next });
          return send('GET', `/api/client/products/${encodeURIComponent(p.id)}`);
        });
        flow.tones = null;
        changed(flow.product);
        live.textContent = 'Logo colour changed.';
        flow.redraw();
      } catch (e) {
        msg.textContent = failText(e, 'Changing the logo colour');
        toneBox.querySelectorAll('button').forEach(b => { b.disabled = false; });
      }
    };
    const chipRow = (label, keys, current, onPick) => {
      const row = el('div', 'mp-chips');
      row.setAttribute('role', 'group');
      row.setAttribute('aria-label', label);
      keys.forEach(k => {
        const b = button(k === 'same' ? 'Same as all' : TONE_LABELS[k], 'mp-chip', () => { if (k !== current) onPick(k); });
        b.setAttribute('aria-pressed', String(k === current));
        row.appendChild(b);
      });
      return row;
    };
    const paintTones = report => {
      toneBox.innerHTML = '';
      if (!report || !report.supported) { toneBox.hidden = true; return; }
      toneBox.hidden = false;
      const set = report.setting || { all: 'auto', colours: {} };
      const per = set.colours || {};
      const choices = report.choices || ['dark', 'light'];
      toneBox.appendChild(el('span', 'mp-heading', 'Logo colour'));
      if (!open) {
        const c = (report.colours || []).find(x => x.key === o.colour);
        toneBox.appendChild(el('p', 'mp-muted', TONE_LABELS[c ? c.tone : set.all] || 'Auto'));
        return;
      }
      toneBox.appendChild(chipRow('Logo colour on every colour', ['auto', ...choices], set.all,
        k => saveTone({ all: k, colours: {} })));
      toneBox.appendChild(el('p', 'mp-muted mp-change-note', set.all === 'auto'
        ? 'Auto uses whatever reads best on each product colour.'
        : `The logo prints ${set.all === 'brand' ? 'in its own colours' : set.all} on every colour.`));
      const k = flow.toneColour;
      const c = k && (report.colours || []).find(x => x.key === k);
      if (offered && offered.length > 1 && c) {
        const one = el('div', 'mp-tone-one');
        one.appendChild(el('span', 'mp-card-sub', `Logo on ${lbl(k)} only`));
        one.appendChild(chipRow(`Logo colour on ${lbl(k)} only`, ['same', ...choices], per[k] || 'same', t => {
          const colours = { ...per };
          if (t === 'same') delete colours[k]; else colours[k] = t;
          saveTone({ all: set.all, colours });
        }));
        toneBox.appendChild(one);
      }
      const hard = hardColours(p, flow.setup, report);
      if (hard.length) {
        const flag = el('div', 'mp-flag');
        flag.setAttribute('role', 'note');
        flag.append(el('strong', '', `The logo is hard to see on ${hard.map(x => x.label || x.key).join(', ')}`),
          el('p', 'mp-muted', 'Pick another logo colour for ' + (hard.length === 1 ? 'it' : 'them') + ', or order it as it is.'));
        toneBox.appendChild(closable(flag, 'hard:' + p.id + ':' + hard.map(x => x.key).join(','), 'Logo visibility note'));
      }
    };
    if (!simulate) {
      toneBox = el('div', 'mp-tone');
      toneBox.hidden = true;
      body.appendChild(toneBox);
      const ready = r => { if (!toneBox.isConnected) return; paintTones(r); paintStrip(r); };
      if (flow.tones && flow.tones.id === p.id) ready(flow.tones.report);
      else loadTones(flow).then(ready);
    }
    if (p.status !== 'ORDERED' && p.status !== 'RETIRED'
      && (flow.setup.colours || []).length + (flow.setup.stocks || []).length + decorationsOf(flow.setup).length > 1) {
      const row = el('div', 'mp-picked');
      row.appendChild(el('span', 'mp-card-sub', optionsLine(o, flow.setup) || 'Options'));
      row.appendChild(button(decorationsOf(flow.setup).length ? 'Change options' : 'Change colour or material', 'mp-link',
        () => { flow.step = 1; flow.redraw(); }));
      body.appendChild(row);
    }
    if (draft && p.rounds && p.rounds.length) body.appendChild(versions(flow, msg));
    // The file the printer gets, to open as it is.
    const printFile = (p.files || []).find(f => /pdf/.test(f.mime || '')) || (p.files || [])[0];
    if (printFile && p.artworkAssetId) {
      const a = el('a', 'mp-link', /pdf/.test(printFile.mime || '') ? 'Open the print file (PDF)' : 'Open the print file');
      a.href = `/api/client/library/assets/${encodeURIComponent(p.artworkAssetId)}/files/${encodeURIComponent(printFile.key)}?download=false`;
      a.target = '_blank';
      a.rel = 'noopener';
      body.appendChild(a);
    }

    let area = null;
    let changeCard = null;
    if (s.designable && p.status !== 'ORDERED') {
      changeCard = el('div', 'mp-change');
      const id = `mp-fb-${Math.random().toString(36).slice(2, 8)}`;
      const label = el('label', 'mp-heading', 'Ask for a change');
      label.htmlFor = id;
      area = el('textarea', 'mp-textarea');
      area.id = id;
      area.rows = 4;
      area.maxLength = 2000;
      area.placeholder = 'For example: make the symbol smaller and use the darker blue.';
      const left = inc - used;
      const note = el('p', 'mp-muted mp-change-note', left > 0
        ? `${left} of ${inc} included ${left === 1 ? 'change' : 'changes'} left on this design.`
        : `The ${inc} included changes are used. Another change uses 1 design${s.designsRemaining != null ? ` (${s.designsRemaining} left this month)` : ''} and gives this design ${inc} more.`);
      changeCard.append(label, area, note);
      if (!draft) changeCard.appendChild(el('p', 'mp-muted mp-change-note', 'A change makes a new version for you to approve again.'));
      const note2 = leftOutNotice(p, area);
      if (note2) body.appendChild(note2);
      body.appendChild(changeCard);
    }

    const actions = el('div', 'mp-actions');
    const all = [];
    const paidNext = () => used >= inc;
    const lock = on => all.forEach(b => { b.disabled = on || (b === changeBtn && paidNext() && spent(s)); });
    let changeBtn = null;
    if (area) {
      changeBtn = button('Ask for this change', 'mp-btn', async () => {
        if (!area.value.trim()) { msg.textContent = 'Say what to change first.'; area.focus(); return; }
        if (simulate) { msg.textContent = 'Preview: nothing changes.'; return; }
        if (paidNext() && !window.confirm(`This change uses 1 of your ${s.designsRemaining != null ? s.designsRemaining : ''} designs left this month, and gives this design ${inc} more included changes. Go ahead?`.replace('  ', ' '))) return;
        lock(true);
        msg.textContent = 'Making the change. This can take a minute…';
        try {
          flow.product = await waitFor('Making the change', () => send('POST', `/api/client/products/${encodeURIComponent(p.id)}/changes`, { feedback: area.value }));
          // a change the designer could make none of is not counted, so it used no design either
          if (paidNext() && !flow.product.changeNotCounted && s.designsRemaining != null) s.designsRemaining = Math.max(0, s.designsRemaining - 1);
          changed(flow.product);
          flow.redraw();
        } catch (e) {
          msg.textContent = failText(e, 'Changing it');
          lock(false);
        }
      });
      changeBtn.classList.add('mp-change-btn');
      changeCard.appendChild(changeBtn);
    }
    if (draft) {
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
      const publish = button('', 'mp-btn mp-btn-primary mp-btn-stack', async () => {
        if (simulate) { flow.product = { ...p, status: 'READY' }; flow.step = 4; flow.redraw(); return; }
        lock(true);
        msg.textContent = 'Publishing…';
        try {
          flow.product = await send('POST', `/api/client/products/${encodeURIComponent(p.id)}/accept`);
          changed(flow.product);
          live.textContent = `Your ${p.name.toLowerCase()} is published to your products.`;
          flow.step = 4;
          flow.redraw();
        } catch (e) {
          msg.textContent = failText(e, 'Publishing');
          lock(false);
        }
      });
      publish.append(document.createTextNode('Approve and publish'), el('small', null, 'Adds it to your products · no design used'));
      all.push(discard, publish);
      if (changeBtn) all.push(changeBtn);
      actions.append(discard, publish);
    } else {
      if (changeBtn) all.push(changeBtn);
      const order = ctx.mountWidget && p.status !== 'RETIRED'
        ? button(p.status === 'ORDERED' ? 'Order again' : 'Order', 'mp-btn mp-btn-primary', () => orderChecked(body, flow)) : null;
      if (order) all.push(order);
      if (order) actions.append(order);
    }
    lock(false);
    body.appendChild(actions);
  }

  // Published: the product is on the shelf. Buy it now, or go back to Home with it highlighted.
  function stepPublished(body, flow) {
    const p = flow.product;
    const card = el('div', 'mp-published');
    card.appendChild(el('span', 'mp-published-ok', '✓ Published to your products'));
    const shots = (p.photos && p.photos.length) ? p.photos : [p.previewUrl].filter(Boolean);
    card.appendChild(gallery(shots.slice(0, 1), p.name).wrap);
    card.appendChild(el('h3', 'mp-subtitle', p.name));
    const facts = optionsLine(p.options || {}, flow.setup);
    card.appendChild(el('p', 'mp-muted', `${facts ? facts + '. ' : ''}Ready to order whenever you like.`));
    body.appendChild(card);
    const actions = el('div', 'mp-actions');
    actions.appendChild(button('Done, show it on Home', 'mp-btn', () => {
      if (ctx.panel) ctx.panel.close();
      showOnHome(p.id);
    }));
    if (ctx.mountWidget) actions.appendChild(button('Buy it', 'mp-btn mp-btn-primary', () => orderChecked(body, flow)));
    body.appendChild(actions);
  }

  // Highlights a product on the shelf: this page's shelf if it has one, else Home's.
  function showOnHome(id) {
    const e = { productId: id, handled: false };
    if (ctx.bus) ctx.bus.emit('product.highlight', e);
    else if (!hostOnly) { highlight(id); return; }
    if (!e.handled && homeUrl) window.location.href = `${homeUrl}${homeUrl.includes('?') ? '&' : '?'}highlight=${encodeURIComponent(id)}`;
  }
  async function highlight(id) {
    st.highlight = id;
    st.filter = 'all';
    await load();
    const c = shelf.querySelector(`[data-product-id="${CSS.escape(id)}"]`);
    if (c) {
      const still = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      c.scrollIntoView({ behavior: still ? 'auto' : 'smooth', block: 'center' });
    }
    setTimeout(() => { if (st.highlight === id) { st.highlight = null; render(); } }, 12000);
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
      const b = button(`Version ${r.version}`, 'mp-chip mp-version', async () => {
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
    now.textContent = `Version ${current}`;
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

  // Order from the shelf: resourceStudio's order step. Its "Edit design" opens the Review step of
  // the creation drawer (the panel hands over; no close first).
  function orderIn(host, p) {
    const off = ctx.bus && p.status !== 'ORDERED' ? ctx.bus.on('resource.editDesign', e => {
      if (!e || e.resourceId !== p.id || e.handled) return;
      e.handled = true;
      createFlow({ product: p });
    }) : null;
    ctx.mountWidget('resourceStudio', host, { resourceId: p.id, title: '', ordersUrl, orderOnly: true,
      editDesign: p.status !== 'ORDERED' });
    return off;
  }

  // "Look inside": the book's own pages as it is bound. The front cover alone, then facing
  // pages, then the back cover alone. Pages are drawn by the server from the client's PDF.
  function lookInside(assetId, name, knownCount, templateId) {
    const base = `/api/client/library/assets/${encodeURIComponent(assetId)}`;
    const box = el('section', 'mp-look');
    box.setAttribute('aria-label', 'Look inside');
    const head = el('div', 'mp-look-head');
    head.appendChild(el('h4', 'mp-heading', 'Look inside'));
    const where = el('span', 'mp-muted');
    where.setAttribute('aria-live', 'polite');
    head.appendChild(where);
    box.appendChild(head);
    const pages = el('div', 'mp-look-pages');
    box.appendChild(pages);
    const bar = el('div', 'mp-look-bar');
    const prev = button('Previous', 'mp-btn mp-btn-small', () => go(at - 1));
    const next = button('Next', 'mp-btn mp-btn-small', () => go(at + 1));
    const open = button('Open the PDF', 'mp-btn mp-btn-small mp-btn-quiet', () => {
      if (simulate) { where.textContent = 'The PDF opens for your client, not in preview'; return; }
      window.open(`${base}/files/pdf?download=false`, '_blank', 'noopener');
    });
    bar.append(prev, next, open);
    box.appendChild(bar);
    // Arrow keys turn the pages while the viewer has focus.
    pages.tabIndex = 0;
    pages.addEventListener('keydown', e => {
      if (e.key === 'ArrowLeft') { e.preventDefault(); go(at - 1); }
      if (e.key === 'ArrowRight') { e.preventDefault(); go(at + 1); }
    });

    let spreads = [];
    let at = 0;
    // On a book the covers show as that book prints them (cut to its cover faces).
    const url = n => `${base}/pages/${n}` + (templateId ? `?templateId=${encodeURIComponent(templateId)}` : '');
    const label = n => (n === 1 ? 'Front cover' : n === count ? 'Back cover' : `Page ${n}`);
    let count = 0;
    function build(n) {
      count = n;
      spreads = [[1]];
      let i = 2;
      for (; i + 1 < n; i += 2) spreads.push([i, i + 1]);
      if (i < n) spreads.push([i]);
      if (n > 1) spreads.push([n]);
    }
    function go(i) {
      if (!spreads.length) return;
      at = Math.max(0, Math.min(spreads.length - 1, i));
      const sp = spreads[at];
      pages.innerHTML = '';
      pages.classList.toggle('mp-look-single', sp.length === 1);
      sp.forEach(n => {
        const pg = el('figure', 'mp-look-page');
        const img = el('div', 'mp-look-img');
        paint(img, url(n), images, simulate, `${name}, ${label(n)}`);
        pg.append(img, el('figcaption', 'mp-muted', label(n)));
        pages.appendChild(pg);
      });
      where.textContent = sp.length === 1 ? `${label(sp[0])} · ${count} pages` : `Pages ${sp[0]} and ${sp[1]} of ${count}`;
      prev.disabled = at === 0;
      next.disabled = at === spreads.length - 1;
      // the next spread is ready before it is asked for
      if (!simulate && spreads[at + 1]) spreads[at + 1].forEach(n => images.get(url(n)));
    }
    if (simulate || knownCount) {
      build(knownCount || 24);
      go(0);
    } else {
      where.textContent = 'Loading the pages…';
      prev.disabled = true;
      next.disabled = true;
      send('GET', `${base}/pages`).then(r => {
        if (!r || !r.count) throw new Error('no pages');
        build(r.count);
        go(0);
      }).catch(() => { where.textContent = 'The pages could not be shown. Open the PDF to look inside.'; });
    }
    return box;
  }

  function drawer(body, p) {
    body.classList.add('mp-drawer');
    const top = el('div', 'mp-drawer-top');
    top.append(pill(p.status), el('span', 'mp-muted', p.templateName && p.templateName !== p.name ? p.templateName : sidesText(p.sides)));
    top.appendChild(button('Rename', 'mp-btn mp-btn-quiet mp-rename-btn', () => renameForm(top, p)));
    body.appendChild(top);

    // Stage: product photos first, then each printed side flat.
    const views = [];
    (p.photos || []).forEach((u, i) => views.push({ label: (p.photos.length > 1 ? `Photo ${i + 1}` : 'On the product'), url: u, photo: true }));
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
    // The colour picked in the order step: product photos show it, with the logo colour it takes there.
    let colour = null;
    let tones = null;
    let current = 0;
    const urlOf = v => (v.photo && colour ? withTone(v.url, colour, tones) : v.url);
    const show = i => {
      current = i;
      const v = views[i];
      paint(stage, v && urlOf(v), images, simulate, v ? `${p.name}, ${v.label}` : '');
    };
    if (views.length > 1) {
      const vchips = el('div', 'mp-chips');
      vchips.setAttribute('role', 'group');
      vchips.setAttribute('aria-label', 'Views');
      views.forEach((v, i) => {
        const b = button(v.label, 'mp-chip', () => {
          vchips.querySelectorAll('.mp-chip').forEach((x, j) => x.setAttribute('aria-pressed', String(j === i)));
          show(i);
        });
        b.setAttribute('aria-pressed', String(i === 0));
        vchips.appendChild(b);
      });
      body.appendChild(vchips);
    }
    show(0);
    const photoViews = views.filter(v => v.photo);
    if (photoViews.length > 1) {
      body.appendChild(showOnRow(p.templateId, photoIdOf(photoViews[0].url), async id => {
        const i = views.findIndex(v => v.photo && photoIdOf(v.url) === id);
        if (simulate) { if (i >= 0) show(i); live.textContent = 'Preview: nothing is saved.'; return true; }
        try {
          await send('POST', `/api/client/products/${encodeURIComponent(p.id)}/photo`, { photoId: id });
        } catch (e) {
          live.textContent = failText(e, 'Changing the photo');
          return false;
        }
        if (i >= 0) {
          body.querySelectorAll('.mp-chips[aria-label="Views"] .mp-chip').forEach((x, j) => x.setAttribute('aria-pressed', String(j === i)));
          show(i);
        }
        live.textContent = 'Your product now shows on this photo first.';
        changed(p);
        return true;
      }));
    }
    if (p.madeFrom && p.artworkAssetId) body.appendChild(lookInside(p.artworkAssetId, p.name, p.pageCount, p.templateId));
    const offColour = ctx.bus ? ctx.bus.on('resource.colour', async e => {
      if (!e || e.resourceId !== p.id || !e.colour) return;
      colour = String(e.colour);
      if (!tones && !simulate) tones = await loadTones({ product: p });
      // A flat side stays as it is; only switch to a photo when one is on show.
      if (!views[current] || !views[current].photo) {
        const first = views.findIndex(v => v.photo);
        if (first < 0) return;
        body.querySelectorAll('.mp-chips[aria-label="Views"] .mp-chip').forEach((x, j) => x.setAttribute('aria-pressed', String(j === first)));
        current = first;
      }
      show(current);
    }) : null;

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
    let offEdit = null;
    const orderBtn = button(p.status === 'INCLUDED' && p.freeQty > 0 ? `Order ${p.freeQty} free`
      : p.status === 'ORDERED' ? 'Order again' : p.status === 'DRAFT' ? 'Review and order' : 'Order', 'mp-btn mp-btn-primary', async () => {
      if (studio || !ctx.mountWidget) return;
      studio = true;
      // A yes first when the logo is hard to see on a colour that can be ordered; no opens Review.
      if (!simulate) {
        const probe = { product: p, setup: null };
        try { probe.setup = await send('GET', `/api/client/products/new/${encodeURIComponent(p.templateId)}`); } catch (e) { probe.setup = null; }
        const hard = hardColours(p, probe.setup, await loadTones(probe));
        if (hard.length && !window.confirm(`The logo is hard to see on ${hard.map(c => c.label || c.key).join(', ')}. `
          + (p.status === 'ORDERED' ? 'Order anyway?' : 'You can change the logo colour on the Review step. Order anyway?'))) {
          studio = false;
          if (p.status !== 'ORDERED') createFlow({ product: p });
          return;
        }
      }
      orderBtn.hidden = true;
      offEdit = orderIn(orderHost, p);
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
    return () => {
      if (typeof offEdit === 'function') offEdit();
      if (typeof offColour === 'function') offColour();
    };
  }

  // Renames a product in place of the drawer's top row; the drawer reopens under the new name.
  function renameForm(top, p) {
    const form = el('form', 'mp-rename');
    form.setAttribute('data-busy', 'off');
    const id = `mp-rename-${p.id}`;
    const label = el('label', 'mp-rename-label', 'Name');
    label.htmlFor = id;
    const input = document.createElement('input');
    input.type = 'text';
    input.id = id;
    input.className = 'mp-input';
    input.maxLength = 80;
    input.value = p.name || '';
    input.setAttribute('autocomplete', 'off');
    const hint = el('span', 'mp-muted', 'Leave it empty to go back to the default name.');
    const note = el('span', 'mp-muted');
    note.setAttribute('role', 'status');
    const save = button('Save', 'mp-btn mp-btn-primary', null);
    save.type = 'submit';
    const cancel = button('Cancel', 'mp-btn mp-btn-quiet', () => { form.replaceWith(top); });
    const row = el('div', 'mp-rename-row');
    row.append(input, save, cancel);
    form.append(label, row, hint, note);
    form.addEventListener('submit', async ev => {
      ev.preventDefault();
      const name = input.value.trim();
      if (simulate) { note.textContent = 'Preview: nothing changes.'; return; }
      save.disabled = true;
      try {
        const r = await fetch(`/api/client/products/${encodeURIComponent(p.id)}/name`,
          { method: 'POST', headers: { ...HEADERS, 'Content-Type': 'application/json' }, body: JSON.stringify({ name }) });
        if (!r.ok) {
          const e = await r.json().catch(() => ({}));
          throw new Error(e.message || 'That did not work. Try again in a moment.');
        }
        const updated = await r.json();
        live.textContent = `Renamed to ${updated.name}.`;
        await load();
        openProduct(updated);
      } catch (e) {
        note.textContent = e.message;
        save.disabled = false;
      }
    });
    top.replaceWith(form);
    input.focus();
    input.select();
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
    if (!hostOnly) {
      offs.push(ctx.bus.on('product.highlight', e => {
        if (!e || e.handled || !e.productId) return;
        e.handled = true;
        highlight(String(e.productId));
      }));
    }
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
    const lit = hostOnly ? null : params.get('highlight');
    if (!make && !open && !lit) return;
    try {
      const u = new URL(location.href);
      u.searchParams.delete('make');
      u.searchParams.delete('open');
      if (lit) u.searchParams.delete('highlight');
      history.replaceState(history.state, '', u.pathname + u.search + u.hash);
    } catch (_) { /* the drawer still opens */ }
    if (lit) highlight(lit);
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
// The last change asked for details we were not given (we never make them up), or could make none
// of it: say so above the change box, and start the change box with what to add.
function leftOutNotice(p, area) {
  const missing = (p.leftOut || []).filter(Boolean);
  if (!missing.length && !p.changeNotCounted) return null;
  const box = el('div', 'mp-flag mp-leftout');
  box.setAttribute('role', 'status');
  const what = listText(missing);
  box.appendChild(el('strong', '', missing.length ? 'We left out ' + what : "We couldn't make that change"));
  box.appendChild(el('p', '', missing.length
    ? `We weren't given ${what}, and we never make up details for you. Tell us and we'll add ${missing.length === 1 && !/s$/.test(missing[0]) ? 'it' : 'them'}.`
    : 'Try saying it another way, or add the details it needs.'));
  if (p.changeNotCounted) box.appendChild(el('p', 'mp-muted', "This change didn't use one of your included changes."));
  if (missing.length && area) {
    const start = 'Add ' + what + ': ';
    const row = el('div', 'mp-leftout-row');
    row.appendChild(button(missing.length === 1 ? 'Add ' + missing[0] : 'Add these details', 'mp-btn', () => {
      area.value = start;
      area.focus();
      area.setSelectionRange(start.length, start.length);
    }));
    box.appendChild(row);
  }
  return closable(box, 'leftout:' + p.id + ':' + (p.artworkAssetId || ''), 'Left-out details note');
}

function listText(items) {
  if (items.length < 2) return items.join('');
  return items.slice(0, -1).join(', ') + ' and ' + items[items.length - 1];
}
function slug(s) {
  return String(s || 'product').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'product';
}
