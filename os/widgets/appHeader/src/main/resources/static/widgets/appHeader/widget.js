// App header: the client's mark and business name, plus an Ask button for the Consultant.
// Ask emits 'consultant.open' on the page bus ({ handled } is set true by any listener). If no
// listener handled it, the button goes to config.askUrl. With no askUrl the button shows only when a
// listener answers the 'consultant.available' probe ({ available } set true), so it never dead-ends.
import { getJson } from '../client-data.js';

const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

function readConfig(widget) {
  const c = widget && widget.config;
  if (typeof c === 'string') { try { return JSON.parse(c) || {}; } catch (_) { return {}; } }
  return c || {};
}

const truthy = (v, dflt) => (v === undefined || v === null || v === '' ? dflt : !(v === false || v === 'false'));

async function loadBrand() {
  try {
    return (await getJson('/api/client/brand')) || {};
  } catch (_) { return {}; }
}

async function logoSrc(url, ctx) {
  if (!url) return null;
  if (/^https?:\/\//i.test(url)) return url;
  try {
    const res = await fetch(url, { headers: HEADERS, credentials: ctx.simulate ? 'include' : 'same-origin' });
    return res.ok ? URL.createObjectURL(await res.blob()) : null;
  } catch (_) { return null; }
}

function setTitle(ctx, clientName) {
  if (!clientName) return;
  const current = document.title || '';
  const pageName = (ctx.page && ctx.page.name) || current.split(' · ')[0] || '';
  document.title = pageName && pageName !== clientName ? `${pageName} · ${clientName}` : clientName;
}

// ---- Command palette (Cmd/Ctrl+K) ----
const DEFAULT_PLACES = [
  { label: 'Home', href: '/live/home' },
  { label: 'Shop', href: '/live/shop' },
  { label: 'Orders', href: '/live/orders' },
  { label: 'Inbox', href: '/live/inbox' },
  { label: 'Your team', href: '/live/team' },
  { label: 'Settings', href: '/live/settings' },
];
const MAX_PER_GROUP = 8;
let paletteSeq = 0;

// Places come from the links appNav rendered on this page, else the default app pages.
function placesFromPage() {
  const seen = new Set();
  const out = [];
  document.querySelectorAll('.app-nav a.an-item').forEach((a) => {
    const label = (a.textContent || '').trim();
    const href = a.getAttribute('href');
    if (label && href && !seen.has(href)) { seen.add(href); out.push({ label, href }); }
  });
  return out.length ? out : DEFAULT_PLACES;
}

const listOf = (body) => (Array.isArray(body) ? body : body && Array.isArray(body.items) ? body.items : []);

async function optional(path) {
  try { return listOf(await getJson(path)); } catch (_) { return []; }
}

async function loadSources() {
  const [work, decisions] = await Promise.all([optional('/api/client/workspace'), optional('/api/client/decisions')]);
  return {
    places: placesFromPage().map(p => ({ title: p.label, href: p.href })),
    files: work.filter(i => i && i.title).map(i => ({ title: String(i.title), href: '/live/home' })),
    decisions: decisions.filter(d => d && d.title).map(d => ({
      title: String(d.title), hint: d.summary ? String(d.summary) : '', href: '/live/inbox',
    })),
  };
}

function rank(items, q) {
  if (!q) return items.slice(0, MAX_PER_GROUP);
  const scored = [];
  for (const it of items) {
    const t = it.title.toLowerCase();
    const i = t.indexOf(q);
    if (i < 0) continue;
    const word = i === 0 || /\s/.test(t[i - 1]);
    scored.push({ it, score: i === 0 ? 0 : word ? 1 : 2 });
  }
  scored.sort((a, b) => a.score - b.score);
  return scored.slice(0, MAX_PER_GROUP).map(s => s.it);
}

function mountPalette(container, ctx) {
  const uid = `ahp${++paletteSeq}`;
  const mac = /Mac|iPhone|iPad/i.test((navigator && (navigator.platform || navigator.userAgent)) || '');

  const trigger = el('button', 'ah-search');
  trigger.type = 'button';
  trigger.setAttribute('aria-label', 'Search');
  trigger.setAttribute('aria-haspopup', 'dialog');
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  svg.classList.add('ah-search-icon');
  svg.innerHTML = '<circle cx="11" cy="11" r="6.5"/><path d="M16 16l4.5 4.5"/>';
  const kbd = el('kbd', 'ah-kbd', mac ? '⌘K' : 'Ctrl K');
  trigger.append(svg, el('span', 'ah-search-label', 'Search'), kbd);
  container.appendChild(trigger);

  let sources = null;
  let loading = null;
  let state = null; // the open palette

  function close() {
    if (!state) return;
    const { overlay, returnTo } = state;
    state = null;
    overlay.remove();
    if (returnTo && returnTo.isConnected) returnTo.focus();
  }

  function go(row) {
    close();
    if (row.run) { row.run(); return; }
    if (ctx.simulate) { try { console.log('[appHeader] palette navigation (simulate):', row.href); } catch (_) { /* ignore */ } return; }
    window.location.href = row.href;
  }

  // Commands other widgets on this page offer: bus 'palette.commands' { commands: [{ title, hint?, run }] }.
  function pageCommands() {
    if (!ctx.bus) return [];
    const ask = { commands: [] };
    ctx.bus.emit('palette.commands', ask);
    return ask.commands.filter(c => c && typeof c.title === 'string' && c.title && typeof c.run === 'function')
      .map(c => ({ title: c.title, hint: typeof c.hint === 'string' ? c.hint : '', run: c.run }));
  }

  function consultantAvailable() {
    if (!ctx.bus) return false;
    const probe = { available: false };
    ctx.bus.emit('consultant.available', probe);
    return !!probe.available;
  }

  function open() {
    if (state) { state.input.focus(); return; }
    const overlay = el('div', 'ahp-overlay');
    const dialog = el('div', 'ahp-dialog');
    dialog.setAttribute('role', 'dialog');
    dialog.setAttribute('aria-modal', 'true');
    dialog.setAttribute('aria-label', 'Search and commands');
    const input = el('input', 'ahp-input');
    input.type = 'text';
    input.placeholder = 'Search pages, files and decisions';
    input.autocomplete = 'off';
    input.spellcheck = false;
    input.setAttribute('role', 'combobox');
    input.setAttribute('aria-expanded', 'true');
    input.setAttribute('aria-autocomplete', 'list');
    input.setAttribute('aria-controls', `${uid}-list`);
    input.setAttribute('aria-label', 'Search');
    const list = el('div', 'ahp-list');
    list.id = `${uid}-list`;
    list.setAttribute('role', 'listbox');
    list.setAttribute('aria-label', 'Results');
    const status = el('div', 'ahp-status');
    status.setAttribute('role', 'status');
    dialog.append(input, list, status);
    overlay.appendChild(dialog);
    document.body.appendChild(overlay);

    state = { overlay, input, returnTo: document.activeElement instanceof HTMLElement ? document.activeElement : trigger };
    let rows = [];
    let active = -1;

    const setActive = (i) => {
      active = i;
      rows.forEach((r, n) => {
        r.node.classList.toggle('ahp-active', n === i);
        r.node.setAttribute('aria-selected', n === i ? 'true' : 'false');
      });
      if (i >= 0) {
        input.setAttribute('aria-activedescendant', rows[i].node.id);
        if (rows[i].node.scrollIntoView) rows[i].node.scrollIntoView({ block: 'nearest' });
      } else input.removeAttribute('aria-activedescendant');
    };

    function addRow(group, it) {
      const node = el('div', 'ahp-row');
      node.id = `${uid}-o${rows.length}`;
      node.setAttribute('role', 'option');
      node.setAttribute('aria-selected', 'false');
      node.appendChild(el('span', 'ahp-row-title', it.title));
      if (it.hint) node.appendChild(el('span', 'ahp-row-hint', it.hint));
      const row = { node, it };
      node.addEventListener('mousemove', () => { const n = rows.indexOf(row); if (n !== active) setActive(n); });
      node.addEventListener('click', () => go(it));
      rows.push(row);
      group.appendChild(node);
    }

    const render = () => {
      const q = input.value.trim().toLowerCase();
      list.textContent = '';
      rows = [];
      if (!sources) { status.textContent = 'Loading…'; setActive(-1); return; }
      const groups = [
        ['Actions', rank(pageCommands(), q)],
        ['Places', rank(sources.places, q)],
        ['Files', rank(sources.files, q)],
        ['Decisions', rank(sources.decisions, q)],
      ];
      groups.forEach(([heading, items], gi) => {
        if (!items.length) return;
        const g = el('div', 'ahp-group');
        g.setAttribute('role', 'group');
        const h = el('div', 'ahp-heading', heading);
        h.id = `${uid}-h${gi}`;
        g.setAttribute('aria-labelledby', h.id);
        g.appendChild(h);
        for (const it of items) addRow(g, it);
        list.appendChild(g);
      });
      if (q && consultantAvailable()) {
        const g = el('div', 'ahp-group');
        g.setAttribute('role', 'group');
        g.setAttribute('aria-label', 'Consultant');
        const prompt = input.value.trim();
        addRow(g, {
          title: `Ask the Consultant: ${prompt}`,
          run: () => { if (ctx.bus) ctx.bus.emit('consultant.open', { handled: false, prompt }); },
        });
        list.appendChild(g);
      }
      status.textContent = rows.length ? '' : 'No matches.';
      setActive(rows.length ? 0 : -1);
    };

    overlay.addEventListener('mousedown', (e) => { if (e.target === overlay) close(); });
    input.addEventListener('input', render);
    overlay.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(); return; }
      if (e.key === 'Tab') { e.preventDefault(); input.focus(); return; } // single focus stop: the combobox
      if (e.key === 'ArrowDown' && rows.length) { e.preventDefault(); setActive((active + 1) % rows.length); }
      else if (e.key === 'ArrowUp' && rows.length) { e.preventDefault(); setActive((active - 1 + rows.length) % rows.length); }
      else if (e.key === 'Enter' && active >= 0) { e.preventDefault(); go(rows[active].it); }
    });

    render();
    input.focus();
    if (!sources) {
      if (!loading) loading = loadSources();
      loading.then((s) => { sources = s; if (state && state.input === input) render(); });
    }
  }

  trigger.addEventListener('click', open);

  // Capture phase on window so Cmd/Ctrl+K here wins over any widget's own document-level
  // shortcut (consultantDock can be configured with the same key). Only Cmd/Ctrl+K itself is
  // bound, so it works while typing elsewhere and nothing else is intercepted.
  const onKey = (e) => {
    if (!container.isConnected) { window.removeEventListener('keydown', onKey, true); close(); return; }
    if (!(e.ctrlKey || e.metaKey) || e.altKey || e.shiftKey || String(e.key).toLowerCase() !== 'k') return;
    e.preventDefault();
    e.stopPropagation();
    if (state) close(); else open();
  };
  window.addEventListener('keydown', onKey, true);
}

// ---- Brand switcher: the name becomes a menu of the client's brands plus "start a new one" ----
let switchSeq = 0;

async function loadSpaces(ctx) {
  if (ctx.simulate) {
    return [
      { id: 'sim-1', name: 'Your business', detail: null, active: true },
      { id: 'sim-2', name: 'Second brand', detail: 'Being created', active: false },
    ];
  }
  try {
    const body = await getJson('/api/client/workspace/spaces');
    return Array.isArray(body) ? body.filter(s => s && s.id && s.name) : [];
  } catch (_) { return []; }
}

function mountSwitcher(home, name, spaces, cfg, ctx) {
  const uid = `ahs${++switchSeq}`;
  const newUrl = typeof cfg.newSpaceUrl === 'string' ? cfg.newSpaceUrl.trim() : '/live/get-started';
  const newLabel = (typeof cfg.newSpaceLabel === 'string' && cfg.newSpaceLabel.trim()) || 'Start a new brand';
  const safeNew = /^\/(?!\/)[^\s\\]*$/.test(newUrl) ? newUrl : '';
  if (spaces.length < 2 && !safeNew) return;

  const button = el('button', 'ah-switch');
  button.type = 'button';
  button.setAttribute('aria-haspopup', 'menu');
  button.setAttribute('aria-expanded', 'false');
  button.setAttribute('aria-controls', `${uid}-menu`);
  name.replaceWith(button);
  button.appendChild(name);
  const chevron = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  chevron.setAttribute('viewBox', '0 0 24 24');
  chevron.setAttribute('aria-hidden', 'true');
  chevron.classList.add('ah-chevron');
  chevron.innerHTML = '<path d="M6 9l6 6 6-6"/>';
  button.appendChild(chevron);
  button.setAttribute('aria-label', `${name.textContent}. ${spaces.length > 1 ? 'Switch brand' : newLabel}`);

  const menu = el('div', 'ah-menu');
  menu.id = `${uid}-menu`;
  menu.setAttribute('role', 'menu');
  menu.hidden = true;
  const status = el('div', 'ah-menu-status');
  status.setAttribute('role', 'status');
  const items = [];

  async function choose(space) {
    if (space.active) { close(true); return; }
    if (ctx.simulate) { status.textContent = `Would switch to ${space.name} (preview).`; return; }
    status.textContent = `Switching to ${space.name}…`;
    try {
      const res = await fetch('/api/client/workspace/spaces/active', {
        method: 'PUT', headers: HEADERS, credentials: 'same-origin', body: JSON.stringify({ id: space.id }),
      });
      if (!res.ok) throw new Error(String(res.status));
      window.location.reload();
    } catch (_) {
      status.textContent = 'We could not switch brands. Try again.';
    }
  }

  if (spaces.length > 1) {
    const heading = el('div', 'ah-menu-heading', 'Your brands');
    heading.id = `${uid}-h`;
    const group = el('div', 'ah-menu-group');
    group.setAttribute('role', 'group');
    group.setAttribute('aria-labelledby', heading.id);
    group.appendChild(heading);
    for (const space of spaces) {
      const item = el('button', 'ah-menu-item');
      item.type = 'button';
      item.setAttribute('role', 'menuitemradio');
      item.setAttribute('aria-checked', space.active ? 'true' : 'false');
      item.tabIndex = -1;
      item.appendChild(el('span', 'ah-menu-name', space.name));
      if (space.detail) item.appendChild(el('span', 'ah-menu-detail', space.detail));
      item.addEventListener('click', () => choose(space));
      group.appendChild(item);
      items.push(item);
    }
    menu.appendChild(group);
  }
  if (safeNew) {
    const add = el('a', 'ah-menu-item ah-menu-new', newLabel);
    // ?fresh=1: a new brand always starts a new questionnaire, never the one left part-answered.
    const fresh = new URL(safeNew, window.location.origin);
    fresh.searchParams.set('fresh', '1');
    add.href = fresh.pathname + fresh.search;
    add.setAttribute('role', 'menuitem');
    add.tabIndex = -1;
    if (ctx.simulate) add.addEventListener('click', (e) => { e.preventDefault(); status.textContent = `Would open ${safeNew} (preview).`; });
    menu.appendChild(add);
    items.push(add);
  }
  menu.appendChild(status);
  home.classList.add('ah-brand-switch');
  home.appendChild(menu);

  const focusItem = (i) => { if (items.length) items[(i + items.length) % items.length].focus(); };
  const isOpen = () => !menu.hidden;
  function open(focusIndex = 0) {
    menu.hidden = false;
    button.setAttribute('aria-expanded', 'true');
    const current = items.findIndex(n => n.getAttribute('aria-checked') === 'true');
    focusItem(focusIndex === 0 && current >= 0 ? current : focusIndex);
    document.addEventListener('mousedown', outside, true);
  }
  function close(returnFocus) {
    if (!isOpen()) return;
    menu.hidden = true;
    status.textContent = '';
    button.setAttribute('aria-expanded', 'false');
    document.removeEventListener('mousedown', outside, true);
    if (returnFocus) button.focus();
  }
  function outside(e) { if (!home.contains(e.target)) close(false); }

  button.addEventListener('click', () => (isOpen() ? close(true) : open(0)));
  button.addEventListener('keydown', (e) => {
    if (e.key === 'ArrowDown') { e.preventDefault(); open(0); }
    else if (e.key === 'ArrowUp') { e.preventDefault(); open(items.length - 1); }
  });
  menu.addEventListener('keydown', (e) => {
    const i = items.indexOf(document.activeElement);
    if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(true); }
    else if (e.key === 'ArrowDown') { e.preventDefault(); focusItem(i + 1); }
    else if (e.key === 'ArrowUp') { e.preventDefault(); focusItem(i - 1); }
    else if (e.key === 'Home') { e.preventDefault(); focusItem(0); }
    else if (e.key === 'End') { e.preventDefault(); focusItem(items.length - 1); }
    else if (e.key === 'Tab') close(false);
  });
}

export async function mount(container, widget, ctx = {}) {
  container.classList.add('app-header');
  const cfg = readConfig(widget);
  const showAsk = truthy(cfg.showAsk, true);
  const showPalette = truthy(cfg.commandPalette, true);
  const askUrl = typeof cfg.askUrl === 'string' ? cfg.askUrl.trim() : '';
  const fallbackName = (typeof cfg.fallbackName === 'string' && cfg.fallbackName.trim()) || 'Genesis';

  const home = el('div', 'ah-brand');
  const mark = el('span', 'ah-mark');
  mark.hidden = true;
  const img = el('img', 'ah-logo');
  img.alt = '';
  mark.appendChild(img);
  const name = el('span', 'ah-name', ctx.simulate ? 'Your business' : '');
  home.append(mark, name);
  container.appendChild(home);

  let ask = null;
  if (showAsk) {
    ask = el('button', 'ah-ask', 'Ask');
    ask.type = 'button';
    ask.setAttribute('aria-label', 'Ask your creative director');
    ask.addEventListener('click', () => {
      const payload = { handled: false };
      if (ctx.bus) ctx.bus.emit('consultant.open', payload);
      if (!payload.handled && askUrl) window.location.href = askUrl;
    });
    let available = !!askUrl;
    if (!available && ctx.bus) {
      const probe = { available: false };
      ctx.bus.emit('consultant.available', probe);
      available = probe.available;
    }
    ask.hidden = !available;
    container.appendChild(ask);
    // A chat widget that finishes its availability check after this probe announces itself here.
    if (ctx.bus) ctx.bus.on('consultant.ready', (p) => { if (p && p.available) ask.hidden = false; });
  }

  if (showPalette) mountPalette(container, ctx);
  const showSwitcher = truthy(cfg.switcher, true);

  if (ctx.simulate) {
    setTitle(ctx, 'Your business');
    if (showSwitcher) mountSwitcher(home, name, await loadSpaces(ctx), cfg, ctx);
    return;
  }

  const [brand, spaces] = await Promise.all([loadBrand(), showSwitcher ? loadSpaces(ctx) : Promise.resolve([])]);
  const active = spaces.find(s => s.active);
  // A brand still being created has no brand kit yet; its working name comes from the switcher list.
  const shown = (brand && brand.name) || (active && spaces.length > 1 ? active.name : '') || fallbackName;
  name.textContent = shown;
  setTitle(ctx, shown);
  // The host can change pages without reloading (this header stays mounted): name the new page.
  if (ctx.bus) ctx.bus.on('host.page', () => setTitle(ctx, shown));
  if (showSwitcher && spaces.length && container.isConnected) mountSwitcher(home, name, spaces, cfg, ctx);
  const src = await logoSrc(brand && brand.logoUrl, ctx);
  if (src && container.isConnected) {
    img.src = src;
    mark.hidden = false;
  }
}
