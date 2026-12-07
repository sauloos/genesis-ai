// App navigation: real links; the current one is marked. Side list on desktop, bottom tab bar on
// phones (the host's APP_SHELL nav slot moves; the CSS here adapts to the viewport width).
import { getJson, bindBus } from '../client-data.js';

const DEFAULT_ITEMS = [
  { label: 'Home', href: '/live/home', icon: 'home' },
  { label: 'Shop', href: '/live/shop', icon: 'bag' },
  { label: 'Orders', href: '/live/orders', icon: 'box' },
  { label: 'Inbox', href: '/live/inbox', icon: 'inbox', badge: 'decisions' },
  { label: 'Your team', href: '/live/team', icon: 'team' },
  { label: 'Settings', href: '/live/settings', icon: 'gear' },
];

const ICONS = {
  home: '<path d="M3 11l9-7 9 7"/><path d="M5 10v10h14V10"/>',
  files: '<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4"/>',
  inbox: '<path d="M3 13l3-8h12l3 8"/><path d="M3 13v6h18v-6h-5l-1 2h-6l-1-2z"/>',
  team: '<circle cx="9" cy="8" r="3.5"/><path d="M2.5 20c0-3.6 2.9-6 6.5-6s6.5 2.4 6.5 6"/><circle cx="17.5" cy="9" r="2.5"/><path d="M17 14c2.6 0 4.5 1.8 4.5 4.5"/>',
  gear: '<circle cx="12" cy="12" r="3"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1L7 17M17 7l2.1-2.1"/>',
  bag: '<path d="M5 8h14l-1 12H6z"/><path d="M9 8V6a3 3 0 0 1 6 0v2"/>',
  box: '<path d="M3.5 7.5 12 3l8.5 4.5v9L12 21l-8.5-4.5z"/><path d="M3.5 7.5 12 12l8.5-4.5M12 12v9"/>',
  more: '<circle cx="5" cy="12" r="1.6"/><circle cx="12" cy="12" r="1.6"/><circle cx="19" cy="12" r="1.6"/>',
  spark: '<path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9z"/><path d="M19 17l.8 2.2L22 20l-2.2.8L19 23l-.8-2.2L16 20l2.2-.8z"/>',
};

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  svg.classList.add('an-icon');
  svg.innerHTML = ICONS[name] || ICONS.spark;
  return svg;
}

function parseItems(config) {
  let raw = config && config.items;
  if (typeof raw === 'string') {
    if (!raw.trim()) return DEFAULT_ITEMS;
    try { raw = JSON.parse(raw); } catch (_) { return DEFAULT_ITEMS; }
  }
  if (!Array.isArray(raw) || !raw.length) return DEFAULT_ITEMS;
  return raw.filter(i => i && i.label && i.href).slice(0, 8);
}

function isCurrent(href) {
  try {
    const path = new URL(href, window.location.origin).pathname.replace(/\/+$/, '') || '/';
    const here = window.location.pathname.replace(/\/+$/, '') || '/';
    return path === here;
  } catch (_) { return false; }
}

async function fetchCount() {
  for (const path of ['/api/client/decisions/count', '/api/client/standing/inbox/count']) {
    try {
      const body = await getJson(path);
      return Number((body && (body.pending ?? body.count)) ?? 0) || 0;
    } catch (err) {
      if (err.notAvailable) continue;
      return 0;
    }
  }
  return 0;
}

export function mount(container, widget, ctx = {}) {
  container.classList.add('app-nav');
  const cfg = typeof widget.config === 'string' ? (() => { try { return JSON.parse(widget.config); } catch (_) { return {}; } })() : (widget.config || {});
  const items = parseItems(cfg);

  const nav = el('nav', 'an-list');
  nav.setAttribute('aria-label', 'Main');
  const badges = [];

  // Phones show four tabs plus More. Items with a badge (Inbox) stay on the bar so a waiting count is
  // never hidden; the rest fill in config order. Desktop shows every item.
  const PHONE_TABS = 4;
  const phone = new Set(items.filter(i => i.badge).slice(0, PHONE_TABS));
  for (const i of items) { if (phone.size >= PHONE_TABS) break; phone.add(i); }
  const overflow = items.length > PHONE_TABS + 1 ? items.filter(i => !phone.has(i)) : [];

  for (const item of items) {
    const a = el('a', 'an-item' + (overflow.includes(item) ? ' an-overflow' : ''));
    a.href = item.href;
    if (isCurrent(item.href)) a.setAttribute('aria-current', 'page');
    const iconWrap = el('span', 'an-icon-wrap');
    iconWrap.appendChild(icon(item.icon));
    const label = el('span', 'an-label', item.label);
    a.append(iconWrap, label);
    if (item.badge) {
      const b = el('span', 'an-badge');
      b.hidden = true;
      iconWrap.appendChild(b);
      badges.push({ key: item.badge, node: b, link: a, label: item.label });
    }
    nav.appendChild(a);
  }
  container.appendChild(nav);

  if (overflow.length) {
    const more = el('button', 'an-item an-more');
    more.type = 'button';
    more.setAttribute('aria-expanded', 'false');
    const sheetId = `an-more-${Math.random().toString(36).slice(2, 8)}`;
    more.setAttribute('aria-controls', sheetId);
    const iconWrap = el('span', 'an-icon-wrap');
    iconWrap.appendChild(icon('more'));
    more.append(iconWrap, el('span', 'an-label', 'More'));
    if (overflow.some(i => isCurrent(i.href))) more.setAttribute('aria-current', 'page');
    const sheet = el('div', 'an-sheet');
    sheet.id = sheetId;
    sheet.hidden = true;
    for (const item of overflow) {
      const a = el('a', 'an-sheet-item');
      a.href = item.href;
      if (isCurrent(item.href)) a.setAttribute('aria-current', 'page');
      a.append(icon(item.icon), el('span', null, item.label));
      sheet.appendChild(a);
    }
    const setOpen = open => { sheet.hidden = !open; more.setAttribute('aria-expanded', String(open)); };
    more.addEventListener('click', e => { e.stopPropagation(); setOpen(sheet.hidden); });
    document.addEventListener('click', e => { if (!sheet.hidden && !sheet.contains(e.target)) setOpen(false); });
    document.addEventListener('keydown', e => { if (e.key === 'Escape' && !sheet.hidden) { setOpen(false); more.focus(); } });
    nav.appendChild(more);
    container.appendChild(sheet);
  }

  // The host can change pages without reloading (the nav stays mounted): mark the new current item.
  function markCurrent() {
    container.querySelectorAll('a.an-item, a.an-sheet-item').forEach(a => {
      if (isCurrent(a.getAttribute('href'))) a.setAttribute('aria-current', 'page');
      else a.removeAttribute('aria-current');
    });
    const more = container.querySelector('.an-more');
    if (more) {
      if (overflow.some(i => isCurrent(i.href))) more.setAttribute('aria-current', 'page');
      else more.removeAttribute('aria-current');
      more.setAttribute('aria-expanded', 'false');
      const sheet = container.querySelector('.an-sheet');
      if (sheet) sheet.hidden = true;
    }
  }

  async function refresh() {
    if (!badges.length) return;
    let n = 0;
    if (ctx.simulate) n = 3;
    else n = await fetchCount();
    for (const b of badges) {
      b.node.hidden = n <= 0;
      b.node.textContent = n > 99 ? '99+' : String(n);
      b.link.setAttribute('aria-label', n > 0 ? `${b.label}, ${n} waiting` : b.label);
    }
  }

  refresh();
  bindBus(ctx.bus);
  if (ctx.bus) ctx.bus.on('decisions.changed', refresh);
  if (ctx.bus) ctx.bus.on('host.page', () => { markCurrent(); refresh(); });
  if (!ctx.simulate && badges.length) {
    const timer = setInterval(() => {
      if (!container.isConnected) { clearInterval(timer); return; }
      if (!document.hidden) refresh();
    }, 60000);
  }
}
