// Brand kit: the client's whole library in one place. Deliverables, stored designs and print
// resources arrive merged from GET /api/client/library (os/fulfilment). Cards open an asset
// drawer through ctx.panel; "Use it on…" mounts the template gallery (dashboardCatalog) in the
// drawer, and a picked template opens resourceStudio if that module exists.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const STAGES = ['Design', 'Draft', 'Ready to order', 'Ordered', 'In production', 'Shipped', 'Delivered'];
const FILTERS = [
  { key: 'all', label: 'All' },
  { key: 'designs', label: 'Designs' },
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
  thumb.classList.toggle('dass-thumb-art', isImage);
  thumb.innerHTML = isImage ? IMG_ICON : DOC_ICON;
  if (entry.inlineSvg) {
    thumb.innerHTML = entry.inlineSvg;
  } else if (entry.previewUrl && !simulate) {
    fetchBlobUrl(entry.previewUrl).then(url => {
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

function sampleLibrary() {
  const base = {
    source: 'asset', kind: 'asset', previewUrl: null, inlineSvg: null, formats: [], derivedFrom: null, children: [],
    fromPrice: null, templateId: null, ready: true, locked: false, workItemId: null, direction: null, versions: [], chosen: false,
  };
  const f = (key, mime) => ({ key, mime, url: '#' });
  const usd = amount => ({ amount, currency: 'USD' });
  const e = (o) => Object.assign({}, base, o);
  const entries = [
    e({ id: 's-book', source: 'deliverable', label: 'Brand book', kind: 'pdf', stage: 'Design', group: 'design', inlineSvg: sampleSvg('book'), formats: [f('pdf', 'application/pdf')], chosen: true, versions: [2, 1], workItemId: 'w', direction: 'EVOLVED' }),
    e({ id: 's-logo', source: 'deliverable', label: 'Logo package', kind: 'image', stage: 'Design', group: 'design', inlineSvg: sampleSvg('logo'), formats: [f('zip', 'application/zip')], children: ['s-card', 's-tee', 's-mug'], chosen: true, workItemId: 'w', direction: 'EVOLVED' }),
    e({ id: 's-card', label: 'Business card', kind: 'business-card', stage: 'Design', group: 'print', inlineSvg: sampleSvg('card'), derivedFrom: 's-logo', formats: [f('pdf', 'application/pdf'), f('png', 'image/png')], fromPrice: usd(14), templateId: 't-card' }),
    e({ id: 's-letter', label: 'Letterhead', kind: 'letterhead', stage: 'Draft', group: 'print', inlineSvg: sampleSvg('sheet'), derivedFrom: 's-logo', ready: false, templateId: 't-letter' }),
    e({ id: 's-tee', source: 'resource', label: 'Logo tee', kind: 'apparel-front', stage: 'Ready to order', group: 'print', inlineSvg: sampleSvg('shirt'), derivedFrom: 's-logo', fromPrice: usd(18), templateId: 't-tee' }),
    e({ id: 's-mug', source: 'resource', label: 'Logo mug', kind: 'mug-wrap', stage: 'In production', group: 'print', inlineSvg: sampleSvg('mug'), derivedFrom: 's-logo', templateId: 't-mug' }),
    e({ id: 's-flyer', source: 'resource', label: 'Launch flyer', kind: 'flyer', stage: 'Ordered', group: 'print', inlineSvg: sampleSvg('sheet'), templateId: 't-flyer' }),
    e({ id: 's-banner', source: 'resource', label: 'Roll-up banner', kind: 'rollup-banner', stage: 'Shipped', group: 'print', inlineSvg: sampleSvg('banner'), templateId: 't-banner' }),
    e({ id: 's-card2', source: 'resource', label: 'Business card (500)', kind: 'business-card', stage: 'Delivered', group: 'print', inlineSvg: sampleSvg('card'), templateId: 't-card' }),
  ];
  return { entries, hiddenCount: 0, showAll: false, inProgress: false, statusNote: null };
}

// ── The asset drawer ────────────────────────────────────────────────────────────────────

function openDrawer(state, entry) {
  const { ctx, simulate } = state;
  const trail = [];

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
      current.formats.forEach(fmt => {
        const label = `Download ${String(fmt.key).replace(/^print-/, 'print ').toUpperCase()}`;
        const b = button(label, 'dass-btn', () => {
          if (simulate) { b.textContent = 'Downloads are off in preview'; return; }
          const ext = String(fmt.key).replace(/^print-/, '');
          startDownload(fmt.url, `${slug(current.label)}.${/^[a-z0-9]{2,5}$/.test(ext) ? ext : 'bin'}`);
        });
        row.appendChild(b);
      });
      sec.appendChild(row);
    }

    // Versions of a deliverable direction
    if (current.versions && current.versions.length && current.workItemId) {
      root.appendChild(versionsBlock(state, current));
    }

    // Use it on…
    const canUse = !current.locked && current.ready && current.source !== 'resource';
    if (canUse) root.appendChild(useItOn(state, current, body));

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
  }

  ctx.panel.open({
    title: entry.label,
    mount(body) {
      render(body, entry);
      return () => { state.drawerCleanups.splice(0).forEach(off => { try { off(); } catch (_) { /* gone */ } }); };
    },
  });
}

function section(root, heading) {
  const s = el('section', 'dass-section');
  s.appendChild(el('h3', 'dass-section-title', heading));
  root.appendChild(s);
  return s;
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
      const viewer = await import('/widgets/documentPreview/viewer.js');
      await viewer.openDocumentPreview({ workItemId: entry.workItemId, variantKey: entry.direction });
    } catch (_) {
      note.textContent = 'The preview is not available right now.';
    } finally { look.disabled = false; }
  });
  actions.appendChild(look);
  if (state.upgradeUrl) {
    const unlock = el('a', 'dass-btn dass-btn-primary', `Unlock ${entry.label.replace(/ direction$/, '')}`);
    unlock.href = `${state.upgradeUrl}${state.upgradeUrl.includes('?') ? '&' : '?'}item=${encodeURIComponent(entry.workItemId)}&direction=${encodeURIComponent(entry.direction)}`;
    actions.appendChild(unlock);
  }
  box.appendChild(actions);
  return box;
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
    if (state.simulate) { out.appendChild(el('p', 'dass-muted', 'Earlier versions are read-only; downloads are for the current version.')); return; }
    select.disabled = true;
    try {
      const res = await fetch(`/api/client/workspace/${encodeURIComponent(entry.workItemId)}/variants/${encodeURIComponent(entry.direction)}/versions/${select.value}`, { headers: HEADERS });
      if (!res.ok) throw new Error(String(res.status));
      const snap = await res.json();
      out.appendChild(el('p', 'dass-muted', `Viewing version ${select.value}. Read-only; downloads are for the current version.`));
      const list = el('ul', 'dass-kids');
      (snap.assets || []).forEach(a => {
        const li = el('li', 'dass-kid dass-kid-static');
        li.appendChild(el('span', 'dass-kid-label', a.label));
        list.appendChild(li);
      });
      out.appendChild(list);
    } catch (_) {
      out.appendChild(el('p', 'dass-muted', 'Could not load that version.'));
    } finally { select.disabled = false; }
  });
  sec.append(select, out);
  return sec;
}

function useItOn(state, entry) {
  const sec = el('section', 'dass-section');
  sec.appendChild(el('h3', 'dass-section-title', 'Use it on…'));
  const host = el('div', 'dass-use-host');
  const open = button('Choose a template', 'dass-btn dass-btn-primary', async () => {
    open.hidden = true;
    host.innerHTML = '';
    const gallery = el('div', 'dass-gallery');
    const studio = el('div', 'dass-studio');
    host.append(gallery, studio);
    let off = null;
    // The gallery tells us which template was picked; this widget opens the studio for it.
    if (state.ctx.bus) {
      off = state.ctx.bus.on('template.picked', p => {
        if (!p || p.assetId !== entry.id) return;
        launchStudio(state, studio, { assetId: entry.id, templateId: p.templateId });
      });
      state.drawerCleanups.push(off);
    }
    try {
      await state.ctx.mountWidget('dashboardCatalog', gallery, { assetId: entry.id, launch: 'event', title: '' });
    } catch (err) {
      gallery.innerHTML = '';
      gallery.appendChild(el('p', 'dass-muted', 'The template gallery is not available right now.'));
    }
  });
  sec.append(open, host);
  return sec;
}

/** Mounts resourceStudio in `into`, or says it is coming soon when that module is not shipped. */
async function launchStudio(state, into, config) {
  into.innerHTML = '';
  into.appendChild(el('p', 'dass-muted', 'Opening the studio…'));
  const stage = el('div', 'dass-studio-body');
  try {
    if (!state.ctx.mountWidget) throw new Error('no mountWidget');
    into.innerHTML = '';
    into.appendChild(stage);
    await state.ctx.mountWidget('resourceStudio', stage, config);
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
  card.setAttribute('aria-label', `${entry.label}, ${entry.stage}${entry.locked ? ', locked' : ''}`);
  const thumb = el('div', 'dass-thumb');
  paintPreview(thumb, entry, state.simulate);
  card.appendChild(thumb);
  const body = el('div', 'dass-card-body');
  body.appendChild(el('div', 'dass-card-label', entry.label));
  const row = el('div', 'dass-card-row');
  row.appendChild(el('span', 'dass-pill dass-stage-' + slug(entry.stage), entry.locked ? 'Locked' : entry.stage));
  if (state.showPrices && entry.fromPrice) row.appendChild(el('span', 'dass-price', `from ${money(entry.fromPrice)}`));
  body.appendChild(row);
  card.appendChild(body);
  card.addEventListener('click', () => openDrawer(state, entry));
  return card;
}

function visible(state) {
  return state.data.entries.filter(e => {
    if (state.filter === 'designs' && e.group !== 'design') return false;
    if (state.filter === 'print' && e.group !== 'print') return false;
    return true;
  });
}

function renderView(state) {
  const { root } = state;
  const scoped = visible(state);
  const counts = {};
  scoped.forEach(e => { counts[e.stage] = (counts[e.stage] || 0) + 1; });

  const chips = root.querySelector('.dass-chips');
  chips.innerHTML = '';
  const all = button(`All ${scoped.length}`, 'dass-chip', () => { state.stage = null; renderView(state); });
  all.setAttribute('aria-pressed', String(!state.stage));
  chips.appendChild(all);
  STAGES.filter(s => counts[s]).forEach(s => {
    const c = button(`${s} ${counts[s]}`, 'dass-chip', () => { state.stage = state.stage === s ? null : s; renderView(state); });
    c.setAttribute('aria-pressed', String(state.stage === s));
    chips.appendChild(c);
  });

  root.querySelectorAll('.dass-filter').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.key === state.filter)));

  const grid = root.querySelector('.dass-grid');
  grid.innerHTML = '';
  const shown = scoped.filter(e => !state.stage || e.stage === state.stage);
  shown.forEach(e => grid.appendChild(buildCard(state, e)));

  const note = root.querySelector('.dass-note');
  note.textContent = state.data.statusNote && !state.data.entries.length ? state.data.statusNote : '';
  note.hidden = !note.textContent;

  const empty = root.querySelector('.dass-empty');
  empty.hidden = shown.length > 0 || !!note.textContent;
  if (!state.data.entries.length) empty.textContent = 'No brand assets yet. Complete a brand journey to see your designs here.';
  else if (!shown.length) empty.textContent = 'Nothing here yet.';

  const earlier = root.querySelector('.dass-earlier');
  earlier.hidden = !(state.data.hiddenCount > 0 || state.data.showAll);
  earlier.textContent = state.data.showAll ? 'Hide earlier work' : `Show earlier work (${state.data.hiddenCount})`;
  earlier.setAttribute('aria-pressed', String(!!state.data.showAll));
}

async function load(state, fromPoll) {
  clearTimeout(state.pollTimer);
  if (!fromPoll) clearPreviewCache();
  if (state.simulate) {
    state.data = sampleLibrary();
    renderView(state);
    return;
  }
  try {
    const res = await fetch(`/api/client/library${state.showAll ? '?showAll=true' : ''}`, { headers: HEADERS });
    if (!res.ok) throw new Error(String(res.status));
    const data = await res.json();
    data.entries = data.entries || [];
    if (fromPoll && !data.inProgress) clearPreviewCache();
    state.data = data;
    state.root.querySelector('.dass-error').hidden = true;
    renderView(state);
    if (data.inProgress) {
      state.pollTimer = setTimeout(() => { if (state.root.isConnected) load(state, true); }, POLL_MS);
    }
  } catch (_) {
    const err = state.root.querySelector('.dass-error');
    err.hidden = false;
    err.textContent = 'Could not load your brand kit right now.';
    if (!state.data) state.data = { entries: [], hiddenCount: 0, showAll: false };
    renderView(state);
  }
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const defaultFilter = FILTERS.some(f => f.key === cfg.defaultFilter) ? cfg.defaultFilter : 'all';
  const state = {
    ctx, simulate: !!ctx.simulate, root: container, data: null, showAll: false,
    filter: defaultFilter, stage: null, cleanups: [], drawerCleanups: [], pollTimer: null,
    upgradeUrl: typeof cfg.upgradeUrl === 'string' ? cfg.upgradeUrl.trim() : '/live/upgrade',
    showPrices: cfg.showPrices !== false && cfg.showPrices !== 'false',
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
  const earlier = button('', 'dass-link dass-earlier', async () => {
    state.showAll = !state.showAll;
    if (state.simulate) { renderView(state); return; }
    await load(state, false);
  });
  earlier.hidden = true;
  bar.append(filters, earlier);
  container.appendChild(bar);

  const chips = el('div', 'dass-chips');
  chips.setAttribute('role', 'group');
  chips.setAttribute('aria-label', 'Stage');
  container.appendChild(chips);

  const error = el('div', 'dass-empty dass-error');
  error.hidden = true;
  const note = el('div', 'dass-note');
  note.hidden = true;
  const empty = el('div', 'dass-empty', 'Loading…');
  container.append(error, note, empty, el('div', 'dass-grid'));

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
