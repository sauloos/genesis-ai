// Template gallery: the active print templates (GET /api/client/templates) grouped by category,
// filtered by sector. Opened for one asset (config.assetId or ctx.assetId) each card becomes a
// "Use it on…" choice: it emits `template.picked` on ctx.bus and, unless config.launch is
// 'event' (a host such as the Brand kit drawer opens the studio itself), opens resourceStudio in
// the host drawer (ctx.panel; inline below the list only when the host has no drawer), or says it
// is coming soon when that module is not shipped.
// config.suggested adds a "Suggested for you" row on top (the client's free-in-kit items first, then
// the logo-on-product ideas from /api/client/products/ideas); config.categoryFilter adds category chips.
// Without an asset, each printable card offers "Make it mine" and, when the client already has
// one, "Open yours". Both ask the page first over the bus ('product.create' {templateId, name},
// 'product.open' {id}; the myProducts widget answers and sets handled), else go to
// config.myProductsUrl with ?make=<templateId> or ?open=<productId>.
// config.assetKind (the kind of the file being used) lists only the templates that kind may go on;
// a template whose card lists `accepts` (a book printed from a finished file) shows only then.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const BOX_ICON = '<svg class="dcat-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true"><path d="M3.5 7.5 12 3l8.5 4.5v9L12 21l-8.5-4.5z"/><path d="M3.5 7.5 12 12l8.5-4.5M12 12v9"/></svg>';

const money = p => {
  if (!p || p.amount == null) return '';
  try { return new Intl.NumberFormat(undefined, { style: 'currency', currency: p.currency || 'USD', maximumFractionDigits: 2, minimumFractionDigits: Number.isInteger(Number(p.amount)) ? 0 : 2 }).format(Number(p.amount)); }
  catch (_) { return `$${p.amount}`; }
};
const titleCase = s => String(s || 'Other').replace(/[-_]+/g, ' ').replace(/^./, c => c.toUpperCase());

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

const imageCache = new Map();
function fetchBlobUrl(url) {
  if (!imageCache.has(url)) {
    imageCache.set(url, fetch(url, { headers: HEADERS })
      .then(r => (r.ok ? r.blob() : null))
      .then(b => (b ? URL.createObjectURL(b) : null))
      .catch(() => null));
  }
  return imageCache.get(url);
}

function go(base, key, value) {
  const u = new URL(base, location.href);
  u.searchParams.set(key, value);
  location.href = u.pathname + u.search + u.hash;
}

function sampleTemplates() {
  const t = (id, name, category, size, price, sectors, digital) => ({
    id, name, category, assetKind: id, sectorTags: sectors, digitalOnly: !!digital, size,
    previewUrl: null, fromPrice: price == null ? null : { amount: price, currency: 'USD' },
  });
  return [
    t('business-card', 'Business card', 'stationery', '85 × 55 mm', 14, []),
    t('letterhead', 'Letterhead', 'stationery', '210 × 297 mm', 22, []),
    t('flyer', 'Flyer A5', 'marketing', '148 × 210 mm', 19, ['retail', 'hospitality']),
    t('menu', 'Menu', 'marketing', '210 × 297 mm', 24, ['hospitality']),
    t('tee', 'T-shirt front', 'apparel', '300 × 350 mm', 18, ['retail', 'hospitality']),
    t('mug', 'Mug wrap', 'merch', '220 × 90 mm', 12, []),
    t('rollup', 'Roll-up banner', 'signage', '850 × 2000 mm', 78, ['retail']),
    t('avatar', 'Social avatar', 'digital', '1080 × 1080 px', null, [], true),
    { ...t('hardcover-book', 'Premium hardcover photo book', 'books', '210 × 280 mm', 64, []), accepts: ['brand-book'] },
  ];
}

/** The server's accepted-kinds rule, for the preview's sample list. */
function forKind(templates, kind) {
  const listed = t => Array.isArray(t.accepts) && t.accepts.length > 0;
  if (!kind) return templates.filter(t => !listed(t));
  if (templates.some(t => listed(t) && t.accepts.includes(kind))) return templates.filter(t => listed(t) && t.accepts.includes(kind));
  return templates.filter(t => !listed(t));
}

async function launch(ctx, into, config) {
  const studioConfig = { ...config, title: '' };
  if (ctx.panel && ctx.mountWidget) {
    ctx.panel.open({
      title: 'Make it yours',
      mount(body) { ctx.mountWidget('resourceStudio', body, { ...studioConfig, stepper: true }); },
    });
    return;
  }
  into.innerHTML = '';
  const stage = el('div', 'dcat-studio-body');
  try {
    if (!ctx.mountWidget) throw new Error('no mountWidget');
    into.appendChild(stage);
    await ctx.mountWidget('resourceStudio', stage, config);
  } catch (_) {
    into.innerHTML = '';
    const msg = el('p', 'dcat-soon', 'Ordering from here is coming soon. Your design is saved and will be ready to use.');
    msg.setAttribute('role', 'status');
    into.appendChild(msg);
  }
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const assetId = (typeof cfg.assetId === 'string' && cfg.assetId) || ctx.assetId || '';
  const assetKind = typeof cfg.assetKind === 'string' ? cfg.assetKind.trim() : '';
  const simulate = !!ctx.simulate;
  const heading = typeof cfg.title === 'string' ? cfg.title : 'Print & merch';
  const state = { sector: typeof cfg.sector === 'string' ? cfg.sector : '', templates: [], owned: new Map(), shelf: false, category: '', suggestions: [] };
  const startNote = typeof cfg.instructions === 'string' ? cfg.instructions.trim().slice(0, 500) : '';
  const showSuggested = cfg.suggested === true || cfg.suggested === 'true';
  const categoryFilter = cfg.categoryFilter === true || cfg.categoryFilter === 'true';
  const productsUrl = typeof cfg.myProductsUrl === 'string' && cfg.myProductsUrl.trim().startsWith('/') ? cfg.myProductsUrl.trim() : '';

  container.classList.add('dcat-panel');
  container.innerHTML = '';
  if (heading) container.appendChild(el('div', 'dcat-label', heading));
  const hint = assetId ? el('p', 'dcat-hint', 'Pick what to put this design on.') : null;
  if (hint) container.appendChild(hint);
  const bar = el('div', 'dcat-bar');
  const sectorLabel = el('label', 'dcat-sector-label', 'Sector');
  const select = el('select', 'dcat-select');
  select.setAttribute('aria-label', 'Filter by sector');
  sectorLabel.appendChild(select);
  bar.appendChild(sectorLabel);
  const cats = el('div', 'dcat-cats');
  cats.setAttribute('role', 'group');
  cats.setAttribute('aria-label', 'Category');
  cats.hidden = true;
  const sugg = el('section', 'dcat-suggested');
  sugg.hidden = true;
  const list = el('div', 'dcat-list');
  const status = el('div', 'dcat-status', 'Loading…');
  const studio = el('div', 'dcat-studio');
  container.append(sugg, bar, cats, status, list, studio);

  function render() {
    list.innerHTML = '';
    renderCats();
    const shown = state.templates.filter(t => (!state.sector || !t.sectorTags.length || t.sectorTags.includes(state.sector))
      && (!state.category || t.category === state.category));
    status.hidden = shown.length > 0;
    if (!shown.length) status.textContent = state.templates.length ? 'No templates for that sector yet.' : 'No templates are available yet.';
    const groups = new Map();
    shown.forEach(t => { if (!groups.has(t.category)) groups.set(t.category, []); groups.get(t.category).push(t); });
    groups.forEach((items, category) => {
      const sec = el('section', 'dcat-group');
      sec.appendChild(el('h3', 'dcat-group-title', titleCase(category)));
      const grid = el('div', 'dcat-grid');
      items.forEach(t => grid.appendChild(card(t)));
      sec.appendChild(grid);
      list.appendChild(sec);
    });
  }

  function renderCats() {
    const names = categoryFilter ? [...new Set(state.templates.map(t => t.category).filter(Boolean))] : [];
    cats.hidden = names.length < 2;
    cats.innerHTML = '';
    if (cats.hidden) { state.category = ''; return; }
    [['', 'All'], ...names.map(n => [n, titleCase(n)])].forEach(([key, label]) => {
      const b = el('button', 'dcat-chip', label);
      b.type = 'button';
      b.setAttribute('aria-pressed', String(state.category === key));
      b.addEventListener('click', () => { state.category = key; render(); });
      cats.appendChild(b);
    });
  }

  // Ask the page first (a myProducts shelf answers on the bus), else go to the products page.
  function makeIt(templateId, name) {
    const p = { templateId, name, handled: false };
    if (startNote) p.instructions = startNote;
    if (ctx.bus) ctx.bus.emit('product.create', p);
    if (!p.handled && productsUrl && !simulate) go(productsUrl, 'make', templateId);
  }
  function openMine(id) {
    const p = { id, handled: false };
    if (ctx.bus && !simulate) ctx.bus.emit('product.open', p);
    if (!p.handled && productsUrl && !simulate) go(productsUrl, 'open', id);
  }

  function renderSuggested() {
    sugg.innerHTML = '';
    sugg.hidden = !showSuggested || assetId || !state.suggestions.length;
    if (sugg.hidden) return;
    sugg.appendChild(el('h3', 'dcat-group-title', 'Suggested for you'));
    sugg.appendChild(el('p', 'dcat-hint', 'Your logo and colours on products you could make next.'));
    const grid = el('div', 'dcat-grid');
    state.suggestions.forEach(x => {
      const c = el('div', 'dcat-card');
      const thumb = el('div', 'dcat-thumb');
      thumb.innerHTML = BOX_ICON;
      if (x.imageUrl && !simulate) {
        fetchBlobUrl(x.imageUrl).then(url => {
          if (!url || !thumb.isConnected) return;
          const img = document.createElement('img');
          img.alt = `${x.name} with your logo`;
          img.src = url;
          thumb.innerHTML = '';
          thumb.appendChild(img);
        });
      }
      const info = el('div', 'dcat-info');
      info.appendChild(el('div', 'dcat-name', x.name));
      if (x.free) info.appendChild(el('div', 'dcat-free', `${x.free} free in your kit`));
      c.append(thumb, info);
      const row = el('div', 'dcat-actions');
      const btn = el('button', 'dcat-btn', x.productId ? (x.free ? 'Claim' : 'Open') : 'Make it mine');
      btn.type = 'button';
      btn.setAttribute('aria-label', `${btn.textContent}: ${x.name}`);
      btn.addEventListener('click', () => (x.productId ? openMine(x.productId) : makeIt(x.templateId, x.name)));
      row.appendChild(btn);
      c.appendChild(row);
      grid.appendChild(c);
    });
    sugg.appendChild(grid);
  }

  // Free-in-kit items are the client's own INCLUDED products; ideas are products not made yet.
  async function loadSuggested() {
    if (!showSuggested || assetId) return;
    if (simulate) {
      state.suggestions = [
        { productId: 'p-card', templateId: 'business-card', name: 'Business card', free: 250, imageUrl: null },
        { templateId: 'mug', name: 'Mug', imageUrl: null },
        { templateId: 'sticker', name: 'Round sticker', imageUrl: null },
      ];
      return;
    }
    const get = async url => { try { const r = await fetch(url, { headers: HEADERS }); return r.ok ? await r.json() : []; } catch (_) { return []; } };
    const [products, ideas] = await Promise.all([get('/api/client/products'), get('/api/client/products/ideas')]);
    const free = (Array.isArray(products) ? products : [])
      .filter(p => p.status === 'INCLUDED' && p.freeQty > 0)
      .map(p => ({ productId: p.id, templateId: p.templateId, name: p.name, free: p.freeQty, imageUrl: (p.photos && p.photos[0]) || p.previewUrl || null }));
    const taken = new Set(free.map(f => f.templateId));
    state.suggestions = [...free, ...(Array.isArray(ideas) ? ideas : []).filter(i => !taken.has(i.templateId))].slice(0, 8);
  }

  function card(t) {
    const body = [];
    const thumb = el('div', 'dcat-thumb');
    thumb.innerHTML = BOX_ICON;
    if (t.previewUrl && !simulate) {
      fetchBlobUrl(t.previewUrl).then(url => {
        if (!url || !thumb.isConnected) return;
        const img = document.createElement('img');
        img.alt = '';
        img.src = url;
        thumb.innerHTML = '';
        thumb.appendChild(img);
      });
    }
    body.push(thumb);
    const info = el('div', 'dcat-info');
    info.appendChild(el('div', 'dcat-name', t.name));
    if (t.size) info.appendChild(el('div', 'dcat-size', t.size));
    const price = money(t.fromPrice);
    info.appendChild(el('div', 'dcat-price', price ? `from ${price}` : (t.digitalOnly ? 'Digital' : '')));
    body.push(info);

    if (!assetId) {
      const c = el('div', 'dcat-card');
      body.forEach(b => c.appendChild(b));
      if (!t.digitalOnly && (state.shelf || productsUrl)) c.appendChild(productActions(t));
      return c;
    }
    const c = el('button', 'dcat-card dcat-card-pick');
    c.type = 'button';
    c.setAttribute('aria-label', `Use it on ${t.name}`);
    body.forEach(b => c.appendChild(b));
    c.addEventListener('click', () => {
      if (ctx.bus) ctx.bus.emit('template.picked', { templateId: t.id, assetId, name: t.name });
      if (cfg.launch !== 'event') launch(ctx, studio, { assetId, templateId: t.id });
    });
    return c;
  }

  function productActions(t) {
    const row = el('div', 'dcat-actions');
    const mine = state.owned.get(t.id);
    if (mine) {
      row.appendChild(el('span', 'dcat-owned', 'You have this'));
      const open = el('button', 'dcat-btn dcat-btn-quiet', 'Open yours');
      open.type = 'button';
      open.setAttribute('aria-label', `Open your ${mine.name || t.name}`);
      open.addEventListener('click', () => openMine(mine.id));
      row.appendChild(open);
    }
    const make = el('button', 'dcat-btn', mine ? 'Make another' : 'Make it mine');
    make.type = 'button';
    make.setAttribute('aria-label', `${mine ? 'Make another' : 'Make it mine'}: ${t.name}`);
    make.addEventListener('click', () => makeIt(t.id, t.name));
    row.appendChild(make);
    return row;
  }

  // Which templates the client already has a live product for (the newest one per template).
  async function loadOwned() {
    if (simulate) {
      state.owned = new Map([['tee', { id: 'p-tee', name: 'Logo tee' }]]);
      return;
    }
    try {
      const res = await fetch('/api/client/products', { headers: HEADERS });
      if (!res.ok) return;
      const owned = new Map();
      (await res.json()).forEach(p => { if (p.templateId && !owned.has(p.templateId)) owned.set(p.templateId, { id: p.id, name: p.name }); });
      state.owned = owned;
    } catch (_) { /* the cards still offer "Make it mine" */ }
  }

  // The shelf answers on the bus when it is on this page, so the buttons work without a URL.
  function probeShelf() {
    const p = { available: false };
    if (ctx.bus) ctx.bus.emit('product.available', p);
    state.shelf = !!p.available || simulate;
  }

  function fillSectors() {
    const tags = [...new Set(state.templates.flatMap(t => t.sectorTags))].sort();
    select.innerHTML = '';
    select.appendChild(new Option('All sectors', ''));
    tags.forEach(tag => select.appendChild(new Option(titleCase(tag), tag)));
    if (state.sector && !tags.includes(state.sector)) select.appendChild(new Option(titleCase(state.sector), state.sector));
    select.value = state.sector;
    bar.hidden = tags.length === 0 && !state.sector;
  }

  select.addEventListener('change', () => { state.sector = select.value; render(); });

  try {
    if (simulate) {
      state.templates = forKind(sampleTemplates(), assetKind);
    } else {
      const q = new URLSearchParams();
      if (assetKind) q.set('assetKind', assetKind);
      // The file being used lets the server offer only the book whose pages run its way.
      if (assetKind && assetId) q.set('assetId', assetId);
      const url = '/api/client/templates' + (q.toString() ? `?${q}` : '');
      const res = await fetch(url, { headers: HEADERS });
      if (!res.ok) throw new Error(String(res.status));
      state.templates = (await res.json()).map(t => ({ ...t, sectorTags: t.sectorTags || [] }));
    }
  } catch (_) {
    status.textContent = 'Could not load the templates right now.';
    bar.hidden = true;
    return;
  }
  // Every product offered prints the file as it is (a book from the brand book): say so.
  if (hint && state.templates.length && state.templates.every(t => Array.isArray(t.accepts) && t.accepts.length)) {
    hint.textContent = 'Pick a book. Your file is printed page for page, nothing is redesigned.';
  }
  if (!assetId) {
    probeShelf();
    if (state.shelf || productsUrl) await loadOwned();
    if (ctx.bus) {
      ctx.bus.on('resource.updated', () => { if (!assetId) loadOwned().then(() => { render(); loadSuggested().then(renderSuggested); }); });
      ctx.bus.on('product.ready', () => { if (!state.shelf) { state.shelf = true; loadOwned().then(render); } });
    }
  }
  await loadSuggested();
  fillSectors();
  renderSuggested();
  render();
}
