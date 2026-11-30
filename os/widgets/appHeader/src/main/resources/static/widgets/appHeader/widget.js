// App header: the client's mark and business name, plus an Ask button for the Consultant.
// Ask emits 'consultant.open' on the page bus ({ handled } is set true by any listener). If no
// listener handled it, the button goes to config.askUrl. With no askUrl the button shows only when a
// listener answers the 'consultant.available' probe ({ available } set true), so it never dead-ends.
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

async function loadBrand(ctx) {
  try {
    const res = await fetch('/api/client/brand', { headers: HEADERS, credentials: ctx.simulate ? 'include' : 'same-origin' });
    return res.ok ? await res.json() : {};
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

export async function mount(container, widget, ctx = {}) {
  container.classList.add('app-header');
  const cfg = readConfig(widget);
  const showAsk = truthy(cfg.showAsk, true);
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

  if (ctx.simulate) { setTitle(ctx, 'Your business'); return; }

  const brand = await loadBrand(ctx);
  const shown = (brand && brand.name) || fallbackName;
  name.textContent = shown;
  setTitle(ctx, shown);
  const src = await logoSrc(brand && brand.logoUrl, ctx);
  if (src && container.isConnected) {
    img.src = src;
    mark.hidden = false;
  }
}
