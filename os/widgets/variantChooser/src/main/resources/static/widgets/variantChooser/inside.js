/**
 * Look inside (variantChooser view): one variant's brand, readable on the page. Purpose, logo,
 * colours with roles, a type specimen, voice with "We say / We never say" and the brand in use.
 * Everything comes from the generic ClientWorkItem.Variant (decision, preview, identity, assets),
 * so this file knows nothing about a tenant. A variant that is not unlocked shows a Preview tag and
 * a watermark and never a download link.
 */
import { el, text, fontOf, isHex, drawApplication, logoSources } from './parts.js';

const SECTIONS = [
  ['purpose', 'Purpose'], ['logo', 'Logo'], ['colours', 'Colours'],
  ['type', 'Type'], ['voice', 'Voice'], ['use', 'In use'],
];

function section(id, title, body) {
  const s = el('section', 'vc-in-sec');
  s.id = id;
  s.append(el('h2', 'vc-in-h', title), body);
  return s;
}

function card(...children) {
  const c = el('div', 'vc-in-card');
  c.append(...children);
  return c;
}

function purposeBody(v, d, pv) {
  const mission = text(pv && pv.purpose) || text(d.mission);
  const body = el('div', 'vc-in-card vc-in-purpose');
  if (mission) {
    const q = el('blockquote', 'vc-in-mission', mission);
    const font = fontOf(d);
    if (font) q.style.fontFamily = `"${font}", Georgia, serif`;
    body.appendChild(q);
  }
  const facts = el('div', 'vc-in-facts');
  const add = (label, value) => {
    if (!value) return;
    const f = el('div', 'vc-in-fact');
    f.append(el('span', 'vc-in-fact-label', label), el('span', 'vc-in-fact-text', value));
    facts.appendChild(f);
  };
  add('The bet', text(d.bet));
  add('The risk', text(d.risk));
  add('Keeps', (d.keeps || []).map(text).filter(Boolean).join(', '));
  if (facts.children.length) body.appendChild(facts);
  return body;
}

function logoBody(v, d, previewMode) {
  const wrap = el('div');
  const src = logoSources(v);
  const palette = (d.palette || []).filter(isHex);
  if (src && (src.light || src.svg)) {
    const tiles = el('div', 'vc-in-logos');
    const make = (cls, ground, ways) => {
      const t = el('div', 'vc-in-logo ' + cls);
      if (ground) t.style.background = ground;
      const url = ways;
      if (src.svg && !url) {
        const holder = el('span', 'vc-in-logo-svg');
        holder.innerHTML = src.svg; // server-generated SVG markup from the Logo agent
        t.appendChild(holder);
      } else {
        const img = el('img');
        img.src = url;
        img.alt = '';
        img.loading = 'lazy';
        t.appendChild(img);
      }
      return t;
    };
    tiles.append(
      make('', palette[4] || palette[palette.length - 1] || '', src.light),
      make('', palette[0] || '', src.dark || src.light),
      make('vc-in-logo-sm', '', src.light));
    wrap.appendChild(tiles);
    wrap.appendChild(el('p', 'vc-in-help', 'On light, on dark, and at favicon size.'
      + (previewMode ? ' You get SVG, PNG and PDF files with a package.' : '')));
  } else {
    // Before a package the logo file is not served; the watermarked cover shows it in place.
    const names = ((v.preview && v.preview.logoVersions) || []).map(l => text(l.label)).filter(Boolean);
    if (d.previewUrl) {
      const img = el('img', 'vc-in-cover-logo');
      img.src = d.previewUrl;
      img.alt = `${d.label || v.key} cover with the logo`;
      img.loading = 'lazy';
      wrap.appendChild(img);
    }
    wrap.appendChild(el('p', 'vc-in-help', names.length
      ? `The logo is on the cover. You get it in ${names.length} versions (${names.join(', ')}) as SVG, PNG and PDF with a package.`
      : 'The logo is on the cover. You get it as SVG, PNG and PDF files with a package.'));
  }
  return wrap;
}

function coloursBody(v, d) {
  const roles = ((v.preview && v.preview.colourRoles) || []).filter(c => isHex(c.hex));
  const list = roles.length ? roles
    : (d.palette || []).filter(isHex).map(hex => ({ hex, name: '', role: '' }));
  const box = el('div', 'vc-in-card vc-in-swatches');
  list.forEach(c => {
    const row = el('div', 'vc-in-swatch');
    const dot = el('i');
    dot.style.background = c.hex;
    const label = el('div', 'vc-in-swatch-text');
    label.append(el('b', '', text(c.name) || c.hex), el('span', '', text(c.role)));
    row.append(dot, label, el('code', '', c.hex));
    box.appendChild(row);
  });
  return box;
}

function typeBody(v, d) {
  const head = fontOf(d);
  const body = v.identity && v.identity.typography && text(v.identity.typography.bodyFont);
  const c = el('div', 'vc-in-card vc-in-type');
  const aa = el('span', 'vc-in-aa', 'Aa');
  const tag = el('span', 'vc-in-type-tag', text(d.tagline) || 'The quick brown fox');
  if (head) { aa.style.fontFamily = `"${head}", Georgia, serif`; tag.style.fontFamily = aa.style.fontFamily; }
  c.append(aa, tag, el('span', 'vc-in-help', head
    ? `${head} for headings${body ? `, ${body} for text` : ''}. Free Google Fonts, so there is no licence to pay.`
    : 'Your typefaces come with the brand book.'));
  return c;
}

function voiceBody(v) {
  const pv = v.preview || {};
  const say = (pv.voiceSay || []).map(text).filter(Boolean);
  const never = (pv.voiceNever || []).map(text).filter(Boolean);
  const grid = el('div', 'vc-in-say');
  const col = (title, cls, lines) => {
    const c = el('div', 'vc-in-card');
    c.append(el('b', cls, title));
    lines.forEach(l => c.appendChild(el('span', '', l)));
    return c;
  };
  if (say.length) grid.appendChild(col('We say', 'vc-in-yes', say));
  if (never.length) grid.appendChild(col('We never say', 'vc-in-no', never));
  return grid;
}

function useBody(v, d, isPhone) {
  const apps = ((v.preview && v.preview.applications) || []);
  const list = (apps.length ? apps : [
    { kind: 'card', label: 'Business card' }, { kind: 'banner', label: 'Social banner' },
    { kind: 'signature', label: 'Email signature' }]).slice(0, isPhone ? 2 : 3);
  const grid = el('div', 'vc-in-uses');
  list.forEach(a => {
    const tile = el('div', 'vc-in-use');
    const art = el('div', 'vc-in-use-art');
    if (a.imageUrl) {
      const img = el('img');
      img.src = a.imageUrl;
      img.alt = text(a.label);
      img.loading = 'lazy';
      art.appendChild(img);
    } else {
      art.appendChild(drawApplication(a.kind, d, v));
    }
    tile.append(art, el('b', '', text(a.label) || a.kind));
    grid.appendChild(tile);
  });
  return grid;
}

/**
 * @param host      element to fill
 * @param o.variants the choosable variants (tabs)
 * @param o.index   which one is shown
 * @param o.preview (variant) => bool: show the Preview tag and watermark
 * @param o.on      { back, compare, choose(variant), pick(index) }
 */
export function renderInside(host, o) {
  const v = o.variants[o.index];
  const d = v.decision || {};
  const name = d.label || v.key;
  const previewMode = o.preview(v);
  host.replaceChildren();
  const root = el('div', 'vc-inside');

  const back = el('button', 'vc-link', '‹ Back to the directions');
  back.type = 'button';
  back.onclick = o.on.back;
  root.appendChild(back);

  if (o.variants.length > 1) {
    const tabs = el('div', 'vc-segctl');
    tabs.setAttribute('role', 'tablist');
    tabs.setAttribute('aria-label', 'Direction');
    o.variants.forEach((x, i) => {
      const t = el('button', 'vc-segctl-btn', (x.decision && x.decision.label) || x.key);
      t.type = 'button';
      t.setAttribute('role', 'tab');
      t.setAttribute('aria-selected', String(i === o.index));
      t.onclick = () => o.on.pick(i);
      tabs.appendChild(t);
    });
    root.appendChild(tabs);
  }

  const title = el('div', 'vc-in-title');
  title.append(el('h2', 'vc-in-name', `${o.title ? o.title + ', ' : ''}${name}`),
    el('p', 'vc-in-lede', [text(d.descriptor), previewMode ? 'This is a preview of the brand book you would get.' : '']
      .filter(Boolean).join('. ')));
  root.appendChild(title);

  if (previewMode) {
    const banner = el('div', 'vc-banner');
    banner.append(el('span', 'vc-pill', 'Preview'),
      el('span', '', 'Files and the full brand book are yours once you choose a package.'));
    root.appendChild(banner);
  }

  if (d.previewUrl) {
    const cover = el('div', 'vc-in-cover' + (previewMode ? ' vc-watermark' : ''));
    // The first look draws the cover from the brand book, which takes a few seconds: say so, never a blank box.
    const wait = el('p', 'vc-in-cover-wait', 'Drawing the cover…');
    wait.setAttribute('role', 'status');
    const img = el('img');
    img.alt = `${name} cover`;
    img.hidden = true;
    img.onload = () => { img.hidden = false; wait.remove(); };
    img.onerror = () => { wait.textContent = 'The cover could not be drawn just now. Everything below is the full direction.'; };
    img.src = d.previewUrl;
    cover.append(wait, img);
    root.appendChild(cover);
  }

  // The brand book's pages: a few shown, the rest held back until the direction is the client's.
  if (o.on.pages) {
    const row = el('div', 'vc-in-pages');
    const btn = el('button', 'vc-btn', previewMode ? 'See a few pages of the book' : 'See the pages');
    btn.type = 'button';
    const note = el('p', 'vc-in-pages-note');
    note.setAttribute('role', 'status');
    btn.onclick = async () => {
      btn.disabled = true;
      note.textContent = '';
      const opened = await o.on.pages(v);
      btn.disabled = false;
      if (!opened) note.textContent = 'The pages could not be opened just now. Try again in a moment.';
    };
    row.append(btn, note);
    root.appendChild(row);
    const coverEl = root.querySelector('.vc-in-cover');
    if (coverEl) {
      coverEl.classList.add('vc-in-cover-open');
      coverEl.setAttribute('role', 'button');
      coverEl.tabIndex = 0;
      coverEl.setAttribute('aria-label', `See the pages of ${name}`);
      coverEl.onclick = () => btn.click();
      coverEl.onkeydown = (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); btn.click(); } };
    }
  }

  const nav = el('nav', 'vc-in-nav');
  nav.setAttribute('aria-label', 'Sections');
  const chips = el('div', 'vc-chips');
  const prefix = `vc-${Math.random().toString(36).slice(2, 7)}`;
  SECTIONS.forEach(([key, label], i) => {
    const c = el('button', 'vc-chip', label);
    c.type = 'button';
    c.setAttribute('aria-pressed', String(i === 0));
    c.onclick = () => {
      chips.querySelectorAll('.vc-chip').forEach(x => x.setAttribute('aria-pressed', String(x === c)));
      const target = root.querySelector('#' + prefix + '-' + key);
      if (target) {
        const calm = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
        target.scrollIntoView({ behavior: calm ? 'auto' : 'smooth', block: 'start' });
      }
    };
    chips.appendChild(c);
  });
  nav.appendChild(chips);
  root.appendChild(nav);

  const sections = [
    ['purpose', purposeBody(v, d, v.preview)],
    ['logo', logoBody(v, d, previewMode)],
    ['colours', coloursBody(v, d)],
    ['type', typeBody(v, d)],
    ['voice', voiceBody(v)],
    ['use', useBody(v, d, o.isPhone())],
  ];
  sections.forEach(([key, body]) => {
    if (key === 'voice' && !body.children.length) return;
    const label = SECTIONS.find(s => s[0] === key)[1];
    const heading = key === 'voice' && text(d.personality) ? `Voice: ${text(d.personality).toLowerCase()}` : label;
    root.appendChild(section(`${prefix}-${key}`, heading, body));
  });
  if (previewMode) {
    root.appendChild(el('p', 'vc-in-help', 'Files and the full brand book are yours once you choose a package.'));
  }

  const foot = el('div', 'vc-in-foot');
  if (o.compare) {
    const cmp = el('button', 'vc-btn vc-btn-quiet', 'Compare all three');
    cmp.type = 'button';
    cmp.onclick = o.on.compare;
    foot.appendChild(cmp);
  }
  const choose = el('button', 'vc-btn vc-btn-primary', v.chosen ? `${name} is your pick` : `Choose ${name}`);
  choose.type = 'button';
  choose.disabled = !!v.chosen;
  choose.onclick = () => o.on.choose(v);
  foot.appendChild(choose);
  root.appendChild(foot);

  host.appendChild(root);
}
