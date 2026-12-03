// Brand snapshot: the client's logo, tagline, colours and fonts at a glance, each value with a
// copy button. config.compact turns it into one row (name, colour swatches, a link to the Brand kit
// at config.kitUrl) for pages such as Home that only need a glance. Reads GET /api/client/brand-snapshot (this module's own controller).
import { getJson } from '../client-data.js';
import { renderLoading, renderEmpty, renderError } from '../states.js';

const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const SAMPLE = {
  name: 'Your brand',
  tagline: 'Your tagline appears here',
  headingFont: 'Georgia',
  bodyFont: 'Arial',
  logoUrl: null,
  palette: [
    { name: 'Primary', role: 'primary', hex: '#2d3a4f' },
    { name: 'Secondary', role: 'secondary', hex: '#7a8aa3' },
    { name: 'Accent', role: 'accent', hex: '#d9843b' },
    { name: 'Neutral', role: 'neutral', hex: '#ece7df' },
  ],
};

const HEX = /^#[0-9a-fA-F]{6}$/;
const FONT = /^[A-Za-z0-9 \-]{1,60}$/;

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch (_) {
    return false;
  }
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const showFonts = cfg.showFonts !== false && cfg.showFonts !== 'false';
  const showCopy = cfg.showCopy !== false && cfg.showCopy !== 'false';
  const compact = cfg.compact === true || cfg.compact === 'true';
  const kitUrl = typeof cfg.kitUrl === 'string' && cfg.kitUrl.trim().startsWith('/') ? cfg.kitUrl.trim() : '';
  const heading = (typeof cfg.heading === 'string' && cfg.heading.trim()) || 'Your brand';

  container.classList.add('bsnap-panel');
  if (compact) container.classList.add('bsnap-compact');
  container.innerHTML = '';
  const head = el('div', 'bsnap-head');
  head.appendChild(el('h2', 'bsnap-heading', heading));
  // "Change direction" shows only when a chooser on this page can switch (bus probe + its ready event).
  const change = el('button', 'bsnap-change', 'Change direction');
  change.type = 'button';
  change.hidden = true;
  change.addEventListener('click', () => { if (ctx.bus) ctx.bus.emit('direction.choose', { handled: false }); });
  head.appendChild(change);
  container.appendChild(head);
  // First-visit welcome: only when configured on and the page was opened with ?welcome=1.
  // In simulate mode (admin preview) it shows whenever it is configured on, so it can be checked.
  const welcomeOn = cfg.welcome === true || cfg.welcome === 'true';
  let welcomeParam = false;
  try { welcomeParam = new URLSearchParams(window.location.search).get('welcome') === '1'; } catch (_) { /* no URL */ }
  if (welcomeOn && (welcomeParam || ctx.simulate)) {
    const w = el('p', 'bsnap-welcome', 'Welcome. Your brand is yours now, and everything is here when you need it.');
    w.setAttribute('role', 'status');
    container.appendChild(w);
  }
  if (ctx.bus) {
    const probe = { available: false };
    ctx.bus.emit('variants.available', probe);
    if (probe.available) change.hidden = false;
    ctx.bus.on('variants.ready', (p) => { change.hidden = !(p && p.switchable); });
  }

  const live = el('div', 'bsnap-live');
  live.setAttribute('role', 'status');
  live.setAttribute('aria-live', 'polite');
  const body = el('div', 'bsnap-body');
  container.append(body, live);

  let clearTimer = null;
  function announce(msg) {
    live.textContent = msg;
    clearTimeout(clearTimer);
    clearTimer = setTimeout(() => { live.textContent = ''; }, 2500);
  }

  function copyButton(value, what) {
    if (!showCopy) return null;
    const b = el('button', 'bsnap-copy', 'Copy');
    b.type = 'button';
    b.setAttribute('aria-label', `Copy ${what}`);
    b.addEventListener('click', async () => {
      if (ctx.simulate) { announce('Copying is off in preview'); return; }
      const ok = await copyText(value);
      b.textContent = ok ? 'Copied' : 'Copy failed';
      announce(ok ? `Copied ${what}` : `Could not copy ${what}`);
      setTimeout(() => { b.textContent = 'Copy'; }, 1800);
    });
    return b;
  }

  function row(label, value, what, extra) {
    const r = el('div', 'bsnap-row');
    const text = el('div', 'bsnap-row-text');
    text.appendChild(el('span', 'bsnap-label', label));
    text.appendChild(extra || el('span', 'bsnap-value', value));
    r.appendChild(text);
    const c = copyButton(value, what);
    if (c) r.appendChild(c);
    return r;
  }

  function renderCompact(brand) {
    const r = el('div', 'bsnap-compact-row');
    r.appendChild(el('span', 'bsnap-compact-name', brand.name || ''));
    const palette = (brand.palette || []).filter(s => s && HEX.test(s.hex || '')).slice(0, 6);
    if (palette.length) {
      const list = el('ul', 'bsnap-compact-swatches');
      list.setAttribute('aria-label', 'Brand colours');
      palette.forEach(s => {
        const li = el('li', 'bsnap-compact-chip');
        li.style.background = s.hex; // client data, not widget CSS
        li.title = `${s.name || s.role || 'Colour'} ${s.hex.toUpperCase()}`;
        list.appendChild(li);
      });
      r.appendChild(list);
    }
    if (kitUrl) {
      const a = el('a', 'bsnap-compact-link', 'Brand kit');
      a.href = kitUrl;
      r.appendChild(a);
    }
    body.appendChild(r);
  }

  function render(brand) {
    body.innerHTML = '';
    if (!brand || (!brand.name && !brand.tagline && !(brand.palette || []).length)) {
      renderEmpty(body, "Your brand appears here once it's delivered.");
      return;
    }

    if (compact) { renderCompact(brand); return; }
    const top = el('div', 'bsnap-top');
    const logo = el('div', 'bsnap-logo');
    if (brand.logoUrl) {
      logo.setAttribute('role', 'img');
      logo.setAttribute('aria-label', `${brand.name || 'Your'} logo`);
      if (!ctx.simulate) {
        fetch(brand.logoUrl, { headers: HEADERS })
          .then(r => (r.ok ? r.blob() : null))
          .then(blob => {
            if (!blob || !logo.isConnected) return;
            const img = document.createElement('img');
            img.alt = '';
            img.src = URL.createObjectURL(blob);
            logo.appendChild(img);
          })
          .catch(() => { /* no logo image: the box stays empty */ });
      }
    } else {
      logo.classList.add('bsnap-logo-none');
      logo.appendChild(el('span', 'bsnap-logo-name', brand.name || ''));
    }
    top.appendChild(logo);
    const words = el('div', 'bsnap-words');
    if (brand.name) words.appendChild(el('div', 'bsnap-name', brand.name));
    if (brand.tagline) words.appendChild(row('Tagline', brand.tagline, 'tagline', el('span', 'bsnap-tagline', brand.tagline)));
    top.appendChild(words);
    body.appendChild(top);

    const palette = (brand.palette || []).filter(s => s && HEX.test(s.hex || ''));
    if (palette.length) {
      body.appendChild(el('h3', 'bsnap-sub', 'Colours'));
      const list = el('ul', 'bsnap-swatches');
      palette.forEach(s => {
        const li = el('li', 'bsnap-swatch');
        const chip = el('span', 'bsnap-chip');
        chip.style.background = s.hex; // client data, not widget CSS
        chip.setAttribute('aria-hidden', 'true');
        li.appendChild(chip);
        const info = el('span', 'bsnap-swatch-info');
        info.appendChild(el('span', 'bsnap-swatch-name', s.name || s.role || 'Colour'));
        info.appendChild(el('span', 'bsnap-swatch-hex', s.hex.toUpperCase()));
        li.appendChild(info);
        const c = copyButton(s.hex.toUpperCase(), `${s.name || 'colour'} ${s.hex.toUpperCase()}`);
        if (c) li.appendChild(c);
        list.appendChild(li);
      });
      body.appendChild(list);
    }

    if (showFonts) {
      const fonts = [['Headings', brand.headingFont], ['Body text', brand.bodyFont]]
        .filter(([, f]) => typeof f === 'string' && f.trim());
      if (fonts.length) {
        body.appendChild(el('h3', 'bsnap-sub', 'Fonts'));
        fonts.forEach(([label, font]) => {
          const sample = el('span', 'bsnap-font-sample', 'The quick brown fox jumps over the lazy dog');
          if (FONT.test(font)) sample.style.fontFamily = `"${font}", sans-serif`;
          const extra = el('span', 'bsnap-font');
          extra.appendChild(el('span', 'bsnap-value', font));
          extra.appendChild(sample);
          body.appendChild(row(label, font, `${label.toLowerCase()} font`, extra));
        });
      }
    }
  }

  if (ctx.simulate) { render(SAMPLE); return; }

  async function load() {
    renderLoading(body);
    try {
      render(await getJson('/api/client/brand-snapshot'));
    } catch (err) {
      if (err.status === 401) { renderEmpty(body, 'Sign in to see your brand.'); return; }
      renderError(body, 'Could not load your brand right now.', load);
    }
  }
  await load();
}
