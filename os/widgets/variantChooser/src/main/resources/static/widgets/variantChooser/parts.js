/** Small shared helpers for the variant chooser views (cards, look inside, compare). */

export function el(tag, className, content) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (content !== undefined) node.textContent = content;
  return node;
}

export const text = v => (typeof v === 'string' ? v.trim() : '');
export const isHex = h => /^#[0-9a-fA-F]{6}$/.test(h || '');

// A heading font comes from model output, so only plain family names are accepted.
export function fontOf(d) {
  const name = text(d && d.headlineFont);
  return /^[A-Za-z0-9 ]{2,40}$/.test(name) ? name : '';
}

export function loadFonts(names) {
  const unique = [...new Set(names.filter(Boolean))];
  if (!unique.length) return;
  const href = 'https://fonts.googleapis.com/css2?'
    + unique.map(n => 'family=' + encodeURIComponent(n).replace(/%20/g, '+')).join('&') + '&display=swap';
  if ([...document.head.querySelectorAll('link[rel=stylesheet]')].some(l => l.href === href)) return;
  const link = document.createElement('link');
  link.rel = 'stylesheet';
  link.href = href;
  document.head.appendChild(link);
}

export const reducedMotion = () => !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);

/** Black or white text for a hex background (WCAG relative luminance). Returns a hex, used inline for client art. */
export function onColour(hex) {
  if (!isHex(hex)) return '#ffffff';
  const [r, g, b] = [1, 3, 5].map(i => {
    const c = parseInt(hex.slice(i, i + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.4 ? '#111111' : '#ffffff';
}

/**
 * Logo files for a variant, only when the client owns them: owned logo versions first, then the logo
 * asset. A locked variant returns null, so nothing downloadable or full-size is ever linked.
 */
export function logoSources(v) {
  if (!v || v.locked) return null;
  const versions = (v.preview && v.preview.logoVersions) || [];
  const first = versions.find(l => l.fullUrl);
  if (first) return { light: first.fullUrl, dark: first.reversedUrl || null, svg: null };
  const asset = (v.assets || []).find(a => a.kind === 'image');
  if (asset && asset.previewUrl) return { light: asset.previewUrl, dark: null, svg: null };
  if (asset && asset.inlineSvg) return { light: null, dark: null, svg: asset.inlineSvg };
  return null;
}

/** A drawn stand-in for a brand application (card, banner, signature) from the direction's own palette. */
export function drawApplication(kind, d, v) {
  const palette = ((d && d.palette) || []).filter(isHex);
  const bg = palette[0] || '#222222';
  const accent = palette[3] || palette[1] || bg;
  const paper = palette[4] || '#ffffff';
  const font = fontOf(d);
  const family = font ? `"${font}", Georgia, serif` : '';
  const name = text(d && d.label) || (v && v.key) || '';
  const tag = text(d && d.tagline);
  const art = el('div', 'vc-app vc-app-' + kind);
  if (kind === 'signature') {
    art.style.background = paper;
    art.style.color = onColour(paper);
    const bar = el('i', 'vc-app-bar');
    bar.style.background = accent;
    const lines = el('div', 'vc-app-lines');
    const who = el('b', '', name);
    if (family) who.style.fontFamily = family;
    lines.append(who, el('span', '', tag || 'hello@yourbrand.com'));
    art.append(bar, lines);
    return art;
  }
  art.style.background = kind === 'card' ? paper : bg;
  art.style.color = onColour(kind === 'card' ? paper : bg);
  const mark = el('b', 'vc-app-mark', name);
  if (family) mark.style.fontFamily = family;
  const sub = el('span', 'vc-app-sub', tag);
  const stripe = el('i', 'vc-app-stripe');
  stripe.style.background = accent;
  art.append(mark, sub, stripe);
  return art;
}
