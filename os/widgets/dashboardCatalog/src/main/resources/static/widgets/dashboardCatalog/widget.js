// Template gallery: the active print templates (GET /api/client/templates) grouped by category,
// filtered by sector. Opened for one asset (config.assetId or ctx.assetId) each card becomes a
// "Use it on…" choice: it emits `template.picked` on ctx.bus and, unless config.launch is
// 'event' (a host such as the Brand kit drawer opens the studio itself), mounts resourceStudio
// inline, or says it is coming soon when that module is not shipped.
// Without an asset, each printable card offers "Make it mine" and, when the client already has
// one, "Open yours". Both ask the page first over the bus ('product.create' {templateId, name},
// 'product.open' {id}; the myProducts widget answers and sets handled), else go to
// config.myProductsUrl with ?make=<templateId> or ?open=<productId>.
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
  ];
}

async function launch(ctx, into, config) {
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
  const simulate = !!ctx.simulate;
  const heading = typeof cfg.title === 'string' ? cfg.title : 'Print & merch';
  const state = { sector: typeof cfg.sector === 'string' ? cfg.sector : '', templates: [], owned: new Map(), shelf: false };
  const startNote = typeof cfg.instructions === 'string' ? cfg.instructions.trim().slice(0, 500) : '';
  const productsUrl = typeof cfg.myProductsUrl === 'string' && cfg.myProductsUrl.trim().startsWith('/') ? cfg.myProductsUrl.trim() : '';

  container.classList.add('dcat-panel');
  container.innerHTML = '';
  if (heading) container.appendChild(el('div', 'dcat-label', heading));
  if (assetId) {
    container.appendChild(el('p', 'dcat-hint', 'Pick what to put this design on.'));
  }
  const bar = el('div', 'dcat-bar');
  const sectorLabel = el('label', 'dcat-sector-label', 'Sector');
  const select = el('select', 'dcat-select');
  select.setAttribute('aria-label', 'Filter by sector');
  sectorLabel.appendChild(select);
  bar.appendChild(sectorLabel);
  const list = el('div', 'dcat-list');
  const status = el('div', 'dcat-status', 'Loading…');
  const studio = el('div', 'dcat-studio');
  container.append(bar, status, list, studio);

  function render() {
    list.innerHTML = '';
    const shown = state.templates.filter(t => !state.sector || !t.sectorTags.length || t.sectorTags.includes(state.sector));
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
      if (ctx.bus) ctx.bus.emit('template.picked', { templateId: t.id, assetId });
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
      open.addEventListener('click', () => {
        const p = { id: mine.id, handled: false };
        if (ctx.bus && !simulate) ctx.bus.emit('product.open', p);
        if (!p.handled && productsUrl && !simulate) go(productsUrl, 'open', mine.id);
      });
      row.appendChild(open);
    }
    const make = el('button', 'dcat-btn', mine ? 'Make another' : 'Make it mine');
    make.type = 'button';
    make.setAttribute('aria-label', `${mine ? 'Make another' : 'Make it mine'}: ${t.name}`);
    make.addEventListener('click', () => {
      const p = { templateId: t.id, name: t.name, handled: false };
      if (startNote) p.instructions = startNote;
      if (ctx.bus) ctx.bus.emit('product.create', p);
      if (!p.handled && productsUrl && !simulate) go(productsUrl, 'make', t.id);
    });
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
      state.templates = sampleTemplates();
    } else {
      const res = await fetch('/api/client/templates', { headers: HEADERS });
      if (!res.ok) throw new Error(String(res.status));
      state.templates = (await res.json()).map(t => ({ ...t, sectorTags: t.sectorTags || [] }));
    }
  } catch (_) {
    status.textContent = 'Could not load the templates right now.';
    bar.hidden = true;
    return;
  }
  if (!assetId) {
    probeShelf();
    if (state.shelf || productsUrl) await loadOwned();
    if (ctx.bus) {
      ctx.bus.on('resource.updated', () => { if (!assetId) loadOwned().then(render); });
      ctx.bus.on('product.ready', () => { if (!state.shelf) { state.shelf = true; loadOwned().then(render); } });
    }
  }
  fillSectors();
  render();
}
