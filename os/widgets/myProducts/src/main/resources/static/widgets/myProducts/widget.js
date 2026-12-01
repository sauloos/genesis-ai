// My products: the client's products on a shelf, a drawer per product, and ideas from their logo.
//   shelf  -> status chips (All / Included / Drafts / Ordered) -> product cards -> "Add a product"
//   ideas  -> the logo laid on product photos the client has no product for yet -> "Make it"
//   drawer -> photos and sides, artwork per side, what it was made from, order (resourceStudio)
// Backed by /api/client/products and /api/client/resources (os/fulfilment). Ordering mounts the
// resourceStudio widget in the drawer through ctx.mountWidget, never imports it. Listens for bus
// `resource.updated` / `order.placed`; "Ask about this" emits `consultant.open` with a prompt.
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
const sidesText = sides => (!sides || sides.length < 2 ? 'One side' : sides.map(cap).join(' and '));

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
  container.append(head, live, shelf, footer, ideasBox);

  if (ctx.bus) {
    const probe = { available: false };
    ctx.bus.emit('consultant.available', probe);
    st.consultant = !!probe.available;
  }
  const ask = prompt => {
    if (!ctx.bus) return;
    const payload = { handled: false, prompt };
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
      showIdeas ? getJson('/api/client/products/ideas', []) : Promise.resolve([]),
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
    const f = FILTERS.find(x => x.key === st.filter);
    const shown = st.products.filter(f.test);
    shown.forEach(p => shelf.appendChild(card(p)));
    if (st.filter === 'all') shelf.appendChild(addCard());
    else if (!shown.length) shelf.appendChild(el('p', 'mp-muted mp-empty', `No ${f.label.toLowerCase()} products yet.`));
    if (!simulate) {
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

  function renderChips() {
    chips.innerHTML = '';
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
      const make = button('Make it', 'mp-btn mp-btn-primary', () => design(i.templateId, i.name, make, msg));
      make.disabled = outOfDesigns();
      make.setAttribute('aria-label', `Make a ${i.name}`);
      tile.append(thumb, el('span', 'mp-card-name', i.name), make);
      row.appendChild(tile);
    });
    ideasBox.append(row, msg);
    const all = button('See the whole catalogue', 'mp-link', openCatalogue);
    ideasBox.appendChild(all);
  }

  async function design(templateId, name, btn, msg) {
    if (simulate) { msg.textContent = `Preview: a ${name.toLowerCase()} would be made in your brand.`; return; }
    btn.disabled = true;
    msg.textContent = `Making your ${name.toLowerCase()}…`;
    try {
      const res = await fetch('/api/client/resources/design', { method: 'POST', headers: HEADERS, body: JSON.stringify({ templateId }) });
      if (!res.ok) {
        let text = '';
        try { text = (await res.json()).message || ''; } catch (_) { /* no body */ }
        msg.textContent = res.status === 429
          ? (text || 'You have used this month\'s designs. More become available next month.')
          : 'That product could not be made right now. Try again in a moment.';
        btn.disabled = false;
        return;
      }
      msg.textContent = `Your ${name.toLowerCase()} is on your shelf as a draft.`;
      if (ctx.bus) ctx.bus.emit('resource.updated', { templateId });
      else await load();
    } catch (_) {
      msg.textContent = 'That product could not be made right now. Try again in a moment.';
      btn.disabled = false;
    }
  }

  // ── Catalogue (Add a product) ──────────────────────────────────────────────────────
  function openCatalogue() {
    if (catalogueUrl) { window.location.href = catalogueUrl; return; }
    if (!ctx.panel) return;
    ctx.panel.open({
      title: 'Add a product',
      mount(body) {
        body.classList.add('mp-drawer');
        body.appendChild(el('p', 'mp-muted', 'Loading the catalogue…'));
        let gone = false;
        (async () => {
          const templates = simulate
            ? [{ id: 'c1', name: 'Mug', category: 'Merch', digitalOnly: false, photos: [] }, { id: 'c2', name: 'Poster', category: 'Posters', digitalOnly: false, photos: [] }]
            : await getJson('/api/client/templates', []);
          if (gone) return;
          const have = new Set(st.products.map(p => p.templateId));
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
            const make = button('Make it', 'mp-btn mp-btn-primary', () => design(t.id, t.name, make, msg));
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
        if (st.consultant) note.appendChild(button('Ask for an updated draft', 'mp-btn mp-btn-small',
          () => ask(`My ${listText(changed)} changed. Please make an updated draft of my ${p.name.toLowerCase()}.`)));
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
      ctx.mountWidget('resourceStudio', orderHost, { resourceId: p.id, title: '', ordersUrl });
      orderHost.scrollIntoView({ block: 'start', behavior: 'smooth' });
    });
    orderBtn.hidden = p.status === 'RETIRED' || !ctx.mountWidget;
    actions.appendChild(orderBtn);
    if (st.consultant && p.status !== 'RETIRED') {
      actions.appendChild(button('Ask about this', 'mp-btn', () => ask(`About my ${p.name.toLowerCase()}: `)));
      actions.appendChild(button('Ask for changes', 'mp-btn', () => ask(`Please change my ${p.name.toLowerCase()}: `)));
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
  }

  render();
  await load();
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
