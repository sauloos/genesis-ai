// The brand kit's identity items: Colours, Typography and Voice. Facts, not files: each is a
// tile in the kit grid and opens a drawer with the values a client copies or downloads.
// Data comes from the library's `identity` (ClientWorkItem.Identity), present only when one
// variant is on show.

const HEX = /^#[0-9a-f]{6}$/i;
const FONT = /^[A-Za-z0-9 ]{1,60}$/;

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

function section(root, heading) {
  const s = el('section', 'dass-section');
  s.appendChild(el('h3', 'dass-section-title', heading));
  root.appendChild(s);
  return s;
}

/** A small button that copies `text` and says so for a moment. */
function copyButton(text, label, cls) {
  const b = button(label || 'Copy', cls || 'dass-btn dass-btn-small', async () => {
    try {
      await navigator.clipboard.writeText(text);
      b.textContent = 'Copied';
    } catch (_) {
      b.textContent = 'Could not copy';
    }
    setTimeout(() => { if (b.isConnected) b.textContent = label || 'Copy'; }, 1600);
  });
  b.setAttribute('aria-label', `${label || 'Copy'}: ${text.length > 60 ? text.slice(0, 57) + '…' : text}`);
  return b;
}

// ── Fonts ─────────────────────────────────────────────────────────────────────────────────
// Brand fonts come from Google Fonts only, and only names that are plain words.
const loadedFonts = new Set();

const STYLE_WORDS = /\s+(regular|italic|variable|thin|extralight|extra light|light|book|medium|semibold|semi bold|bold|extrabold|extra bold|black|heavy|\d{3})$/i;

/**
 * The Google Fonts family in what a direction wrote: "Inter, sans-serif", "'Lora' Italic" and
 * "DM Sans (body)" give "Inter", "Lora" and "DM Sans". Null when nothing plain is left.
 */
export function familyName(name) {
  if (!name) return null;
  let n = String(name).split(/[,(/;]/)[0].replace(/["'`]/g, '').replace(/\s+/g, ' ').trim();
  for (let i = 0; i < 3 && STYLE_WORDS.test(n); i++) n = n.replace(STYLE_WORDS, '').trim();
  return FONT.test(n) ? n : null;
}

function useFont(name) {
  name = familyName(name);
  if (!name || loadedFonts.has(name)) return;
  loadedFonts.add(name);
  const link = document.createElement('link');
  link.rel = 'stylesheet';
  link.href = `https://fonts.googleapis.com/css2?family=${encodeURIComponent(name).replace(/%20/g, '+')}:wght@400;700&display=swap`;
  document.head.appendChild(link);
}

function fontStack(name) {
  name = familyName(name);
  return name ? `"${name}", system-ui, sans-serif` : '';
}

/** The family's Google Fonts page, or a search there when the name is not a plain family. */
export function fontLink(name) {
  const family = familyName(name);
  if (family) return `https://fonts.google.com/specimen/${encodeURIComponent(family).replace(/%20/g, '+')}`;
  return `https://fonts.google.com/?query=${encodeURIComponent(String(name || '').slice(0, 60))}`;
}

// ── Files made in the browser ─────────────────────────────────────────────────────────────

function saveBlob(blob, filename) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 2000);
}

const cssName = c => (c.name || c.role || 'colour').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'colour';

export function coloursCss(colours) {
  const seen = new Map();
  const lines = colours.map(c => {
    let n = cssName(c);
    const count = (seen.get(n) || 0) + 1;
    seen.set(n, count);
    if (count > 1) n = `${n}-${count}`;
    return `  --brand-${n}: ${c.hex};${c.name ? ` /* ${c.name.replace(/\*\//g, '')} */` : ''}`;
  });
  return `:root {\n${lines.join('\n')}\n}\n`;
}

/** Adobe Swatch Exchange (version 1.0): one RGB global colour per brand colour. */
export function coloursAse(colours) {
  const blocks = colours.map(c => {
    const name = (c.name || c.hex).slice(0, 60);
    const nameLen = name.length + 1;
    const len = 2 + nameLen * 2 + 4 + 12 + 2;
    const buf = new DataView(new ArrayBuffer(6 + len));
    let o = 0;
    buf.setUint16(o, 0x0001); o += 2;
    buf.setUint32(o, len); o += 4;
    buf.setUint16(o, nameLen); o += 2;
    for (let i = 0; i < name.length; i++) { buf.setUint16(o, name.charCodeAt(i)); o += 2; }
    buf.setUint16(o, 0); o += 2;
    'RGB '.split('').forEach(ch => { buf.setUint8(o, ch.charCodeAt(0)); o += 1; });
    [1, 3, 5].forEach(i => { buf.setFloat32(o, parseInt(c.hex.slice(i, i + 2), 16) / 255); o += 4; });
    buf.setUint16(o, 0);
    return buf.buffer;
  });
  const head = new DataView(new ArrayBuffer(12));
  'ASEF'.split('').forEach((ch, i) => head.setUint8(i, ch.charCodeAt(0)));
  head.setUint16(4, 1);
  head.setUint16(6, 0);
  head.setUint32(8, blocks.length);
  return new Blob([head.buffer, ...blocks], { type: 'application/octet-stream' });
}

export function voiceGuideText(brand, v) {
  const out = [`${brand ? brand + ' ' : ''}voice guide`, ''];
  if (v.tagline) out.push(`Tagline: ${v.tagline}`, '');
  if (v.elevatorPitch) out.push('Elevator pitch', v.elevatorPitch, '');
  if (v.mission) out.push('Mission', v.mission, '');
  if (v.principles.length) {
    out.push('How we sound');
    v.principles.forEach(p => {
      out.push(`- ${p.name}`);
      if (p.say) out.push(`  Say: ${p.say}`);
      if (p.not) out.push(`  Not: ${p.not}`);
    });
    out.push('');
  }
  if (v.values.length) {
    out.push('Values');
    v.values.forEach(x => out.push(`- ${x.name}${x.text ? `: ${x.text}` : ''}`));
    out.push('');
  }
  if (v.words.length) {
    out.push('Our words');
    v.words.forEach(x => out.push(`- ${x.name}${x.text ? `: ${x.text}` : ''}`));
    out.push('');
  }
  if (v.story) out.push('Brand story', v.story, '');
  return out.join('\n').trim() + '\n';
}

// ── Normalising what the server sent ─────────────────────────────────────────────────────

export function normalise(identity) {
  if (!identity) return null;
  const colours = (identity.colours || []).filter(c => c && HEX.test(c.hex || ''));
  const t = identity.typography;
  const typography = t && (t.headlineFont || t.bodyFont) ? t : null;
  const v = identity.voice;
  const voice = v ? {
    tagline: v.tagline || null, elevatorPitch: v.elevatorPitch || null, mission: v.mission || null,
    story: v.story || null, principles: v.principles || [], values: v.values || [], words: v.words || [],
  } : null;
  const hasVoice = voice && (voice.tagline || voice.elevatorPitch || voice.mission || voice.story
    || voice.principles.length || voice.values.length || voice.words.length);
  const logo = normaliseLogo(identity.logo);
  if (!colours.length && !typography && !hasVoice && !logo) return null;
  return { colours, typography, voice: hasVoice ? voice : null, logo };
}

/** The logo family with only the versions that have a file; null when none has. */
function normaliseLogo(l) {
  if (!l) return null;
  const versions = (l.versions || []).map(v => ({
    key: v.key, label: v.label || v.key, note: v.note || '',
    ways: (v.ways || []).filter(w => w && w.url),
  })).filter(v => v.ways.length);
  if (!versions.length) return null;
  const primary = versions.some(v => v.key === l.primary) ? l.primary : versions[0].key;
  return { primary, versions, downloadUrl: l.downloadUrl || null, clearSpace: l.clearSpace || '', minimumSize: l.minimumSize || '' };
}

/** True when the library carries a logo family to show. */
export function hasLogoFamily(identity) {
  return !!normaliseLogo(identity && identity.logo);
}

// ── Tiles ─────────────────────────────────────────────────────────────────────────────────

function tile(label, note, paint, open) {
  const card = el('button', 'dass-card dass-id-tile');
  card.type = 'button';
  card.setAttribute('aria-label', `${label}: ${note}`);
  const thumb = el('div', 'dass-thumb dass-id-thumb');
  paint(thumb);
  card.appendChild(thumb);
  const body = el('div', 'dass-card-body');
  body.appendChild(el('div', 'dass-card-label', label));
  const row = el('div', 'dass-card-row');
  row.appendChild(el('span', 'dass-pill dass-id-pill', note));
  body.appendChild(row);
  card.appendChild(body);
  card.addEventListener('click', open);
  return card;
}

/**
 * The identity tiles for the kit grid, in the order the brand book uses: colours, type, voice.
 * `opts.ask(prompt)` opens the Consultant on a question, or is null when there is none.
 */
export function identityTiles(identity, opts) {
  const id = normalise(identity);
  if (!id) return [];
  const tiles = [];
  if (id.colours.length) {
    tiles.push(tile('Colours', `${id.colours.length} colour${id.colours.length === 1 ? '' : 's'}`, thumb => {
      const strip = el('div', 'dass-id-swatches');
      id.colours.slice(0, 6).forEach(c => {
        const s = el('span', 'dass-id-swatch');
        s.style.background = c.hex;
        strip.appendChild(s);
      });
      thumb.appendChild(strip);
    }, () => openColours(id, opts)));
  }
  if (id.typography) {
    const t = id.typography;
    useFont(t.headlineFont);
    useFont(t.bodyFont);
    const note = [t.headlineFont, t.bodyFont].filter(Boolean).filter((x, i, a) => a.indexOf(x) === i).join(' + ');
    tiles.push(tile('Typography', note, thumb => {
      const box = el('div', 'dass-id-type');
      const big = el('span', 'dass-id-type-big', 'Aa');
      big.style.fontFamily = fontStack(t.headlineFont || t.bodyFont);
      box.appendChild(big);
      const small = el('span', 'dass-id-type-small', t.headlineFont || t.bodyFont);
      small.style.fontFamily = fontStack(t.bodyFont || t.headlineFont);
      box.appendChild(small);
      thumb.appendChild(box);
    }, () => openTypography(id, opts)));
  }
  if (id.voice) {
    const v = id.voice;
    const count = v.principles.length;
    tiles.push(tile('Voice', count ? `${count} principle${count === 1 ? '' : 's'}` : 'How you sound', thumb => {
      const q = el('blockquote', 'dass-id-quote', v.tagline || v.mission || v.elevatorPitch || (v.principles[0] && v.principles[0].name) || '');
      if (id.typography) q.style.fontFamily = fontStack(id.typography.headlineFont);
      thumb.appendChild(q);
    }, () => openVoice(id, opts)));
  }
  return tiles;
}

// ── Drawers ───────────────────────────────────────────────────────────────────────────────

function openPanel(opts, title, fill) {
  opts.panel.open({
    title,
    mount(body) {
      const root = el('div', 'dass-drawer dass-id-drawer');
      body.appendChild(root);
      fill(root);
    },
  });
}

function askRow(root, opts, prompt) {
  if (!opts.ask) return;
  const row = el('div', 'dass-actions');
  row.appendChild(button('Ask about this', 'dass-btn dass-btn-refine', () => {
    opts.panel.close();
    opts.ask(prompt);
  }));
  section(root, 'Questions?').appendChild(row);
}

function preview(opts, b, label) {
  if (!opts.simulate) return false;
  b.textContent = `${label} is off in preview`;
  return true;
}

function openColours(id, opts) {
  openPanel(opts, 'Colours', root => {
    const list = el('ul', 'dass-id-colours');
    id.colours.forEach(c => {
      const li = el('li', 'dass-id-colour');
      const chip = el('span', 'dass-id-chip');
      chip.style.background = c.hex;
      li.appendChild(chip);
      const info = el('div', 'dass-id-colour-info');
      const head = el('div', 'dass-id-colour-head');
      head.appendChild(el('strong', null, c.name || c.hex));
      if (c.role) head.appendChild(el('span', 'dass-pill', c.role));
      info.appendChild(head);
      if (c.usage) info.appendChild(el('p', 'dass-muted', c.usage));
      const values = el('dl', 'dass-id-values');
      [['HEX', c.hex], ['RGB', c.rgb], ['CMYK', c.cmyk], ['Pantone', c.pantone]].forEach(([k, val]) => {
        if (!val) return;
        const row = el('div', 'dass-id-value');
        row.appendChild(el('dt', null, k));
        const dd = el('dd');
        dd.appendChild(el('code', null, val));
        dd.appendChild(copyButton(val, 'Copy', 'dass-link dass-id-copy'));
        row.appendChild(dd);
        values.appendChild(row);
      });
      info.appendChild(values);
      li.appendChild(info);
      list.appendChild(li);
    });
    root.appendChild(list);
    root.appendChild(el('p', 'dass-muted',
      'Print values are close matches. Ask your printer for a proof before a large run.'));

    const sec = section(root, 'Downloads');
    const row = el('div', 'dass-actions');
    const slug = (opts.brand || 'brand').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'brand';
    const css = button('Download CSS', 'dass-btn', () => {
      if (preview(opts, css, 'Downloading')) return;
      saveBlob(new Blob([coloursCss(id.colours)], { type: 'text/css' }), `${slug}-colours.css`);
    });
    const ase = button('Download swatches (ASE)', 'dass-btn', () => {
      if (preview(opts, ase, 'Downloading')) return;
      saveBlob(coloursAse(id.colours), `${slug}-colours.ase`);
    });
    row.append(css, ase, copyButton(id.colours.map(c => `${c.name || c.role || 'Colour'} ${c.hex}`).join('\n'), 'Copy all', 'dass-btn'));
    sec.appendChild(row);
    sec.appendChild(el('p', 'dass-muted', 'ASE swatches open in Adobe Illustrator, Photoshop, InDesign and Affinity.'));
    askRow(root, opts, 'About my brand colours: ');
  });
}

// ── Logo family ───────────────────────────────────────────────────────────────────────────
// Every version of the logo (horizontal, stacked, symbol, wordmark, icon, the approved lockup)
// in the colour way picked at the top. The files are public PNGs under /api/assets; the ZIP
// of all of them is the engagement's own logo package, which checks owner and payment.

const WAYS = [['full', 'Full colour'], ['one', 'One colour'], ['reversed', 'Reversed (white)']];
const WIDE = new Set(['horizontal', 'lockup']);

function fileName(brand, version, way) {
  const b = (brand || 'logo').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'logo';
  return `${b}-${version.key}-${way.key === 'full' ? 'full-colour' : way.key === 'one' ? 'one-colour' : way.key}.png`;
}

/**
 * Opens the logo family drawer. `opts` as for identityTiles, plus `opts.details`: a function that
 * opens the logo item's own drawer (Use it on…, Made from this), or null, and `opts.makeWith(version,
 * colourWay)`: starts a product built around one version (My products on the page), or null.
 */
export function openLogoFamily(identity, opts) {
  const id = normalise(identity);
  const logo = id && id.logo;
  if (!logo) return false;
  const offered = WAYS.filter(([k]) => logo.versions.some(v => v.ways.some(w => w.key === k)));
  let way = 'full';

  openPanel(opts, 'Logo', root => {
    root.appendChild(el('p', 'dass-muted',
      'Your logo in every shape it comes in. Use the main one by default and the others where it does not fit.'));

    const chips = el('div', 'dass-chips dass-logo-ways');
    chips.setAttribute('role', 'group');
    chips.setAttribute('aria-label', 'Colour way');
    const grid = el('ul', 'dass-logo-grid');

    function paint() {
      chips.querySelectorAll('button').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.way === way)));
      grid.innerHTML = '';
      logo.versions.forEach(v => grid.appendChild(versionCard(v)));
    }

    function versionCard(v) {
      const shown = v.ways.find(w => w.key === way) || v.ways.find(w => w.key === 'full') || v.ways[0];
      const li = el('li', 'dass-logo-item');
      if (WIDE.has(v.key)) li.classList.add('dass-logo-wide');
      const pic = el('div', 'dass-logo-pic');
      if (shown.onDark) pic.classList.add('dass-logo-dark');
      const img = el('img');
      img.alt = `${v.label}, ${shown.label}`;
      img.loading = 'lazy';
      img.src = shown.url;
      pic.appendChild(img);
      li.appendChild(pic);
      const head = el('div', 'dass-id-colour-head');
      head.appendChild(el('strong', null, v.label));
      if (v.key === logo.primary) head.appendChild(el('span', 'dass-pill dass-logo-main', 'Main logo'));
      if (shown.key !== way && way !== 'full' && v.key !== 'icon') head.appendChild(el('span', 'dass-pill', shown.label));
      li.appendChild(head);
      if (v.note) li.appendChild(el('p', 'dass-muted', v.note));
      const row = el('div', 'dass-actions');
      const files = v.key === 'icon' ? v.ways : [shown];
      files.forEach(w => {
        const label = v.key === 'icon' ? `PNG ${w.label}` : 'Download PNG';
        const b = button(label, 'dass-btn dass-btn-small', () => {
          if (preview(opts, b, 'Downloading')) return;
          download(w.url, fileName(opts.brand, v, w));
        });
        b.setAttribute('aria-label', `Download ${v.label}, ${w.label}, PNG`);
        row.appendChild(b);
      });
      if (opts.makeWith) {
        // No explicit close: the catalogue's panel.open() takes the drawer over. Closing first runs
        // history.back(), whose late popstate would close the drawer that was just opened.
        const m = button('Make something with this', 'dass-btn dass-btn-small', () => opts.makeWith(v, shown.key));
        m.setAttribute('aria-label', `Make a product with the ${v.label} logo`);
        row.appendChild(m);
      }
      li.appendChild(row);
      return li;
    }

    if (offered.length > 1) {
      offered.forEach(([k, label]) => {
        const c = button(label, 'dass-chip', () => { way = k; paint(); });
        c.dataset.way = k;
        chips.appendChild(c);
      });
      root.appendChild(chips);
    }
    root.appendChild(grid);
    paint();

    if (logo.clearSpace || logo.minimumSize) {
      const sec = section(root, 'How to use it');
      const list = el('ul', 'dass-logo-rules');
      [logo.clearSpace, logo.minimumSize,
        offered.some(([k]) => k === 'reversed') ? 'Use the reversed logo on dark photos and colours, the full-colour one on light grounds.' : '']
        .filter(Boolean).forEach(t => list.appendChild(el('li', null, t)));
      sec.appendChild(list);
    }

    const sec = section(root, 'Downloads');
    const row = el('div', 'dass-actions');
    if (logo.downloadUrl) {
      const all = button('Download all (ZIP)', 'dass-btn dass-btn-primary', () => {
        if (preview(opts, all, 'Downloading')) return;
        download(logo.downloadUrl, `${(opts.brand || 'logo').toLowerCase().replace(/[^a-z0-9]+/g, '-') || 'logo'}-logos.zip`);
      });
      row.appendChild(all);
    }
    if (opts.details) {
      row.appendChild(button('Use it on…', 'dass-btn', () => opts.details()));
    }
    if (row.children.length) sec.appendChild(row);
    sec.appendChild(el('p', 'dass-muted',
      'Transparent PNGs. For signs and vehicles, ask a designer to redraw the logo in vector.'));
    askRow(root, opts, 'About my logo: ');
  });
  return true;
}

function download(url, filename) {
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  a.remove();
}

function openTypography(id, opts) {
  const t = id.typography;
  openPanel(opts, 'Typography', root => {
    [['Headlines', t.headlineFont, 'Big ideas, said plainly'], ['Body text', t.bodyFont,
      'Everyday words people read without noticing the type: emails, labels, captions and long pages.']]
      .forEach(([role, name, sample]) => {
        if (!name) return;
        const box = el('div', 'dass-id-font');
        const head = el('div', 'dass-id-colour-head');
        head.appendChild(el('span', 'dass-section-title', role));
        head.appendChild(el('strong', null, name));
        box.appendChild(head);
        const s = el('p', role === 'Headlines' ? 'dass-id-font-big' : 'dass-id-font-body', sample);
        s.style.fontFamily = fontStack(name);
        box.appendChild(s);
        const row = el('div', 'dass-actions');
        row.appendChild(copyButton(name, 'Copy name', 'dass-btn dass-btn-small'));
        const a = el('a', 'dass-btn dass-btn-small', 'Get the font');
        a.href = fontLink(name);
        a.target = '_blank';
        a.rel = 'noopener';
        a.setAttribute('aria-label', `Get ${familyName(name) || name} from Google Fonts`);
        row.appendChild(a);
        box.appendChild(row);
        root.appendChild(box);
      });
    if (t.notes) section(root, 'Why this pairing').appendChild(el('p', 'dass-muted', t.notes));
    askRow(root, opts, 'About my brand fonts: ');
  });
}

function openVoice(id, opts) {
  const v = id.voice;
  openPanel(opts, 'Voice', root => {
    const lines = [['Tagline', v.tagline], ['Elevator pitch', v.elevatorPitch], ['Mission', v.mission]];
    lines.forEach(([label, text]) => {
      if (!text) return;
      const sec = section(root, label);
      const p = el('p', label === 'Tagline' ? 'dass-id-tagline' : 'dass-id-text', text);
      if (label === 'Tagline' && id.typography) p.style.fontFamily = fontStack(id.typography.headlineFont);
      sec.appendChild(p);
      const row = el('div', 'dass-actions');
      row.appendChild(copyButton(text, 'Copy', 'dass-btn dass-btn-small'));
      sec.appendChild(row);
    });
    if (v.principles.length) {
      const sec = section(root, 'How you sound');
      const list = el('ul', 'dass-id-principles');
      v.principles.forEach(p => {
        const li = el('li', 'dass-id-principle');
        li.appendChild(el('strong', null, p.name));
        if (p.say) {
          const say = el('p', 'dass-id-say');
          say.appendChild(el('span', 'dass-id-tag dass-id-tag-say', 'Say'));
          say.append(p.say);
          li.appendChild(say);
        }
        if (p.not) {
          const not = el('p', 'dass-id-not');
          not.appendChild(el('span', 'dass-id-tag dass-id-tag-not', 'Not'));
          not.append(p.not);
          li.appendChild(not);
        }
        list.appendChild(li);
      });
      sec.appendChild(list);
    }
    [['Values', v.values], ['Your words', v.words]].forEach(([label, items]) => {
      if (!items.length) return;
      const sec = section(root, label);
      const dl = el('dl', 'dass-id-terms');
      items.forEach(x => {
        dl.appendChild(el('dt', null, x.name));
        if (x.text) dl.appendChild(el('dd', 'dass-muted', x.text));
      });
      sec.appendChild(dl);
    });
    if (v.story) {
      const sec = section(root, 'Brand story');
      const d = el('details', 'dass-id-story');
      d.appendChild(el('summary', null, 'Read the story'));
      v.story.split(/\n{2,}/).forEach(par => d.appendChild(el('p', 'dass-id-text', par)));
      sec.appendChild(d);
    }
    const sec = section(root, 'Share it');
    const row = el('div', 'dass-actions');
    row.appendChild(copyButton(voiceGuideText(opts.brand, v), 'Copy voice guide', 'dass-btn dass-btn-primary'));
    sec.appendChild(row);
    sec.appendChild(el('p', 'dass-muted', 'Paste it into a brief for a writer, an agency or another AI tool.'));
    askRow(root, opts, 'About my brand voice: ');
  });
}
