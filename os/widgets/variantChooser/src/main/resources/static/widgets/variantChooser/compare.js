/**
 * Compare view (variantChooser): the directions side by side, one topic per row. Wide screens show
 * every row; on a phone a chip row picks one topic and only that topic is shown. There is no
 * Consultant here: before a purchase nobody asks which direction fits.
 */
import { el, text, fontOf, isHex } from './parts.js';

const join = (list) => (Array.isArray(list) ? list : []).map(text).filter(Boolean).join(', ');

const TOPICS = [
  ['feel', 'Feels like', (v, d) => text(d.descriptor)],
  ['tagline', 'Tagline', (v, d) => (text(d.tagline) ? `“${text(d.tagline)}”` : '')],
  ['mission', 'Mission', (v, d) => text(d.mission) || text(v.preview && v.preview.purpose)],
  ['voice', 'Voice', (v, d) => text(d.personality) || join((v.preview && v.preview.voiceSay || []).slice(0, 2))],
  ['colours', 'Colours', null],
  ['type', 'Type', (v, d) => fontOf(d)],
  ['keeps', 'Keeps', (v, d) => join(d.keeps)],
  ['lets', 'Lets go of', (v, d) => join(d.letsGo)],
  ['bet', 'The bet', (v, d) => text(d.bet)],
  ['risk', 'The risk', (v, d) => text(d.risk)],
];

/**
 * @param o.variants choosable variants
 * @param o.on { back, choose(variant), look(index) }
 */
export function renderCompare(host, o) {
  host.replaceChildren();
  const root = el('div', 'vc-compare');
  const back = el('button', 'vc-link', '‹ Back to the directions');
  back.type = 'button';
  back.onclick = o.on.back;
  root.append(back, el('h2', 'vc-in-name', 'Side by side'));

  const chips = el('div', 'vc-chips vc-cmp-chips');
  const rows = [];
  const show = (key) => {
    rows.forEach(r => r.el.classList.toggle('vc-on', r.key === key));
    chips.querySelectorAll('.vc-chip').forEach(c => c.setAttribute('aria-pressed', String(c.dataset.topic === key)));
  };

  const grid = el('div', 'vc-cmp-grid');
  grid.style.setProperty('--vc-cols', String(o.variants.length));
  const head = el('div', 'vc-cmp-head');
  head.appendChild(el('span', 'vc-cmp-corner'));
  o.variants.forEach((v, i) => {
    const b = el('button', 'vc-cmp-name', (v.decision && v.decision.label) || v.key);
    b.type = 'button';
    b.setAttribute('aria-label', `Look inside ${b.textContent}`);
    b.onclick = () => o.on.look(i);
    head.appendChild(b);
  });
  grid.appendChild(head);

  TOPICS.forEach(([key, label, read], n) => {
    const cells = o.variants.map(v => {
      const d = v.decision || {};
      const cell = el('div', 'vc-cmp-cell');
      if (key === 'colours') {
        (d.palette || []).filter(isHex).slice(0, 5).forEach(h => {
          const s = el('span', 'vc-swatch');
          s.style.background = h;
          cell.appendChild(s);
        });
        return { cell, any: cell.children.length > 0 };
      }
      const value = read(v, d);
      cell.textContent = value;
      if (key === 'tagline' || key === 'type') {
        const font = fontOf(d);
        if (font) cell.style.fontFamily = `"${font}", Georgia, serif`;
      }
      return { cell, any: !!value };
    });
    if (!cells.some(c => c.any)) return;
    const row = el('div', 'vc-cmp-row' + (rows.length === 0 ? ' vc-on' : ''));
    row.dataset.topic = key;
    row.appendChild(el('span', 'vc-cmp-label', label));
    cells.forEach((c, i) => {
      c.cell.dataset.name = (o.variants[i].decision && o.variants[i].decision.label) || o.variants[i].key;
      row.appendChild(c.cell);
    });
    rows.push({ key, el: row });
    grid.appendChild(row);
    const chip = el('button', 'vc-chip', label);
    chip.type = 'button';
    chip.dataset.topic = key;
    chip.setAttribute('aria-pressed', String(rows.length === 1));
    chip.onclick = () => show(key);
    chips.appendChild(chip);
  });

  const foot = el('div', 'vc-cmp-foot');
  o.variants.forEach(v => {
    const name = (v.decision && v.decision.label) || v.key;
    const b = el('button', 'vc-btn vc-btn-primary', v.chosen ? `${name} is your pick` : `Choose ${name}`);
    b.type = 'button';
    b.disabled = !!v.chosen;
    b.onclick = () => o.on.choose(v);
    foot.appendChild(b);
  });
  root.append(chips, grid, foot);
  host.appendChild(root);
}
