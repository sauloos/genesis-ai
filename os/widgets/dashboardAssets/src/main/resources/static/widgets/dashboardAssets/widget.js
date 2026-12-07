// Brand kit: the client's whole library in one place. Deliverables, stored designs and print
// resources arrive merged from GET /api/client/library (os/fulfilment). Cards open an asset
// drawer through ctx.panel; "Use it on…" mounts the template gallery (dashboardCatalog) in the
// drawer, and a picked template opens resourceStudio in the host drawer if that module exists.
// The Brand kit page sets config.designStatusOnly (products read Draft / Ready, shipping stages
// live on Orders, with "Track orders" and "Make something new" links), showPrintTab=false and
// showAllProducts=false; every default keeps the full library view.
import { getJson } from '../client-data.js';
import { renderLoading, renderEmpty, renderError } from '../states.js';
import { identityTiles, openLogoFamily, hasLogoFamily } from './identity.js';

const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const STAGES = ['Design', 'Draft', 'Ready to order', 'Ordered', 'In production', 'Shipped', 'Delivered'];
const FILTERS = [
  { key: 'all', label: 'All' },
  { key: 'designs', label: 'Designs' },
  { key: 'print', label: 'Print & merch' },
  { key: 'artwork', label: 'Product artwork' },
];
/** Artwork the client made for a product (an asset designed for a template), not the identity itself. */
/** A product (made for a template), as opposed to a brand asset such as the logo or the book. */
const isProduct = e => e.group === 'print' || (e.source === 'asset' && !!e.templateId);
/** The stage a card shows: with designStatusOnly a product is Draft or Ready, a brand asset has none. */
const stageOf = (state, e) => {
  if (!state.designStatusOnly) return e.stage;
  if (!isProduct(e)) return 'Design';
  return e.stage === 'Design' || e.stage === 'Draft' ? 'Draft' : 'Ready';
};
const isArtwork = e => e.source === 'asset' && !!e.templateId;
/** The library's sections, in the order they are shown. */
const SECTIONS = [
  { key: 'identity', label: 'Your identity' },
  { key: 'design', label: 'Your designs' },
  { key: 'print', label: 'Print & merch' },
];
const REFRESH_TOPICS = ['asset.derived', 'resource.updated', 'order.placed'];
const POLL_MS = 10000;

const DOC_ICON = '<svg class="dass-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true"><path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4"/></svg>';
const IMG_ICON = '<svg class="dass-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true"><rect x="3.5" y="4.5" width="17" height="15" rx="2"/><circle cx="8.5" cy="9.5" r="1.5"/><path d="M20.5 15.5 15 10l-9 9"/></svg>';

const slug = s => String(s).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
const money = p => {
  if (!p || p.amount == null) return '';
  try { return new Intl.NumberFormat(undefined, { style: 'currency', currency: p.currency || 'USD', maximumFractionDigits: 2, minimumFractionDigits: Number.isInteger(Number(p.amount)) ? 0 : 2 }).format(Number(p.amount)); }
  catch (_) { return `$${p.amount}`; }
};

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

function button(label, cls, onclick) {
  const b = el('button', cls || 'dass-btn', label);
  b.type = 'button';
  if (onclick) b.addEventListener('click', onclick);
  return b;
}

// ── Preview images ──────────────────────────────────────────────────────────────────────
// Fetched once per URL (with the shared key header) and reused across re-renders and polls.
const previewCache = new Map();

function clearPreviewCache() {
  previewCache.forEach(p => p.then(url => { if (url) URL.revokeObjectURL(url); }));
  previewCache.clear();
}

function fetchBlobUrl(url) {
  if (!previewCache.has(url)) {
    const pending = fetch(url, { headers: HEADERS })
      .then(res => (res.ok ? res.blob() : null))
      .then(blob => (blob ? URL.createObjectURL(blob) : null))
      .catch(() => null)
      .then(objectUrl => {
        if (!objectUrl && previewCache.get(url) === pending) previewCache.delete(url);
        return objectUrl;
      });
    previewCache.set(url, pending);
  }
  return previewCache.get(url);
}

/** Fills `thumb` with the entry's picture: inline SVG, fetched image, or a kind icon. */
function paintPreview(thumb, entry, simulate) {
  const isImage = entry.kind === 'image' || entry.kind === 'logo';
  const photo = !!(entry.thumbnailUrl && entry.mockups && entry.mockups.indexOf(entry.thumbnailUrl) >= 0);
  thumb.classList.toggle('dass-thumb-art', isImage && !photo);
  thumb.classList.toggle('dass-thumb-photo', photo);
  thumb.innerHTML = isImage ? IMG_ICON : DOC_ICON;
  if (entry.inlineSvg) {
    thumb.innerHTML = entry.inlineSvg;
  } else if ((entry.thumbnailUrl || entry.previewUrl) && !simulate) {
    fetchBlobUrl(entry.thumbnailUrl || entry.previewUrl).then(url => {
      if (!url || !thumb.isConnected) return;
      const img = document.createElement('img');
      img.alt = '';
      img.onerror = () => { img.remove(); thumb.innerHTML = isImage ? IMG_ICON : DOC_ICON; };
      img.src = url;
      thumb.innerHTML = '';
      thumb.appendChild(img);
    });
  }
  if (entry.locked) thumb.appendChild(el('div', 'dass-lock', 'Locked'));
}

// The browser downloads the file itself, inside the click: it shows its own progress. A
// download URL is a plain GET the session cookie authorises (see ClientWorkItem.Asset).
function startDownload(url, filename) {
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  a.remove();
}

// ── Sample data for simulate mode ───────────────────────────────────────────────────────

function sampleSvg(kind) {
  const ink = 'style="fill:var(--theme-text-primary)"';
  const soft = 'style="fill:var(--theme-text-muted)"';
  const shapes = {
    logo: `<circle cx="50" cy="35" r="18" ${ink}/><rect x="30" y="58" width="40" height="4" rx="2" ${soft}/>`,
    card: `<rect x="14" y="16" width="72" height="42" rx="3" ${soft} opacity="0.25"/><rect x="22" y="26" width="26" height="5" ${ink}/><rect x="22" y="36" width="40" height="3" ${soft}/><circle cx="72" cy="30" r="7" ${ink}/>`,
    sheet: `<rect x="28" y="6" width="44" height="58" rx="2" ${soft} opacity="0.25"/><rect x="34" y="14" width="18" height="4" ${ink}/><rect x="34" y="26" width="32" height="2" ${soft}/><rect x="34" y="32" width="32" height="2" ${soft}/><rect x="34" y="38" width="24" height="2" ${soft}/>`,
    shirt: `<path d="M30 14l-16 10 6 10 8-4v32h44V30l8 4 6-10-16-10-8 6h-24z" ${soft} opacity="0.3"/><circle cx="50" cy="34" r="8" ${ink}/>`,
    mug: `<rect x="30" y="18" width="34" height="38" rx="4" ${soft} opacity="0.3"/><path d="M64 26h8a8 8 0 010 18h-8" fill="none" stroke="var(--theme-text-muted)" stroke-width="4"/><circle cx="47" cy="37" r="8" ${ink}/>`,
    banner: `<rect x="34" y="4" width="32" height="56" rx="2" ${soft} opacity="0.3"/><rect x="40" y="14" width="20" height="5" ${ink}/><circle cx="50" cy="38" r="7" ${ink}/><rect x="44" y="60" width="12" height="6" ${soft}/>`,
    book: `<rect x="26" y="8" width="48" height="56" rx="2" ${soft} opacity="0.25"/><rect x="26" y="8" width="6" height="56" ${ink}/><rect x="40" y="22" width="24" height="5" ${ink}/><rect x="40" y="32" width="18" height="3" ${soft}/>`,
  };
  return `<svg viewBox="0 0 100 70" width="100%" height="100%" preserveAspectRatio="xMidYMid meet" aria-hidden="true">${shapes[kind] || shapes.sheet}</svg>`;
}

// A made-up logo family for the preview: a two-tone disc and the name, as data URIs.
function sampleLogo() {
  const svg = (w, h, body) => 'data:image/svg+xml,' + encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${w} ${h}">${body}</svg>`);
  const mark = (x, y, r, a, b) => `<circle cx="${x}" cy="${y}" r="${r}" fill="${a}"/><circle cx="${x}" cy="${y}" r="${r * 0.42}" fill="${b}"/>`;
  const name = (x, y, size, c, anchor) => `<text x="${x}" y="${y}" font-family="Georgia, serif" font-size="${size}" fill="${c}" text-anchor="${anchor || 'start'}">Harbour &amp; Co</text>`;
  const colours = { full: ['#D9643A', '#2F5D50', '#2F5D50'], one: ['#2F5D50', '#E8DCC4', '#2F5D50'], reversed: ['#FFFFFF', '#2F5D50', '#FFFFFF'] };
  const draw = {
    lockup: ([a, b, t]) => svg(330, 120, mark(60, 60, 44, a, b) + name(118, 72, 30, t)),
    horizontal: ([a, b, t]) => svg(330, 100, mark(50, 50, 40, a, b) + name(104, 62, 32, t)),
    stacked: ([a, b, t]) => svg(220, 160, mark(110, 56, 42, a, b) + name(110, 140, 26, t, 'middle')),
    symbol: ([a, b]) => svg(100, 100, mark(50, 50, 46, a, b)),
    wordmark: ([, , t]) => svg(260, 60, name(130, 40, 32, t, 'middle')),
  };
  const ways = key => ['full', 'one', 'reversed'].map(w => ({
    key: w, label: { full: 'Full colour', one: 'One colour', reversed: 'Reversed (white)' }[w],
    url: draw[key](colours[w]), onDark: w === 'reversed',
  }));
  const icon = s => svg(100, 100, `<rect width="100" height="100" fill="#D9643A"/>${mark(50, 50, 30, '#FFFFFF', '#D9643A')}`);
  return {
    primary: 'horizontal', downloadUrl: '#',
    clearSpace: 'Leave clear space around the logo at least the height of the symbol\'s inner circle.',
    minimumSize: 'Keep the horizontal logo at least 30 mm wide in print and 120 px on screen.',
    versions: [
      { key: 'horizontal', label: 'Horizontal', note: 'Your main logo: website headers, letterheads, signs.', ways: ways('horizontal') },
      { key: 'lockup', label: 'Original lockup', note: 'The logo as first drawn.', ways: ways('lockup') },
      { key: 'stacked', label: 'Stacked', note: 'Square spaces: social posts, packaging, merch.', ways: ways('stacked') },
      { key: 'symbol', label: 'Symbol', note: 'Small spaces and when people already know the name.', ways: ways('symbol') },
      { key: 'wordmark', label: 'Wordmark', note: 'When the symbol is shown nearby or the space is very wide.', ways: ways('wordmark') },
      { key: 'icon', label: 'App icon', note: 'Profile pictures, app icons and the browser tab.', ways: [
        { key: 'full', label: '512 px', url: icon(), onDark: false }, { key: 'favicon', label: '32 px', url: icon(), onDark: false }] },
    ],
  };
}

function sampleLibrary() {
  const base = {
    source: 'asset', kind: 'asset', previewUrl: null, inlineSvg: null, formats: [], derivedFrom: null, children: [],
    fromPrice: null, templateId: null, ready: true, locked: false, workItemId: null, direction: null, versions: [], chosen: false,
  };
  const f = (key, mime) => ({ key, mime, url: '#' });
  const usd = amount => ({ amount, currency: 'USD' });
  const e = (o) => Object.assign({}, base, o);
  const entries = [
    e({ id: 's-book', source: 'deliverable', label: 'Brand book', kind: 'pdf', stage: 'Design', group: 'design', inlineSvg: sampleSvg('book'), formats: [f('pdf', 'application/pdf')], printKind: 'brand-book', chosen: true, versions: [2, 1], workItemId: 'w', direction: 'EVOLVED' }),
    e({ id: 's-logo', source: 'deliverable', label: 'Logo package', kind: 'image', stage: 'Design', group: 'design', inlineSvg: sampleSvg('logo'), formats: [f('zip', 'application/zip')], children: ['s-card', 's-tee', 's-mug'], chosen: true, workItemId: 'w', direction: 'EVOLVED' }),
    e({ id: 's-card', label: 'Business card', kind: 'business-card', stage: 'Design', group: 'print', inlineSvg: sampleSvg('card'), derivedFrom: 's-logo', formats: [f('pdf', 'application/pdf'), f('png', 'image/png'), f('face-front', 'image/png'), f('face-back', 'image/png')], fromPrice: usd(14), templateId: 't-card' }),
    e({ id: 's-letter', label: 'Letterhead', kind: 'letterhead', stage: 'Draft', group: 'print', inlineSvg: sampleSvg('sheet'), derivedFrom: 's-logo', ready: false, templateId: 't-letter' }),
    e({ id: 's-tee', source: 'resource', label: 'Logo tee', kind: 'apparel-front', stage: 'Ready to order', group: 'print', inlineSvg: sampleSvg('shirt'), derivedFrom: 's-logo', fromPrice: usd(18), templateId: 't-tee' }),
    e({ id: 's-mug', source: 'resource', label: 'Logo mug', kind: 'mug-wrap', stage: 'In production', group: 'print', inlineSvg: sampleSvg('mug'), derivedFrom: 's-logo', templateId: 't-mug' }),
    e({ id: 's-flyer', source: 'resource', label: 'Launch flyer', kind: 'flyer', stage: 'Ordered', group: 'print', inlineSvg: sampleSvg('sheet'), templateId: 't-flyer' }),
    e({ id: 's-banner', source: 'resource', label: 'Roll-up banner', kind: 'rollup-banner', stage: 'Shipped', group: 'print', inlineSvg: sampleSvg('banner'), templateId: 't-banner' }),
    e({ id: 's-card2', source: 'resource', label: 'Business card (500)', kind: 'business-card', stage: 'Delivered', group: 'print', inlineSvg: sampleSvg('card'), templateId: 't-card' }),
  ];
  const day = n => new Date(Date.now() - n * 864e5).toISOString();
  entries.forEach((x, i) => { x.updatedAt = day(i + 1); x.thumbnailUrl = null; });
  const pending = [
    { id: 'p1', title: 'Your brand', failed: false, past: false, stage: 'Drawing your logo', estimate: { minMinutes: 5, maxMinutes: 10 }, failure: null, statusNote: null },
    { id: 'p2', title: 'Your brand', failed: true, past: false, stage: null, estimate: null, statusNote: null,
      failure: { message: "We've been told and are looking into it.", retryable: false, retryUrl: null, supportUrl: null } },
  ];
  const alternates = [
    { workItemId: 'w', key: 'ANCHORED', label: 'Anchored', descriptor: 'Keeps what people already know you for.',
      previewUrl: null, colour: null, assetCount: 3, locked: false, offer: null, chosenKey: 'EVOLVED', chosenLabel: 'Evolved',
      logoUrl: null, logoSvg: sampleSvg('logo'),
      entries: [
        e({ id: 's-alt-book', source: 'deliverable', label: 'Anchored Brand Book', kind: 'pdf', stage: 'Design', group: 'design', inlineSvg: sampleSvg('book'), formats: [f('pdf', 'application/pdf')], workItemId: 'w', direction: 'ANCHORED' }),
        e({ id: 's-alt-logo', source: 'deliverable', label: 'Anchored Logo', kind: 'image', stage: 'Design', group: 'design', inlineSvg: sampleSvg('logo'), formats: [f('zip', 'application/zip')], workItemId: 'w', direction: 'ANCHORED' }),
      ] },
    { workItemId: 'w', key: 'DISRUPTIVE', label: 'Disruptive', descriptor: 'A clean break, louder and bolder.',
      previewUrl: null, colour: null, assetCount: 0, locked: true,
      offer: { priceLabel: '$49', priceCents: 4900, currency: 'usd', url: '#' }, chosenKey: 'EVOLVED', chosenLabel: 'Evolved' },
  ];
  const identity = {
    colours: [
      { name: 'Harbour Green', hex: '#2F5D50', role: 'Primary', usage: 'Headlines, the logo and large areas.', rgb: '47 93 80', cmyk: '72 30 55 35', pantone: '7477 C' },
      { name: 'Sand', hex: '#E8DCC4', role: 'Background', usage: 'Page grounds and packaging.', rgb: '232 220 196', cmyk: '8 11 24 0', pantone: '7527 C' },
      { name: 'Ember', hex: '#D9643A', role: 'Accent', usage: 'One call to action per page.', rgb: '217 100 58', cmyk: '9 71 82 1', pantone: '7578 C' },
    ],
    typography: { headlineFont: 'Fraunces', bodyFont: 'Work Sans', notes: 'A warm serif for headlines over a plain sans that stays readable small.' },
    voice: {
      tagline: 'Made slowly, kept for years.', elevatorPitch: 'We make kitchen goods that last a lifetime, by hand, in small batches.',
      mission: 'To make fewer, better things.', story: null,
      principles: [
        { name: 'Warm, not chummy', say: 'Glad you found us.', not: 'Hey bestie!!' },
        { name: 'Plain, not plain-boring', say: 'It takes three weeks because we fire it twice.', not: 'Artisanal excellence in every piece.' },
      ],
      values: [{ name: 'Patience', text: 'We take the time the work needs.' }],
      words: [{ name: 'Kept', text: 'What we call a product that has been in use for years.' }],
    },
  };
  identity.logo = sampleLogo();
  return { entries, hiddenCount: 0, showAll: false, inProgress: false, statusNote: null, pending, alternates, identity };
}

// ── The asset drawer ────────────────────────────────────────────────────────────────────

// -- Refine with Consultant ---------------------------------------------------------------
// Asks the page's Consultant (the consultantDock widget, over the bus) whether it is open to
// this client, and opens it about one item: only the entry id and label travel, and the server
// resolves the id against the client's own library.

function consultantOnPage(state) {
  if (!state.ctx.bus) return false;
  const probe = { available: false };
  state.ctx.bus.emit('consultant.available', probe);
  return !!probe.available;
}

function refineButton(state, entryFn, beforeOpen) {
  const b = button('Refine with Consultant', 'dass-btn dass-btn-refine', () => {
    const e = entryFn();
    if (!e) return;
    if (beforeOpen) beforeOpen();
    const req = { handled: false, prompt: '', asset: { id: e.id, label: e.label } };
    state.ctx.bus.emit('consultant.open', req);
  });
  b.hidden = !consultantOnPage(state);
  return b;
}

function openDrawer(state, entry, opts = {}) {
  const { ctx, simulate } = state;
  const trail = [];
  // Opened from "Print it as a book": the book gallery opens straight away, once.
  let printNow = !!opts.printIt;

  const byId = id => state.data.entries.find(x => x.id === id);

  function render(body, current) {
    body.innerHTML = '';
    const title = body.closest('.gw-panel') && body.closest('.gw-panel').querySelector('.gw-panel-title');
    if (title) title.textContent = current.label;
    const root = el('div', 'dass-drawer');
    body.appendChild(root);

    if (trail.length) {
      root.appendChild(button('‹ Back', 'dass-link', () => render(body, trail.pop())));
    }

    const thumb = el('div', 'dass-drawer-preview');
    paintPreview(thumb, current, simulate);
    root.appendChild(thumb);

    const meta = el('div', 'dass-drawer-meta');
    meta.appendChild(el('span', 'dass-pill dass-stage-' + slug(current.stage), current.stage));
    meta.appendChild(el('span', 'dass-meta-kind', current.group === 'print' ? 'Print & merch' : 'Design'));
    if (current.fromPrice && state.showPrices) meta.appendChild(el('span', 'dass-meta-price', `from ${money(current.fromPrice)}`));
    root.appendChild(meta);

    if (current.locked) root.appendChild(lockedBlock(state, current));
    if (!current.locked && isBook(current) && !simulate) {
      const row = el('div', 'dass-actions');
      row.appendChild(button('Look inside', 'dass-btn dass-btn-primary', () => openBook(state, current)));
      root.appendChild(row);
    }

    const parent = current.derivedFrom && byId(current.derivedFrom);
    if (parent) {
      const row = el('p', 'dass-made-from');
      row.append('Made from ');
      row.appendChild(button(parent.label, 'dass-link', () => { trail.push(current); render(body, parent); }));
      root.appendChild(row);
    }

    // Downloads
    if (current.formats && current.formats.length && !current.locked) {
      const sec = section(root, 'Downloads');
      const row = el('div', 'dass-actions');
      // A kind that names its downloads (the letterhead: Word template, images, print PDF) shows
      // only those, in the order given; the rest are working files.
      const shown = current.formats.filter(fmt => !isSideFile(fmt.key));
      const named = shown.filter(fmt => fmt.label);
      (named.length ? named : shown).forEach(fmt => {
        const label = fmt.label || `Download ${String(fmt.key).replace(/^print-/, 'print ').toUpperCase()}`;
        const b = button(label, 'dass-btn', () => {
          if (simulate) { b.textContent = 'Downloads are off in preview'; return; }
          const ext = fmt.mime === 'application/zip' ? 'zip' : String(fmt.key).replace(/^print-/, '');
          startDownload(fmt.url, `${slug(current.label)}.${/^[a-z0-9]{2,5}$/.test(ext) ? ext : 'bin'}`);
        });
        row.appendChild(b);
      });
      sec.appendChild(row);
    }

    if (!current.locked && consultantOnPage(state)) {
      const row = el('div', 'dass-actions');
      row.appendChild(refineButton(state, () => current));
      section(root, 'Want changes?').appendChild(row);
    }

    // Versions of a deliverable direction
    if (current.versions && current.versions.length && current.workItemId) {
      root.appendChild(versionsBlock(state, current));
    }

    // Use it on…
    const canUse = !current.locked && current.ready && canUseOnProducts(current);
    if (canUse) {
      const use = useItOn(state, current, body);
      root.appendChild(use);
      if (printNow && printsAsBook(current)) {
        printNow = false;
        use.openGallery();
        requestAnimationFrame(() => use.scrollIntoView({ block: 'start', behavior: 'smooth' }));
      }
    }

    // Resource: open in studio
    if (current.source === 'resource' && (current.stage === 'Draft' || current.stage === 'Ready to order')) {
      const sec = section(root, 'Order');
      const studio = el('div', 'dass-studio');
      sec.appendChild(button(current.stage === 'Draft' ? 'Set up and order' : 'Order', 'dass-btn dass-btn-primary', () =>
        launchStudio(state, studio, { resourceId: current.id, templateId: current.templateId, assetId: current.derivedFrom })));
      sec.appendChild(studio);
    }

    // Made from this
    const kids = (current.children || []).map(byId).filter(Boolean);
    if (kids.length) {
      const sec = section(root, 'Made from this');
      const list = el('ul', 'dass-kids');
      kids.forEach(k => {
        const li = el('li');
        const b = button('', 'dass-kid', () => { trail.push(current); render(body, k); });
        const t = el('span', 'dass-kid-thumb');
        paintPreview(t, k, simulate);
        b.appendChild(t);
        b.appendChild(el('span', 'dass-kid-label', k.label));
        b.appendChild(el('span', 'dass-pill dass-stage-' + slug(k.stage), k.stage));
        li.appendChild(b);
        list.appendChild(li);
      });
      sec.appendChild(list);
    } else if (!current.locked && current.ready && current.source !== 'resource') {
      const sec = section(root, 'Made from this');
      sec.appendChild(el('p', 'dass-muted', 'Nothing made from this yet.'));
    }

    if (current.source === 'asset' && current.stage !== 'Draft' && !current.locked) {
      root.appendChild(removeBlock(state, current));
    }
  }

  ctx.panel.open({
    title: entry.label,
    mount(body) {
      render(body, entry);
      return () => { state.drawerCleanups.splice(0).forEach(off => { try { off(); } catch (_) { /* gone */ } }); };
    },
  });
}

/**
 * "Remove from Brand kit" with the delete guard: products that print this item are named first,
 * and removing then retires them ("Retire N products and remove"). Nothing is deleted: the item
 * is archived (back under "show all") and retired products can be restored in My products.
 */
function removeBlock(state, entry) {
  const sec = el('section', 'dass-section dass-remove');
  const row = el('div', 'dass-actions');
  const note = el('p', 'dass-muted');
  note.setAttribute('role', 'status');
  sec.append(row, note);
  const start = button('Remove from Brand kit', 'dass-btn dass-btn-small', async () => {
    if (state.simulate) { note.textContent = 'Removing is off in preview.'; return; }
    start.disabled = true;
    note.textContent = '';
    try {
      const check = await getJson(`/api/client/products/kit-removal/${encodeURIComponent(entry.id)}`);
      confirmRemove(check && Array.isArray(check.products) ? check.products : []);
    } catch (err) {
      note.textContent = (err && err.message) || 'Could not check this right now.';
      start.disabled = false;
    }
  });
  row.appendChild(start);

  function confirmRemove(products) {
    row.innerHTML = '';
    const n = products.length;
    if (n) {
      note.textContent = n === 1
        ? `Your ${products[0].name} uses this. Removing it retires that product too. You can restore it in My products.`
        : `${n} of your products use this: ${products.map(p => p.name).join(', ')}. Removing it retires them too. You can restore them in My products.`;
    } else {
      note.textContent = 'It is hidden from your Brand kit. Turn on "show all" to see it again.';
    }
    const go = button(n ? `Retire ${n} product${n === 1 ? '' : 's'} and remove` : 'Remove', 'dass-btn dass-btn-small dass-btn-danger', async () => {
      go.disabled = true;
      cancel.disabled = true;
      try {
        const q = n ? `?retireProducts=true&expected=${n}` : '';
        const res = await fetch(`/api/client/products/kit-removal/${encodeURIComponent(entry.id)}${q}`,
          { method: 'POST', headers: HEADERS, credentials: 'same-origin' });
        if (!res.ok) {
          let msg = 'Could not remove this right now.';
          try { const j = await res.json(); if (j && (j.message || j.error)) msg = j.message || j.error; } catch (_) { /* plain */ }
          throw new Error(msg);
        }
        row.innerHTML = '';
        note.textContent = n ? `Removed, and ${n} product${n === 1 ? '' : 's'} retired.` : 'Removed from your Brand kit.';
        if (state.ctx.bus) state.ctx.bus.emit('resource.updated', { assetId: entry.id, removed: true });
        await load(state, false);
        if (state.ctx.panel && state.ctx.panel.isOpen && state.ctx.panel.isOpen()) setTimeout(() => state.ctx.panel.close(), 1200);
      } catch (err) {
        note.textContent = err.message;
        go.disabled = false;
        cancel.disabled = false;
      }
    });
    const cancel = button('Keep it', 'dass-btn dass-btn-small', () => {
      row.innerHTML = '';
      note.textContent = '';
      start.disabled = false;
      row.appendChild(start);
    });
    row.append(go, cancel);
  }
  return sec;
}

function section(root, heading) {
  const s = el('section', 'dass-section');
  s.appendChild(el('h3', 'dass-section-title', heading));
  root.appendChild(s);
  return s;
}

/** Opens the document viewer on one direction's brand book: full pages when the client owns it. */
async function lookInside(state, workItemId, variantKey, opts) {
  const open = async () => {
    const viewer = await import('/widgets/documentPreview/viewer.js');
    await viewer.openDocumentPreview(Object.assign({ workItemId, variantKey }, opts || {}));
  };
  // The first look draws the pages on the server: the host's busy veil names the wait.
  const busy = state && state.ctx && state.ctx.busy;
  await (busy ? busy(open, 'Opening the brand book') : open());
}

function isBook(entry) {
  return entry.source === 'deliverable' && (entry.kind === 'document' || entry.kind === 'pdf')
    && !!entry.workItemId && !!entry.direction;
}

/** Reads a brand book in the viewer, with its PDF as the download; falls back to the drawer. */
async function openBook(state, entry) {
  if (state.simulate) { openDrawer(state, entry); return; }
  const pdf = (entry.formats || []).find(f => /pdf$/i.test(String(f.key)));
  try {
    await lookInside(state, entry.workItemId, entry.direction, pdf ? { downloadUrl: pdf.url, downloadLabel: 'Download PDF' } : {});
  } catch (_) {
    openDrawer(state, entry);
  }
}

function lockedBlock(state, entry) {
  const box = el('div', 'dass-locked');
  const note = el('p', 'dass-locked-note',
    `${entry.label} is not part of your package. Look inside to see what you would get, or unlock it.`);
  box.appendChild(note);
  const actions = el('div', 'dass-actions');
  const look = button('Look inside', 'dass-btn', async () => {
    look.disabled = true;
    try {
      await lookInside(state, entry.workItemId, entry.direction);
    } catch (_) {
      note.textContent = 'The preview is not available right now.';
    } finally { look.disabled = false; }
  });
  actions.appendChild(look);
  if (state.upgradeUrl) {
    actions.appendChild(unlockLink(state, entry));
  } else if (entry.offer && entry.offer.url) {
    actions.appendChild(unlockLink(state, entry));
  }
  box.appendChild(actions);
  return box;
}

/** The unlock link of a locked direction: "Unlock for $49" to the offer's url when there is one. */
function unlockLink(state, entry, cls) {
  const offer = entry.offer && entry.offer.url ? entry.offer : null;
  const name = entry.label.replace(/ direction$/, '');
  const a = el('a', cls || 'dass-btn dass-btn-primary',
    offer && offer.priceLabel ? `Unlock for ${offer.priceLabel}` : `Unlock ${name}`);
  if (offer) {
    a.href = offer.url;
  } else {
    const base = state.upgradeUrl || '/live/subscribe';
    a.href = `${base}${base.includes('?') ? '&' : '?'}item=${encodeURIComponent(entry.workItemId)}&direction=${encodeURIComponent(entry.direction)}`;
  }
  a.setAttribute('aria-label', `${a.textContent} (${name})`);
  return a;
}

function versionsBlock(state, entry) {
  const sec = el('section', 'dass-section');
  sec.appendChild(el('h3', 'dass-section-title', 'Earlier versions'));
  const select = el('select', 'dass-select');
  select.setAttribute('aria-label', 'Version');
  select.appendChild(new Option('Current', 'current'));
  entry.versions.forEach(n => select.appendChild(new Option(`Version ${n}`, String(n))));
  const out = el('div', 'dass-version-out');
  select.addEventListener('change', async () => {
    out.innerHTML = '';
    if (select.value === 'current') return;
    if (state.simulate) { out.appendChild(el('p', 'dass-muted', 'Preview: you could make this version current again here.')); return; }
    select.disabled = true;
    try {
      const snap = await getJson(`/api/client/workspace/${encodeURIComponent(entry.workItemId)}/variants/${encodeURIComponent(entry.direction)}/versions/${select.value}`);
      const n = select.value;
      out.appendChild(el('p', 'dass-muted', `Viewing version ${n}. Make it current to download it or build on it; the current one is kept as a version too.`));
      const list = el('ul', 'dass-kids');
      (snap.assets || []).forEach(a => {
        const li = el('li', 'dass-kid dass-kid-static');
        li.appendChild(el('span', 'dass-kid-label', a.label));
        list.appendChild(li);
      });
      out.appendChild(list);
      const msg = el('p', 'dass-alt-msg');
      msg.setAttribute('role', 'status');
      const restore = button(`Make version ${n} current`, 'dass-btn dass-btn-primary', async () => {
        restore.disabled = true;
        msg.textContent = 'Restoring…';
        try {
          const res = await fetch(`/api/client/workspace/${encodeURIComponent(entry.workItemId)}/variants/${encodeURIComponent(entry.direction)}/versions/${encodeURIComponent(n)}/restore`,
            { method: 'POST', headers: HEADERS });
          if (!res.ok) throw new Error(String(res.status));
          // The whole page follows the brand (theme, Consultant, other widgets), so reload it.
          location.reload();
        } catch (_) {
          restore.disabled = false;
          msg.textContent = 'We could not restore that version. Try again.';
        }
      });
      const row = el('div', 'dass-actions');
      row.appendChild(restore);
      out.append(row, msg);
    } catch (_) {
      out.appendChild(el('p', 'dass-muted', 'Could not load that version.'));
    } finally { select.disabled = false; }
  });
  sec.append(select, out);
  return sec;
}

// "Use it on…". With My products on the page (it answers 'product.available'), the gallery offers
// "Make it mine" with this item as the starting instruction and the shelf makes the product; a
// logo also lists the products already using it. Otherwise the gallery designs a template from
// this asset in the studio, as before.
// A deliverable with a print kind (the brand book) always uses the gallery, filtered to the
// products that print it as it is; picking one copies its file into the kit, then opens the studio.
function useItOn(state, entry) {
  const sec = el('section', 'dass-section');
  const printable = entry.source === 'deliverable' && !!entry.printKind;
  sec.appendChild(el('h3', 'dass-section-title', printable ? 'Print it as a book' : 'Use it on…'));
  const host = el('div', 'dass-use-host');
  const shelf = !printable && productShelfOnPage(state);
  const open = button(shelf ? 'Choose a product' : printable ? 'Choose a book' : 'Choose a template', 'dass-btn dass-btn-primary', async () => {
    open.hidden = true;
    host.innerHTML = '';
    const gallery = el('div', 'dass-gallery');
    const studio = el('div', 'dass-studio');
    host.append(gallery, studio);
    if (!shelf && state.ctx.bus) {
      // The gallery tells us which template was picked; this widget opens the studio for it.
      const off = state.ctx.bus.on('template.picked', p => {
        if (!p || p.assetId !== entry.id) return;
        if (entry.source === 'asset') launchStudio(state, studio, { assetId: entry.id, templateId: p.templateId });
        else if (printable && productShelfOnPage(state)) {
          // My products makes the book from this file: its photos show the file on the book
          // (front, open, back) and its pages can be looked through before it is made.
          state.ctx.bus.emit('product.create', { templateId: p.templateId, name: p.name || '', handled: false });
        }
        else if (printable) printFromDeliverable(state, studio, entry, p.templateId);
        else designFromBrand(state, studio, p.templateId);
      });
      state.drawerCleanups.push(off);
    }
    try {
      await state.ctx.mountWidget('dashboardCatalog', gallery, shelf
        ? { title: '', instructions: `Use my ${String(entry.label || 'logo').toLowerCase()}.` }
        : { assetId: entry.id, launch: 'event', title: '', assetKind: printable ? entry.printKind : (entry.kind || '') });
    } catch (err) {
      gallery.innerHTML = '';
      gallery.appendChild(el('p', 'dass-muted', 'The template gallery is not available right now.'));
    }
  });
  sec.append(open, host);
  if (shelf && isLogoPackage(state, entry)) usedOnProducts(state, sec, 'logo');
  sec.openGallery = () => { if (!open.hidden) open.click(); };
  return sec;
}

/** A finished file the client can have printed as it is (their brand book as a book). */
function printsAsBook(entry) {
  return !!entry && entry.source === 'deliverable' && !!entry.printKind && !entry.locked && !!entry.ready;
}

/**
 * What can go on a product. A stored file (source 'asset') can. The logo from the brand
 * deliverables is not a stored file: its id is made up by the library, so it is never sent to
 * the server as a file id; the product is designed from the client's brand instead (the server
 * finds their logo itself). A deliverable the tenant marks with a print kind (the brand book)
 * goes on the products that print that kind as it is; other documents cannot.
 */
function canUseOnProducts(entry) {
  if (entry.source === 'asset') return true;
  if (entry.source === 'deliverable' && entry.printKind) return true;
  return entry.source === 'deliverable' && entry.kind === 'image';
}

/** Copies a printable deliverable's file into the kit (POST .../print-file), then opens the studio on it. */
async function printFromDeliverable(state, into, entry, templateId) {
  into.innerHTML = '';
  const note = el('p', 'dass-muted', 'Preparing your file…');
  note.setAttribute('role', 'status');
  into.appendChild(note);
  if (state.simulate) { note.textContent = 'Preview: your file would open on that product.'; return; }
  try {
    const res = await fetch(`/api/client/library/deliverables/${encodeURIComponent(entry.id)}/print-file`,
      { method: 'POST', headers: HEADERS });
    let body = {};
    try { body = await res.json(); } catch (_) { /* no body */ }
    if (!res.ok || !body.assetId) throw new Error(body.message || '');
    await launchStudio(state, into, { assetId: body.assetId, templateId });
  } catch (err) {
    into.innerHTML = '';
    const p = el('p', 'dass-soon', (err && err.message) || 'We could not prepare that file right now. Try again in a moment.');
    p.setAttribute('role', 'alert');
    into.appendChild(p);
  }
}

/** Designs the picked product in the client's brand, then opens it in the studio. Always says what happened. */
async function designFromBrand(state, into, templateId) {
  into.innerHTML = '';
  const note = el('p', 'dass-muted', 'Designing your product…');
  note.setAttribute('role', 'status');
  into.appendChild(note);
  const fail = text => {
    into.innerHTML = '';
    const p = el('p', 'dass-soon', text);
    p.setAttribute('role', 'alert');
    into.appendChild(p);
  };
  if (state.simulate) { note.textContent = 'Preview: the product would be designed in your brand.'; return; }
  try {
    const res = await fetch('/api/client/resources/design', { method: 'POST', headers: HEADERS, body: JSON.stringify({ templateId }) });
    if (!res.ok) {
      let text = '';
      try { text = (await res.json()).message || ''; } catch (_) { /* no body */ }
      fail(res.status === 429
        ? (text || 'You have used this month\'s designs. More become available next month.')
        : 'We could not design that product right now. Try again in a moment.');
      return;
    }
    const made = await res.json();
    if (state.ctx.bus) state.ctx.bus.emit('resource.updated', { templateId, resourceId: made.id });
    await launchStudio(state, into, { resourceId: made.id, templateId });
  } catch (_) {
    fail('We could not design that product right now. Try again in a moment.');
  }
}

function productShelfOnPage(state) {
  if (!state.ctx.bus) return false;
  const probe = { available: false };
  state.ctx.bus.emit('product.available', probe);
  return !!probe.available;
}

/** "On 3 of your products": each opens in My products. */
async function usedOnProducts(state, sec, item) {
  const box = el('div', 'dass-used-on');
  sec.appendChild(box);
  let list;
  if (state.simulate) {
    list = [{ id: 'p1', name: 'Logo tee' }, { id: 'p2', name: 'Business card' }];
  } else {
    try {
      const [used, all] = await Promise.all([
        getJson(`/api/client/products/used-in?item=${encodeURIComponent(item)}`),
        getJson('/api/client/products'),
      ]);
      const ids = new Set((used && used.productIds) || []);
      list = (Array.isArray(all) ? all : []).filter(p => ids.has(p.id));
    } catch (_) { return; }
  }
  if (!list.length) return;
  box.appendChild(el('p', 'dass-muted', `On ${list.length} of your product${list.length === 1 ? '' : 's'}:`));
  const row = el('div', 'dass-actions');
  list.slice(0, 8).forEach(p => {
    row.appendChild(button(p.name, 'dass-btn', () => {
      if (state.simulate) return;
      state.ctx.bus.emit('product.open', { id: p.id, handled: false });
    }));
  });
  box.appendChild(row);
}

/** Mounts resourceStudio in `into`, or says it is coming soon when that module is not shipped. */
async function launchStudio(state, into, config) {
  const { ctx } = state;
  // One product drawer everywhere: the studio opens in the host drawer as four steps.
  if (ctx.panel && ctx.mountWidget) {
    ctx.panel.open({
      title: 'Make it yours',
      mount(body) { ctx.mountWidget('resourceStudio', body, { ...config, title: '', stepper: true }); },
    });
    return;
  }
  into.innerHTML = '';
  into.appendChild(el('p', 'dass-muted', 'Opening the studio…'));
  const stage = el('div', 'dass-studio-body');
  try {
    if (!ctx.mountWidget) throw new Error('no mountWidget');
    into.innerHTML = '';
    into.appendChild(stage);
    await ctx.mountWidget('resourceStudio', stage, config);
  } catch (err) {
    into.innerHTML = '';
    const msg = el('p', 'dass-soon');
    msg.setAttribute('role', 'status');
    msg.textContent = 'Ordering from here is coming soon. Your design is saved and will be ready to use.';
    into.appendChild(msg);
  }
}

// ── The library view ────────────────────────────────────────────────────────────────────

function buildCard(state, entry) {
  const card = el('button', 'dass-card');
  card.type = 'button';
  const shownStage = stageOf(state, entry);
  const showPill = !state.designStatusOnly || isProduct(entry);
  card.setAttribute('aria-label', `${entry.label}${showPill ? ', ' + shownStage : ''}${entry.locked ? ', locked' : ''}`);
  const thumb = el('div', 'dass-thumb');
  paintPreview(thumb, entry, state.simulate);
  card.appendChild(thumb);
  const body = el('div', 'dass-card-body');
  body.appendChild(el('div', 'dass-card-label', entry.label));
  const row = el('div', 'dass-card-row');
  if (showPill || entry.locked) row.appendChild(el('span', 'dass-pill dass-stage-' + slug(shownStage), entry.locked ? 'Locked' : shownStage));
  if (state.showPrices && entry.fromPrice) row.appendChild(el('span', 'dass-price', `from ${money(entry.fromPrice)}`));
  body.appendChild(row);
  const when = updatedLabel(entry.updatedAt);
  if (when) body.appendChild(el('div', 'dass-card-date', when));
  card.appendChild(body);
  // Books open like every other picture: the pop-up with its controls, and "Look inside" there
  // loads the page viewer.
  card.addEventListener('click', () => {
    if (isLogoPackage(state, entry) && openLogoFamily(state.data.identity, identityOpts(state, () => openDrawer(state, entry)))) return;
    if (!entry.locked && hasImage(entry)) openLightbox(state, entry, card);
    else openDrawer(state, entry);
  });
  if (!entry.locked) return card;
  // A locked direction shows its price on the button: the card and the button are siblings
  // (a link cannot sit inside a button).
  const wrap = el('div', 'dass-card-wrap');
  wrap.appendChild(card);
  wrap.appendChild(unlockLink(state, entry, 'dass-btn dass-btn-primary dass-card-unlock'));
  return wrap;
}

/** The kit's logo deliverable opens the logo family when the library carries one. */
function isLogoPackage(state, entry) {
  return !entry.locked && entry.source === 'deliverable' && entry.kind === 'image' && hasLogoFamily(state.data.identity);
}

function identityOpts(state, details) {
  return {
    panel: state.ctx.panel,
    simulate: state.simulate,
    brand: state.data.brandName || '',
    details: details || null,
    // "Make something with this" on one logo version: My products opens its drawer with it pinned.
    makeWith: productShelfOnPage(state)
      ? (version, way) => state.ctx.bus.emit('product.withLogo', { handled: false, version: version.key, label: version.label,
        colourway: way, imageUrl: (version.ways.find(w => w.key === way) || version.ways[0] || {}).url || null })
      : null,
    ask: consultantOnPage(state)
      ? prompt => state.ctx.bus.emit('consultant.open', { handled: false, prompt })
      : null,
  };
}

function hasImage(entry) {
  return !!(entry.inlineSvg || entry.thumbnailUrl || entry.previewUrl);
}

/** "Updated 12 Nov", or '' when there is no date. */
function updatedLabel(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  return `Updated ${d.toLocaleDateString(undefined, { day: 'numeric', month: 'short' })}`;
}

// -- Lightbox ---------------------------------------------------------------------------
// A modal viewer over the visible entries that have a picture: Escape closes and focus goes
// back to the tile, the arrow keys move between items, Download sits inside.
// `list` pages through other entries than the visible kit (an alternate direction's files);
// those are not in the kit, so they offer no Refine.
// A two-sided or folded design stores one preview per side as format "face-<side>".
function isSideFile(key) {
  return /^face-|^faces$|^print-png-./.test(String(key));
}
function sidesOf(entry) {
  return (entry.formats || []).filter(f => /^face-/.test(String(f.key))).map(f => {
    const key = String(f.key).slice(5);
    return { key, url: f.url, label: key.charAt(0).toUpperCase() + key.slice(1).replace(/[-_]+/g, ' ') };
  });
}

function openLightbox(state, entry, opener, list) {
  const items = (list || state.shown || []).filter(e => !e.locked && hasImage(e));
  let index = Math.max(0, items.findIndex(e => e.id === entry.id));
  if (!items.length) { openDrawer(state, entry); return; }

  const overlay = el('div', 'dass-lb');
  const dialog = el('div', 'dass-lb-dialog');
  dialog.setAttribute('role', 'dialog');
  dialog.setAttribute('aria-modal', 'true');
  dialog.tabIndex = -1;
  const title = el('h2', 'dass-lb-title');
  title.id = `dass-lb-${Math.random().toString(36).slice(2, 8)}`;
  dialog.setAttribute('aria-labelledby', title.id);
  const stageBox = el('div', 'dass-lb-stage');
  const meta = el('p', 'dass-lb-meta');
  const live = el('p', 'dass-lb-live');
  live.setAttribute('role', 'status');
  const actions = el('div', 'dass-lb-actions');
  const prev = button('‹', 'dass-btn dass-lb-nav', () => go(-1));
  prev.setAttribute('aria-label', 'Previous');
  const next = button('›', 'dass-btn dass-lb-nav', () => go(1));
  next.setAttribute('aria-label', 'Next');
  const download = button('Download', 'dass-btn dass-btn-primary');
  const details = button('Details', 'dass-btn', () => { const e = items[index]; close(); openDrawer(state, e); });
  const look = button('Look inside', 'dass-btn', () => { const e = items[index]; close(); openBook(state, e); });
  const print = button('Print it as a book', 'dass-btn', () => { const e = items[index]; close(); openDrawer(state, e, { printIt: true }); });
  const refine = refineButton(state, () => items[index], () => close());
  if (list) refine.hidden = true;
  const closeBtn = button('×', 'dass-btn dass-lb-close', () => close());
  closeBtn.setAttribute('aria-label', 'Close');
  const head = el('div', 'dass-lb-head');
  head.append(title, closeBtn);
  const navGroup = el('div', 'dass-lb-group');
  navGroup.append(prev, next);
  const mainGroup = el('div', 'dass-lb-group');
  mainGroup.append(refine, details, look, print, download);
  actions.append(navGroup, mainGroup);
  dialog.append(head, stageBox, meta, actions, live);
  overlay.appendChild(dialog);

  const views = el('div', 'dass-lb-views');
  views.setAttribute('role', 'group');
  views.setAttribute('aria-label', 'View');
  stageBox.after(views);
  // Colours the product is sold in: the photos are recoloured server-side (?colour=key).
  const colours = el('div', 'dass-lb-colours');
  colours.setAttribute('role', 'group');
  colours.setAttribute('aria-label', 'Product colour');
  views.after(colours);
  // A product printed as a wrap (a mug) turns to show the rest of it (?turn=deg).
  const turns = el('div', 'dass-lb-views dass-lb-turns');
  turns.setAttribute('role', 'group');
  turns.setAttribute('aria-label', 'Turn the product');
  colours.after(turns);
  const TURN_LABELS = { '-90': 'Left side', '0': 'Front', '90': 'Right side' };
  let view = 0;
  let colour = null;
  let turn = 0;

  // A product design shows on its product's photos first; then the flat artwork, one view per
  // printed side ("Design" when there is only one).
  function paintView(e) {
    const shots = e.mockups || [];
    const sides = sidesOf(e);
    stageBox.innerHTML = '';
    const pic = el('div', 'dass-lb-pic');
    const flat = view >= shots.length;
    const swatches = e.mockupColours || [];
    const shot = flat ? null : withParam(withColour(shots[view], colour), 'turn', turn ? String(turn) : null);
    const side = flat && sides.length ? sides[Math.min(view - shots.length, sides.length - 1)] : null;
    // paintPreview recognises a photo by its URL being one of the entry's mockups.
    const shown = side
      ? Object.assign({}, e, { thumbnailUrl: side.url, previewUrl: side.url, inlineSvg: state.simulate ? e.inlineSvg : null, mockups: [] })
      : Object.assign({}, e, { thumbnailUrl: shot, mockups: shot ? shots.concat(shot) : shots });
    paintPreview(pic, shown, state.simulate);
    stageBox.appendChild(pic);
    views.innerHTML = '';
    views.hidden = !shots.length && sides.length < 2;
    const flats = sides.length > 1 ? sides.map(s => s.label) : ['Design'];
    const labels = shots.map((_, i) => (shots.length === 1 ? 'On the product' : `Photo ${i + 1}`)).concat(flats);
    labels.forEach((label, i) => {
      const b = button(label, 'dass-lb-view', () => { view = i; paintView(e); b.focus(); });
      b.setAttribute('aria-pressed', String(i === Math.min(view, labels.length - 1)));
      views.appendChild(b);
    });
    colours.innerHTML = '';
    colours.hidden = flat || swatches.length < 2;
    if (!colours.hidden) {
      const name = el('span', 'dass-lb-colour-name');
      const current = swatches.find(c => c.key === colour);
      name.textContent = current ? current.label : 'As photographed';
      swatches.forEach(c => {
        const b = button('', 'dass-lb-swatch', () => {
          colour = colour === c.key ? null : c.key;
          paintView(e);
          const again = colours.querySelector(`[data-key="${CSS.escape(c.key)}"]`);
          if (again) again.focus();
        });
        b.dataset.key = c.key;
        b.style.setProperty('--dass-swatch', c.hex);
        b.title = c.label;
        b.setAttribute('aria-label', c.label);
        b.setAttribute('aria-pressed', String(c.key === colour));
        colours.appendChild(b);
      });
      colours.appendChild(name);
    }
    const angles = e.mockupTurns || [];
    turns.innerHTML = '';
    turns.hidden = flat || angles.length < 2;
    if (!turns.hidden) {
      angles.forEach(a => {
        const b = button(TURN_LABELS[String(a)] || `${a}\u00b0`, 'dass-lb-view', () => {
          turn = a;
          paintView(e);
          const again = turns.querySelector(`[data-turn="${a}"]`);
          if (again) again.focus();
        });
        b.dataset.turn = String(a);
        b.setAttribute('aria-pressed', String(a === turn));
        turns.appendChild(b);
      });
    }
  }

  function withParam(url, name, value) {
    if (!url || !value) return url;
    return url + (url.indexOf('?') >= 0 ? '&' : '?') + name + '=' + encodeURIComponent(value);
  }

  function withColour(url, key) {
    if (!url || !key) return url;
    return url + (url.indexOf('?') >= 0 ? '&' : '?') + 'colour=' + encodeURIComponent(key);
  }

  function show() {
    const e = items[index];
    title.textContent = e.label;
    view = 0;
    colour = null;
    turn = 0;
    paintView(e);
    const bits = [e.stage, updatedLabel(e.updatedAt)];
    if (e.meta) Object.keys(e.meta).forEach(k => bits.push(e.meta[k]));
    meta.textContent = bits.filter(Boolean).join(' \u00b7 ');
    const fmt = e.ready && e.formats && (isBook(e) && e.formats.find(f => /pdf$/i.test(String(f.key))) || e.formats[0]);
    download.hidden = !fmt;
    download.textContent = fmt && isBook(e) ? 'Download PDF' : 'Download';
    look.hidden = state.simulate || !isBook(e);
    print.hidden = !printsAsBook(e);
    download.onclick = () => {
      if (!fmt) return;
      if (state.simulate) { live.textContent = 'Downloads are off in preview'; return; }
      const ext = String(fmt.key).replace(/^print-/, '');
      startDownload(fmt.url, `${slug(e.label)}.${/^[a-z0-9]{2,5}$/.test(ext) ? ext : 'bin'}`);
    };
    prev.hidden = next.hidden = items.length < 2;
    live.textContent = `${e.label}, ${index + 1} of ${items.length}`;
  }
  function go(step) { index = (index + step + items.length) % items.length; show(); }

  function onKey(ev) {
    if (ev.key === 'Escape') { ev.preventDefault(); close(); return; }
    if (ev.key === 'ArrowRight') { ev.preventDefault(); go(1); return; }
    if (ev.key === 'ArrowLeft') { ev.preventDefault(); go(-1); return; }
    if (ev.key !== 'Tab') return;
    const focusable = Array.from(dialog.querySelectorAll('button:not([hidden])')).filter(b => !b.disabled);
    if (!focusable.length) return;
    const first = focusable[0], last = focusable[focusable.length - 1];
    if (ev.shiftKey && document.activeElement === first) { ev.preventDefault(); last.focus(); }
    else if (!ev.shiftKey && document.activeElement === last) { ev.preventDefault(); first.focus(); }
  }
  function close() {
    document.removeEventListener('keydown', onKey, true);
    overlay.remove();
    if (opener && opener.isConnected) opener.focus();
  }
  overlay.addEventListener('click', ev => { if (ev.target === overlay) close(); });
  document.addEventListener('keydown', onKey, true);
  show();
  document.body.appendChild(overlay);
  dialog.focus();
}

// -- Work in progress and failures -------------------------------------------------------

function range(est) {
  if (!est || est.minMinutes == null || est.maxMinutes == null) return '';
  return est.minMinutes === est.maxMinutes ? `Usually ${est.minMinutes} minutes`
    : `Usually ${est.minMinutes}\u2013${est.maxMinutes} minutes`;
}

function supportHref(state, failure) {
  if (failure && failure.supportUrl) return failure.supportUrl;
  if (state.supportUrl) return state.supportUrl;
  if (state.supportEmail) return `mailto:${state.supportEmail}`;
  return null;
}

function buildPending(state, p) {
  const card = el('div', 'dass-pending-card' + (p.failed ? ' dass-pending-failed' : ''));
  card.setAttribute('role', p.failed ? 'alert' : 'group');
  card.appendChild(el('div', 'dass-pending-title', p.title || 'Your brand'));
  if (!p.failed) {
    card.appendChild(el('div', 'dass-pending-stage', p.stage || p.statusNote || 'Getting started'));
    const est = range(p.estimate);
    if (est) card.appendChild(el('div', 'dass-pending-est', est));
    const bar = el('div', 'dass-progress');
    bar.setAttribute('role', 'progressbar');
    bar.setAttribute('aria-label', p.stage || 'Progress');
    bar.appendChild(el('div', 'dass-progress-bar'));
    card.appendChild(bar);
    return card;
  }
  const f = p.failure || {};
  card.appendChild(el('div', 'dass-pending-stage', f.message || "We've been told and are looking into it."));
  const row = el('div', 'dass-actions');
  if (f.retryable && f.retryUrl) {
    const retry = button('Try again', 'dass-btn dass-btn-primary', async () => {
      if (state.simulate) { retry.textContent = 'Retry is off in preview'; return; }
      retry.disabled = true;
      try {
        const res = await fetch(f.retryUrl, { method: 'POST', headers: HEADERS });
        if (!res.ok) throw new Error(String(res.status));
        load(state, false);
      } catch (_) {
        retry.disabled = false;
        retry.textContent = 'Could not retry. Try again';
      }
    });
    row.appendChild(retry);
  }
  const href = supportHref(state, f);
  if (href) {
    const a = el('a', 'dass-btn', 'Contact support');
    a.href = href;
    row.appendChild(a);
  }
  if (row.children.length) card.appendChild(row);
  return card;
}

// ── Other directions (the alternates shelf) ─────────────────────────────────────────────
// Once a direction is chosen the kit shows only its files; the package's other directions sit
// here, smaller, so they are never lost. Switching goes through variantChooser's switch helper
// (confirm here, Undo after the reload); a locked one keeps its unlock offer.

/** How many switches the package leaves, said after the confirm question; nothing when unlimited. */
function switchesNote(left) {
  if (left === null || left === undefined) return ' You can switch back any time.';
  if (left <= 0) return '';
  return left === 1
    ? ' This is the last switch in your package; Undo right after does not count.'
    : ` Your package has ${left} switches left; Undo right after does not count.`;
}

function loadSwitch() {
  return import('/widgets/variantChooser/switch.js').catch(() => null);
}

async function switchTo(alt) {
  const mod = await loadSwitch();
  if (mod && mod.chooseVariant) {
    await mod.chooseVariant(alt.workItemId, alt.key, { previous: alt.chosenKey, label: alt.label, previousLabel: alt.chosenLabel });
    return;
  }
  const res = await fetch(`/api/client/workspace/${encodeURIComponent(alt.workItemId)}/variants/${encodeURIComponent(alt.key)}/choose`,
    { method: 'POST', headers: HEADERS });
  if (!res.ok) { const err = new Error('choose failed'); err.status = res.status; throw err; }
  location.reload();
}

/** The alternate's own files that have a picture: what its tile shows and View pages through. */
function altFiles(alt) {
  return alt.locked ? [] : (alt.entries || []).filter(e => !e.locked && hasImage(e));
}

function buildAlternate(state, alt) {
  const files = altFiles(alt);
  const tile = el('article', 'dass-alt' + (alt.locked ? ' dass-alt-locked' : '') + (files.length ? ' dass-alt-files' : ''));
  tile.setAttribute('aria-label', `${alt.label} direction, ${alt.locked ? 'locked' : 'alternative'}`);
  if (!files.length) {
    const thumb = el('div', 'dass-thumb dass-alt-thumb');
    // The direction's logo says the most at a glance; its brand book cover when it has none.
    const hasLogo = !!(alt.logoUrl || alt.logoSvg);
    paintPreview(thumb, hasLogo
      ? { kind: 'image', thumbnailUrl: alt.logoUrl, inlineSvg: alt.logoSvg, locked: alt.locked }
      : { kind: 'pdf', thumbnailUrl: alt.previewUrl, locked: alt.locked }, state.simulate);
    tile.appendChild(thumb);
  }

  const body = el('div', 'dass-alt-body');
  const row = el('div', 'dass-alt-row');
  if (alt.colour && /^#[0-9a-fA-F]{6}$/.test(alt.colour)) {
    const chip = el('span', 'dass-alt-chip');
    chip.style.background = alt.colour; // the direction's own brand colour (client artwork)
    chip.setAttribute('aria-hidden', 'true');
    row.appendChild(chip);
  }
  row.append(el('h4', 'dass-alt-name', alt.label),
    el('span', 'dass-pill dass-alt-pill', alt.locked ? 'Not in your package' : 'Alternative'));
  body.appendChild(row);
  if (alt.descriptor) body.appendChild(el('p', 'dass-alt-desc', alt.descriptor));

  const actions = el('div', 'dass-alt-actions');
  const lookMsg = el('p', 'dass-alt-msg');
  lookMsg.setAttribute('role', 'status');
  if (files.length) {
    // Its files, each opening the same pop-up as the kit's own; a brand book has Look inside there.
    const strip = el('div', 'dass-alt-strip');
    files.forEach(f => {
      const fileBtn = el('button', 'dass-alt-file');
      fileBtn.type = 'button';
      fileBtn.setAttribute('aria-label', `View ${f.label}`);
      const pic = el('div', 'dass-thumb dass-alt-file-pic');
      paintPreview(pic, f, state.simulate);
      fileBtn.append(pic, el('span', 'dass-alt-file-label', f.label));
      fileBtn.addEventListener('click', () => openLightbox(state, f, fileBtn, files));
      strip.appendChild(fileBtn);
    });
    body.appendChild(strip);
    const view = button('View', 'dass-btn', () => openLightbox(state, files[0], view, files));
    view.setAttribute('aria-label', `View ${alt.label}`);
    actions.appendChild(view);
  } else {
    const look = button('Look inside', 'dass-btn', async () => {
      if (state.simulate) { lookMsg.textContent = 'Preview: the brand book opens here.'; return; }
      look.disabled = true;
      try { await lookInside(state, alt.workItemId, alt.key); }
      catch (_) { lookMsg.textContent = 'The preview is not available right now.'; }
      finally { look.disabled = false; }
    });
    look.setAttribute('aria-label', `Look inside ${alt.label}`);
    actions.appendChild(look);
  }
  if (alt.locked) {
    if (alt.offer && alt.offer.url) {
      const a = el('a', 'dass-btn', alt.offer.priceLabel ? `Unlock for ${alt.offer.priceLabel}` : `Unlock ${alt.label}`);
      a.href = alt.offer.url;
      actions.appendChild(a);
    } else if (state.upgradeUrl) {
      const a = el('a', 'dass-btn', `Unlock ${alt.label}`);
      a.href = state.upgradeUrl;
      actions.appendChild(a);
    }
  } else {
    const msg = el('p', 'dass-alt-msg');
    msg.setAttribute('role', 'status');
    const use = button('Use this direction', 'dass-btn', () => {
      actions.hidden = true;
      confirmBox.hidden = false;
      confirmBox.querySelector('button').focus();
    });
    actions.appendChild(use);
    if (alt.assetCount && !files.length) actions.appendChild(el('span', 'dass-alt-count', `${alt.assetCount} file${alt.assetCount === 1 ? '' : 's'} kept`));

    const confirmBox = el('div', 'dass-alt-confirm');
    confirmBox.hidden = true;
    confirmBox.appendChild(el('p', 'dass-alt-confirm-text',
      `Switch your brand to ${alt.label}? Your kit, the Consultant and anything new will follow it.`
      + (alt.chosenLabel ? ` ${alt.chosenLabel} stays here.` : '')
      + switchesNote(alt.switchesLeft)));
    const yes = button(`Switch to ${alt.label}`, 'dass-btn dass-btn-primary', async () => {
      if (state.simulate) { msg.textContent = 'Preview: nothing was changed.'; return; }
      yes.disabled = no.disabled = true;
      msg.textContent = 'Switching…';
      try {
        await switchTo(alt);
      } catch (err) {
        yes.disabled = no.disabled = false;
        msg.textContent = err && err.status === 409
          ? (alt.switchesLeft === 0 && alt.chosenKey
            ? 'You have used the direction switches in your package. Upgrade to switch again.'
            : 'Your package includes one direction and it is already chosen. Upgrade to switch.')
          : 'We could not switch right now. Try again.';
      }
    });
    const no = button('Cancel', 'dass-btn', () => { confirmBox.hidden = true; actions.hidden = false; msg.textContent = ''; use.focus(); });
    const btns = el('div', 'dass-alt-actions');
    btns.append(yes, no);
    confirmBox.append(btns);
    body.append(actions, confirmBox, msg, lookMsg);
    tile.appendChild(body);
    return tile;
  }
  body.append(actions, lookMsg);
  tile.appendChild(body);
  return tile;
}

function renderAlternates(state) {
  const box = state.altBox;
  box.innerHTML = '';
  const alts = (!state.data.showAll && state.data.alternates) || [];
  box.hidden = !alts.length || state.filter === 'print';
  if (box.hidden) return;
  // Folded away by default, like earlier work: the chosen kit is the page.
  const toggle = button(state.altOpen ? 'Hide other directions' : `Show other directions (${alts.length})`,
    'dass-link dass-alt-toggle', () => { state.altOpen = !state.altOpen; state.altFocus = true; renderAlternates(state); });
  toggle.setAttribute('aria-expanded', String(!!state.altOpen));
  box.appendChild(toggle);
  if (state.altFocus) { state.altFocus = false; toggle.focus(); }
  if (!state.altOpen) return;
  const owned = alts.filter(a => !a.locked).length;
  box.appendChild(el('h3', 'dass-section-title',
    owned ? `Other directions in your package (${owned})` : 'Other directions'));
  const list = el('div', 'dass-alt-grid');
  alts.forEach(a => list.appendChild(buildAlternate(state, a)));
  box.appendChild(list);
}

// ── All products: catalogue items not designed yet, each designable from the monthly allowance ──

const MODES = [
  { key: 'ready', label: 'Ready designs' },
  { key: 'all', label: 'All products' },
];

function sampleProducts() {
  return {
    templates: [
      { id: 't-sticker', name: 'Round sticker', category: 'Stickers', digitalOnly: false, size: '50 × 50 mm', previewUrl: null, fromPrice: { amount: 0.9, currency: 'USD' } },
      { id: 't-tote', name: 'Tote bag', category: 'Merch', digitalOnly: false, size: null, previewUrl: null, fromPrice: { amount: 16, currency: 'USD' } },
      { id: 't-poster', name: 'A2 poster', category: 'Posters', digitalOnly: false, size: '420 × 594 mm', previewUrl: null, fromPrice: { amount: 12, currency: 'USD' } },
    ],
    allowance: { designsRemaining: 4, designsPerMonth: 5, enforced: true, credit: [{ amount: 20, currency: 'USD', expiresAt: null }] },
  };
}

async function loadProducts(state) {
  if (state.simulate) { state.products = sampleProducts(); return; }
  const [templates, allowance] = await Promise.all([
    fetch('/api/client/templates', { headers: HEADERS }).then(r => (r.ok ? r.json() : [])).catch(() => []),
    fetch('/api/client/resources/allowance', { headers: HEADERS }).then(r => (r.ok ? r.json() : null)).catch(() => null),
  ]);
  state.products = { templates: Array.isArray(templates) ? templates : [], allowance };
}

function allowanceText(a) {
  if (!a) return '';
  const parts = [];
  if (a.designsPerMonth != null && a.designsRemaining != null) {
    parts.push(a.designsRemaining > 0
      ? `Designing a product uses 1 of your ${a.designsRemaining} designs left this month (of ${a.designsPerMonth}).`
      : `You have used all ${a.designsPerMonth} designs for this month.`);
  }
  (a.credit || []).forEach(c => {
    const exp = c.expiresAt ? ` until ${new Date(c.expiresAt).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })}` : '';
    parts.push(`Print credit: ${money({ amount: c.amount, currency: c.currency })}${exp}.`);
  });
  return parts.join(' ');
}

function renderProducts(state) {
  const box = state.productsBox;
  box.innerHTML = '';
  box.hidden = state.mode !== 'all' || state.filter === 'designs' || !state.products;
  if (box.hidden) return;
  const have = new Set((state.data.entries || []).map(e => e.templateId).filter(Boolean));
  const list = state.products.templates.filter(t => !t.digitalOnly && !have.has(t.id));
  box.appendChild(el('h3', 'dass-section-title', 'More products to design'));
  const a = state.products.allowance;
  const line = allowanceText(a);
  if (line) box.appendChild(el('p', 'dass-muted', line));
  const msg = el('p', 'dass-muted dass-product-msg');
  msg.setAttribute('role', 'status');
  box.appendChild(msg);
  if (!list.length) {
    box.appendChild(el('p', 'dass-muted', 'Every product in the catalogue is already in your kit.'));
    return;
  }
  const outOfDesigns = !!(a && a.enforced && a.designsRemaining != null && a.designsRemaining <= 0);
  const grid = el('div', 'dass-grid');
  list.forEach(t => {
    const card = el('div', 'dass-card dass-product');
    const thumb = el('div', 'dass-thumb');
    const shots = (t.photos && t.photos.length) ? t.photos : (t.previewUrl ? [t.previewUrl] : []);
    if (t.photos && t.photos.length) thumb.classList.add('dass-thumb-photo');
    let shown = 0;
    const paintShot = i => {
      shown = i;
      if (!shots.length || state.simulate) { thumb.innerHTML = IMG_ICON; return; }
      fetchBlobUrl(shots[i]).then(url => {
        if (shown !== i) return;
        if (!url) { thumb.innerHTML = IMG_ICON; return; }
        const img = document.createElement('img');
        img.src = url; img.alt = '';
        thumb.innerHTML = ''; thumb.appendChild(img);
      });
    };
    paintShot(0);
    card.appendChild(thumb);
    if (shots.length > 1 && !state.simulate) {
      const dots = el('div', 'dass-dots');
      dots.setAttribute('role', 'group');
      dots.setAttribute('aria-label', `${t.name} photos`);
      shots.forEach((_, i) => {
        const d = button('', 'dass-dot', () => {
          dots.querySelectorAll('.dass-dot').forEach((x, j) => x.setAttribute('aria-pressed', String(j === i)));
          paintShot(i);
        });
        d.setAttribute('aria-label', `Photo ${i + 1} of ${shots.length}`);
        d.setAttribute('aria-pressed', String(i === 0));
        dots.appendChild(d);
      });
      card.appendChild(dots);
    }
    const body = el('div', 'dass-card-body');
    body.appendChild(el('div', 'dass-card-label', t.name));
    const row = el('div', 'dass-card-row');
    row.appendChild(el('span', 'dass-pill', t.size || t.category || 'Product'));
    if (state.showPrices && t.fromPrice) row.appendChild(el('span', 'dass-price', `from ${money(t.fromPrice)}`));
    body.appendChild(row);
    const go = button('Design it', 'dass-btn dass-btn-primary', async () => {
      if (state.simulate) { msg.textContent = `Preview: ${t.name} would be designed in your brand.`; return; }
      go.disabled = true;
      msg.textContent = `Designing your ${t.name.toLowerCase()}…`;
      try {
        const res = await fetch('/api/client/resources/design', { method: 'POST', headers: HEADERS, body: JSON.stringify({ templateId: t.id }) });
        if (!res.ok) {
          let text = '';
          try { text = (await res.json()).message || ''; } catch (_) { /* no body */ }
          msg.textContent = res.status === 429
            ? (text || 'You have used this month\'s designs. More become available next month.')
            : 'Could not design that product right now. Try again in a moment.';
          go.disabled = false;
          return;
        }
        if (state.ctx.bus) state.ctx.bus.emit('resource.updated', { templateId: t.id });
        else await load(state, false);
      } catch (_) {
        msg.textContent = 'Could not design that product right now. Try again in a moment.';
        go.disabled = false;
      }
    });
    go.disabled = outOfDesigns;
    go.setAttribute('aria-label', `Design a ${t.name}`);
    body.appendChild(go);
    card.appendChild(body);
    grid.appendChild(card);
  });
  box.appendChild(grid);
}

function visible(state) {
  return state.data.entries.filter(e => {
    if (state.filter === 'designs' && e.group !== 'design') return false;
    if (state.filter === 'print' && e.group !== 'print') return false;
    if (state.filter === 'artwork' && !isArtwork(e)) return false;
    return true;
  });
}

function renderView(state) {
  const { root } = state;
  const scoped = visible(state);
  const counts = {};
  scoped.forEach(e => { const k = stageOf(state, e); counts[k] = (counts[k] || 0) + 1; });

  // Stage chips only help when the items are in more than one stage; the Designs / Print
  // switch only when the library holds both. One filter row, never two saying the same thing.
  const stages = (state.designStatusOnly ? ['Draft', 'Ready'] : STAGES).filter(s => counts[s]);
  if (state.stage && !counts[state.stage]) state.stage = null;
  const chips = root.querySelector('.dass-chips');
  chips.innerHTML = '';
  chips.hidden = stages.length < 2;
  if (!chips.hidden) {
    const all = button(`All ${scoped.length}`, 'dass-chip', () => { state.stage = null; renderView(state); });
    all.setAttribute('aria-pressed', String(!state.stage));
    chips.appendChild(all);
    stages.forEach(s => {
      const c = button(`${s} ${counts[s]}`, 'dass-chip', () => { state.stage = state.stage === s ? null : s; renderView(state); });
      c.setAttribute('aria-pressed', String(state.stage === s));
      chips.appendChild(c);
    });
  }

  const groups = new Set(state.data.entries.map(e => e.group));
  const filters = root.querySelector('.dass-filters');
  const hasArtwork = state.data.entries.some(isArtwork);
  filters.hidden = !(groups.has('design') && groups.has('print')) && !hasArtwork;
  const printBtn = filters.querySelector('.dass-filter[data-key="print"]');
  if (printBtn) printBtn.hidden = !state.showPrintTab;
  const artworkBtn = filters.querySelector('.dass-filter[data-key="artwork"]');
  if (artworkBtn) artworkBtn.hidden = !hasArtwork;
  if ((filters.hidden || (state.filter === 'artwork' && !hasArtwork)) && state.filter !== 'all') { state.filter = 'all'; renderView(state); return; }
  root.querySelectorAll('.dass-filter').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.key === state.filter)));

  const grid = root.querySelector('.dass-grid');
  grid.innerHTML = '';
  const shown = scoped.filter(e => !state.stage || stageOf(state, e) === state.stage);
  state.shown = shown;
  // Three sections in a fixed order: the identity (logo, book, then colours, type and voice), the
  // kit's own designs (signature, letterhead…) and print. Within each the library's order holds.
  // A quiet label names each section, only when more than one is on screen.
  const sections = { identity: [], design: [], print: [] };
  shown.forEach(e => {
    const key = e.source === 'deliverable' ? 'identity' : e.group === 'print' ? 'print' : 'design';
    sections[key].push(buildCard(state, e));
  });
  if (state.filter !== 'print' && state.filter !== 'artwork' && (!state.stage || state.stage === 'Design')) {
    sections.identity.push(...identityTiles(state.data.identity, identityOpts(state)));
  }
  const filled = SECTIONS.filter(s => sections[s.key].length);
  filled.forEach(s => {
    if (filled.length > 1 && (state.filter === 'all' || state.filter === 'designs')) grid.appendChild(el('h3', 'dass-group', s.label));
    sections[s.key].forEach(n => grid.appendChild(n));
  });

  const pend = root.querySelector('.dass-pending');
  pend.innerHTML = '';
  const pending = state.data.pending || [];
  const current = pending.filter(p => !p.past);
  const past = pending.filter(p => p.past);
  current.forEach(p => pend.appendChild(buildPending(state, p)));
  if (past.length) {
    pend.appendChild(el('h3', 'dass-section-title', 'Past engagements'));
    past.forEach(p => pend.appendChild(buildPending(state, p)));
  }
  pend.hidden = !pending.length;

  const note = root.querySelector('.dass-note');
  note.textContent = state.data.statusNote && !state.data.entries.length && !(state.data.pending || []).length
    ? state.data.statusNote : '';
  note.hidden = !note.textContent;

  const empty = state.emptyBox;
  empty.hidden = shown.length > 0 || !!note.textContent || (state.data.pending || []).length > 0;
  if (!state.data.entries.length) renderEmpty(empty, 'No brand assets yet. Complete a brand journey to see your designs here.');
  else if (!shown.length) renderEmpty(empty, 'Nothing here yet.');

  if (state.modes) state.modes.querySelectorAll('.dass-filter').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.mode === state.mode)));
  renderProducts(state);
  renderAlternates(state);
}

async function load(state, fromPoll) {
  clearTimeout(state.pollTimer);
  if (!fromPoll) clearPreviewCache();
  if (state.simulate) {
    state.data = sampleLibrary();
    if (state.mode === 'all') await loadProducts(state);
    renderView(state);
    return;
  }
  try {
    // Fresh read each time: this widget reloads right after other widgets change the library.
    const productsReady = state.mode === 'all' && !fromPoll ? loadProducts(state) : Promise.resolve();
    const data = await getJson(`/api/client/library${state.showAll ? '?showAll=true' : ''}`, { maxAgeMs: 0 });
    await productsReady;
    data.entries = data.entries || [];
    if (fromPoll && !data.inProgress) clearPreviewCache();
    state.data = data;
    state.errorBox.hidden = true;
    renderView(state);
    if (data.inProgress) {
      state.pollTimer = setTimeout(() => { if (state.root.isConnected) load(state, true); }, POLL_MS);
    }
  } catch (_) {
    const err = state.errorBox;
    err.hidden = false;
    renderError(err, 'Could not load your brand kit right now.', () => load(state, false));
    if (!state.data) state.data = { entries: [], hiddenCount: 0, showAll: false };
    renderView(state);
  }
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const defaultFilter = FILTERS.some(f => f.key === cfg.defaultFilter) && cfg.defaultFilter !== 'print' ? cfg.defaultFilter
    : (cfg.defaultFilter === 'print' && cfg.showPrintTab !== false && cfg.showPrintTab !== 'false' ? 'print' : 'all');
  const state = {
    ctx, simulate: !!ctx.simulate, root: container, data: null, showAll: false,
    filter: defaultFilter, stage: null, cleanups: [], drawerCleanups: [], pollTimer: null,
    upgradeUrl: typeof cfg.upgradeUrl === 'string' ? cfg.upgradeUrl.trim() : '/live/subscribe',
    showPrices: cfg.showPrices !== false && cfg.showPrices !== 'false',
    supportEmail: typeof cfg.supportEmail === 'string' ? cfg.supportEmail.trim() : '',
    supportUrl: typeof cfg.supportUrl === 'string' ? cfg.supportUrl.trim() : '',
    showAllProducts: cfg.showAllProducts !== false && cfg.showAllProducts !== 'false',
    showPrintTab: cfg.showPrintTab !== false && cfg.showPrintTab !== 'false',
    designStatusOnly: cfg.designStatusOnly === true || cfg.designStatusOnly === 'true',
    ordersUrl: typeof cfg.ordersUrl === 'string' && cfg.ordersUrl.trim().startsWith('/') ? cfg.ordersUrl.trim() : '/live/orders',
    shopUrl: typeof cfg.shopUrl === 'string' && cfg.shopUrl.trim().startsWith('/') ? cfg.shopUrl.trim() : '/live/shop',
    mode: 'ready', products: null,
  };

  container.classList.add('dass-panel');
  container.innerHTML = '';
  container.appendChild(el('div', 'dass-panel-label', (typeof cfg.title === 'string' && cfg.title) || 'Your brand kit'));

  const bar = el('div', 'dass-bar');
  const filters = el('div', 'dass-filters');
  filters.setAttribute('role', 'group');
  filters.setAttribute('aria-label', 'Show');
  FILTERS.forEach(f => {
    const b = button(f.label, 'dass-filter', () => { state.filter = f.key; state.stage = null; renderView(state); });
    b.dataset.key = f.key;
    filters.appendChild(b);
  });
  // Earlier runs are not offered to clients (only the newest run of a brand shows).
  bar.append(filters);
  // Ready designs = what the kit already holds; All products adds the catalogue to design from.
  if (state.showAllProducts) {
    const modes = el('div', 'dass-filters dass-modes');
    modes.setAttribute('role', 'group');
    modes.setAttribute('aria-label', 'Products');
    MODES.forEach(m => {
      const b = button(m.label, 'dass-filter', async () => {
        if (state.mode === m.key) return;
        state.mode = m.key;
        if (m.key === 'all' && !state.products) {
          b.disabled = true;
          await loadProducts(state);
          b.disabled = false;
        }
        renderView(state);
      });
      b.dataset.mode = m.key;
      modes.appendChild(b);
    });
    state.modes = modes;
    bar.append(modes);
  }
  container.appendChild(bar);
  if (state.designStatusOnly) {
    const links = el('p', 'dass-links');
    const a1 = el('a', 'dass-link', 'Track orders');
    a1.href = state.ordersUrl;
    const a2 = el('a', 'dass-link', 'Make something new');
    a2.href = state.shopUrl;
    links.append(a1, a2);
    container.appendChild(links);
  }

  const chips = el('div', 'dass-chips');
  chips.setAttribute('role', 'group');
  chips.setAttribute('aria-label', 'Stage');
  container.appendChild(chips);

  const error = el('div', 'dass-empty dass-error');
  error.hidden = true;
  const note = el('div', 'dass-note');
  note.hidden = true;
  const empty = el('div', 'dass-empty');
  renderLoading(empty);
  // Kept by reference: the error box also carries .dass-empty, so a query would find it first
  // and leave the loading placeholder on screen after the library loaded.
  state.emptyBox = empty;
  state.errorBox = error;
  const pendingBox = el('div', 'dass-pending');
  pendingBox.hidden = true;
  const altBox = el('section', 'dass-alternates');
  altBox.hidden = true;
  state.altBox = altBox;
  const productsBox = el('section', 'dass-products');
  productsBox.hidden = true;
  state.productsBox = productsBox;
  container.append(error, note, pendingBox, empty, el('div', 'dass-grid'), productsBox, altBox);
  // A switch made from the shelf reloads the page; offer Undo on the way back.
  if (!state.simulate) loadSwitch().then(m => m && m.showPendingUndo && m.showPendingUndo());

  await load(state, false);

  // Refresh when another widget finishes something that changes the library.
  if (ctx.bus) {
    REFRESH_TOPICS.forEach(topic => {
      const off = ctx.bus.on(topic, () => { if (container.isConnected) load(state, false); });
      state.cleanups.push(off);
    });
  }
  // A specialist agent's Live Dashboard view just approved a draft: pick up the new version.
  window.addEventListener('genesis:assets-updated', () => { if (container.isConnected) load(state, false); });
}
