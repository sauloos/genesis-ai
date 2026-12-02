/**
 * Product Options widget — renders one configured Product as selectable option cards (tiers).
 * Selection only, no payment: the choice lands in the flow session's shared cart, which a
 * later payment widget charges. A required instance blocks the page until a tier is picked.
 */
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

import { chosenLabel } from '../journey-choice.js';

function formatMoney(cents, currency) {
  const amount = (cents || 0) / 100;
  const symbol = (currency || 'usd').toLowerCase() === 'usd' ? '$' : '';
  return symbol + amount.toLocaleString(undefined, { minimumFractionDigits: amount % 1 === 0 ? 0 : 2, maximumFractionDigits: 2 });
}

function parseFeatures(json) {
  if (!json) return [];
  try { return JSON.parse(json); } catch (e) { return []; }
}

function splitLines(text) {
  return (text || '').split(/\r?\n/).map(l => l.replace(/^[-*\u2022]\s*/, '').trim()).filter(Boolean);
}

const SAMPLE_OPTIONS = [
  { id: 'sample-1', name: 'Essential', description: 'Everything to get started', priceCents: 22900, currency: 'usd', grantKey: 'sample.1', active: true,
    featuresJson: JSON.stringify(['One brand direction', 'Brand book PDF', 'Logo files']) },
  { id: 'sample-2', name: 'Professional', description: 'More choice for your brand', priceCents: 34900, currency: 'usd', grantKey: 'sample.2', active: true,
    featuresJson: JSON.stringify(['Three brand directions', 'Brand book PDF', 'Logo files', 'Social templates']) },
  { id: 'sample-3', name: 'Complete', description: 'The full brand kit', priceCents: 59900, currency: 'usd', grantKey: 'sample.3', active: true,
    featuresJson: JSON.stringify(['Three brand directions', 'Brand book PDF', 'Logo files', 'Social templates', 'Print-ready stationery']) }
];

// Simulate-mode stand-in for GET /api/public/products/{id}/compare.
const SAMPLE_COMPARE = {
  baseline: { optionId: 'sample-2', reason: 'first-days' },
  timeline: { packageName: 'Professional', packagePriceCents: 44900, currency: 'usd', tierName: 'Growth',
    endsAt: new Date(Date.now() + 30 * 864e5).toISOString(), days: 30 },
  groups: [
    { key: 'plan', label: null, tone: 'keep', rows: [
      { key: 'consultant', label: 'Consultant conversations', cells: {
        none: { text: 'Light, for a year', sub: 'No new designs', value: 5 },
        'sample-1': { text: '25 a week', value: 25 }, 'sample-2': { text: '60 a week', value: 60 }, 'sample-3': { text: '150 a week', value: 150 } } },
      { key: 'new-designs', label: 'New designs', hint: 'Social posts or shop products', cells: {
        none: { text: 'None', value: 0 },
        'sample-1': { text: '5 a month', value: 5 }, 'sample-2': { text: '15 a month', value: 15 }, 'sample-3': { text: '40 a month', value: 40 } } },
      { key: 'monthly-print-credit', label: 'Print credit', hint: 'To spend in the shop', cells: {
        none: { text: 'None', value: 0 },
        'sample-1': { text: '$5 a month', value: 500, unit: 'money' }, 'sample-2': { text: '$10 a month', value: 1000, unit: 'money' },
        'sample-3': { text: '$20 a month', value: 2000, unit: 'money' } } }
    ] }
  ]
};

function showError(container, message) {
  container.innerHTML = '';
  const err = document.createElement('div');
  err.className = 'po-error';
  err.textContent = message;
  container.appendChild(err);
}

export async function mount(container, widget, ctx) {
  const config = widget.config || {};
  const required = config.required === true || config.required === 'true';
  if (required) ctx.requireCompletion?.();

  if (!config.productId && !(ctx.simulate && config.layout === 'compare')) {
    showError(container, 'This widget has no product configured.');
    return;
  }

  const simulate = !!ctx.simulate;
  const compare = config.layout === 'compare';
  const showSummary = config.showSummary === true || config.showSummary === 'true';

  let product, options;
  try {
    const res = await fetch(`/api/products/${config.productId}`, { headers: HEADERS });
    if (!res.ok) throw new Error('product fetch failed');
    const detail = await res.json();
    product = detail.product;
    options = (detail.options || []).filter(o => o.active);
  } catch (e) {
    if (simulate && compare) {
      product = { id: 'sample', name: 'Choose your plan' };
      options = SAMPLE_OPTIONS;
    } else {
      showError(container, 'Could not load this product.');
      return;
    }
  }

  // Keys the client already owns (only asked for when the widget has a current plan to show).
  let owned = new Set();
  if (config.currentGrantKey) {
    if (simulate && options === SAMPLE_OPTIONS) {
      owned = new Set(['sample.2']);
    } else {
      try {
        const res = await fetch('/api/client/grants', { headers: HEADERS, credentials: 'same-origin' });
        if (res.ok) owned = new Set((await res.json()).keys || []);
      } catch (e) { /* signed out or offline: treat as owning nothing */ }
    }
  }
  const ownedOptions = options.filter(o => o.grantKey && owned.has(o.grantKey));
  const currentOption = ownedOptions.find(o => o.grantKey === config.currentGrantKey)
    || [...ownedOptions].sort((x, y) => y.priceCents - x.priceCents)[0] || null;
  const upgrading = !!currentOption || !!(config.currentGrantKey && owned.has(config.currentGrantKey));
  const recommended = config.recommendedKey
    ? options.find(o => o.grantKey === config.recommendedKey || o.id === config.recommendedKey) : null;

  const selectionUrl = `/api/public/flow-sessions/${ctx.session?.token}/widgets/${widget.id}/selection`;
  let selectedOptionId = null;
  if (!simulate) try {
    const res = await fetch(selectionUrl, { headers: HEADERS });
    if (res.ok) selectedOptionId = (await res.json()).optionId || null;
  } catch (e) { /* no prior selection — proceed unselected */ }

  // Compare layout: grouped rows, this client's own prices and the column to measure against,
  // all from the server (GET /api/public/products/{id}/compare). Without it, the cards below.
  const noneLabel = (config.noneLabel || '').trim();
  let cmp = null;
  let noneChosen = false;
  if (compare) {
    if (simulate && options === SAMPLE_OPTIONS) cmp = SAMPLE_COMPARE;
    else try {
      const q = new URLSearchParams();
      if (ctx.session?.token) q.set('session', ctx.session.token);
      if (config.compareAgainst) q.set('against', config.compareAgainst);
      if (noneLabel) q.set('none', 'true');
      const res = await fetch(`/api/public/products/${config.productId}/compare?${q}`,
        { headers: HEADERS, credentials: 'same-origin' });
      if (res.ok) cmp = await res.json();
    } catch (e) { /* fall back to the cards */ }
  }
  const viewOptions = cmp?.options || options;

  const select = async (optionId) => {
    if (simulate) { selectedOptionId = optionId; noneChosen = false; render(); return; }
    let message = 'Could not save your selection. Please try again.';
    try {
      const res = await fetch(selectionUrl, {
        method: 'POST', headers: HEADERS, credentials: 'same-origin',
        body: JSON.stringify({ productId: product.id, optionId })
      });
      if (!res.ok) {
        try { message = (await res.json()).message || message; } catch (e) { /* keep the generic text */ }
        throw new Error(message);
      }
      selectedOptionId = optionId;
      noneChosen = false;
      render();
    } catch (e) {
      alert(message);
    }
  };

  // A subscriber moving to another plan of this product (the server marks such columns with
  // switchFrom). It changes the subscription itself, never the cart.
  const switchPlan = async (c) => {
    const current = viewOptions.find(o => o.owned && o.billingInterval);
    const per = formatMoney(c.priceCents, c.currency) + ' a ' + (c.billingInterval || 'month');
    const up = current ? c.priceCents > (current.listPriceCents ?? current.priceCents) : true;
    const text = 'Switch from ' + c.switchFrom + ' to ' + c.name + '?\n\n' + (up
      ? 'You pay the difference for the rest of this billing period today (nothing while your free days last), then ' + per + '.'
      : 'From your next bill you pay ' + per + '. What you paid for the rest of this period comes off that bill.');
    if (!confirm(text)) return;
    if (simulate) { alert('Preview: no plan was changed.'); return; }
    let message = 'Could not change your plan. Please try again.';
    try {
      const res = await fetch('/api/client/plan-change', {
        method: 'POST', headers: HEADERS, credentials: 'same-origin',
        body: JSON.stringify({ productId: product.id, optionId: c.id })
      });
      if (!res.ok) {
        try { message = (await res.json()).message || message; } catch (e) { /* keep the generic text */ }
        throw new Error(message);
      }
      alert('Your plan is now ' + c.name + '.');
      location.reload();
    } catch (e) {
      alert(message);
    }
  };

  // The no-choice column (e.g. No plan): clears this widget's line from the cart.
  const chooseNone = async () => {
    if (!simulate) try {
      const res = await fetch(selectionUrl, { method: 'DELETE', headers: HEADERS });
      if (!res.ok) throw new Error('clear failed');
    } catch (e) {
      alert('Could not save your choice. Please try again.');
      return;
    }
    selectedOptionId = null;
    noneChosen = true;
    render();
  };

  // Where an option sits against the client's current plan: current, included (at or below) or upgrade.
  const standing = (o) => {
    if (!upgrading) return 'normal';
    if (currentOption && o.id === currentOption.id) return 'current';
    if (currentOption && o.priceCents <= currentOption.priceCents) return 'below';
    return 'upgrade';
  };

  // Price difference only when the current plan is an option of this same product.
  const diffCents = (o) => (standing(o) === 'upgrade' && currentOption && currentOption.billingInterval === o.billingInterval
    && o.priceCents > currentOption.priceCents) ? o.priceCents - currentOption.priceCents : null;

  const renderCompare = () => {
    const grid = document.createElement('div');
    grid.className = 'po-compare';
    options.forEach(o => {
      const st = standing(o);
      const selected = o.id === selectedOptionId;
      const isRec = !!recommended && recommended.id === o.id;
      const card = document.createElement('div');
      card.classList.add('po-col');
      if (selected) card.classList.add('selected');
      if (st === 'below') card.classList.add('po-muted');
      if (st === 'current') card.classList.add('po-current');
      if (isRec) card.classList.add('po-recommended');

      if (isRec) {
        const badge = document.createElement('div');
        badge.className = 'po-badge';
        badge.textContent = 'Recommended';
        card.appendChild(badge);
      }
      const name = document.createElement('div');
      name.className = 'po-name';
      name.textContent = o.name;
      card.appendChild(name);

      const diff = diffCents(o);
      const price = document.createElement('div');
      price.className = 'po-price';
      price.textContent = diff != null ? '+' + formatMoney(diff, o.currency) : formatMoney(o.priceCents, o.currency);
      if (o.billingInterval) {
        const interval = document.createElement('span');
        interval.className = 'po-interval';
        interval.textContent = ' / ' + o.billingInterval;
        price.appendChild(interval);
      }
      card.appendChild(price);
      if (diff != null) {
        const note = document.createElement('div');
        note.className = 'po-desc';
        note.textContent = 'More than your current plan (' + formatMoney(o.priceCents, o.currency) + ' in total)';
        card.appendChild(note);
      }

      let items = parseFeatures(o.featuresJson);
      if (items.length) {
        if (o.description) {
          const desc = document.createElement('div');
          desc.className = 'po-desc';
          desc.textContent = o.description;
          card.appendChild(desc);
        }
      } else {
        items = splitLines(o.description);
      }
      if (items.length) {
        const ul = document.createElement('ul');
        ul.className = 'po-features';
        items.forEach(f => {
          const li = document.createElement('li');
          li.textContent = f;
          ul.appendChild(li);
        });
        card.appendChild(ul);
      }

      const cta = document.createElement('button');
      cta.type = 'button';
      cta.className = 'po-select-btn';
      if (st === 'current') { cta.textContent = 'Your current plan'; cta.disabled = true; }
      else if (st === 'below') { cta.textContent = 'Included in your plan'; cta.disabled = true; }
      else if (st === 'upgrade') { cta.textContent = selected ? 'Selected' : 'Upgrade'; }
      else { cta.textContent = selected ? 'Selected' : 'Select'; }
      if (selected) cta.classList.add('po-cta-selected');
      if (!cta.disabled) cta.onclick = () => select(o.id);
      card.appendChild(cta);
      grid.appendChild(card);
    });
    return grid;
  };

  const dateLabel = (iso) => new Date(iso).toLocaleDateString(undefined, { month: 'long', day: 'numeric' });

  const el = (tag, cls, text) => {
    const n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = text;
    return n;
  };

  // Package today, its first days, then the plan: when the plan is charged.
  const renderTimeline = () => {
    const t = cmp.timeline;
    const box = el('ol', 'po-timeline');
    const step = (when, what) => {
      const li = el('li', 'po-step');
      li.append(el('span', 'po-step-when', when), el('span', 'po-step-what', what));
      box.appendChild(li);
    };
    step('Today', t.packageName + (t.packagePriceCents != null ? ' · ' + formatMoney(t.packagePriceCents, t.currency) : ''));
    step('First ' + t.days + ' days', t.tierName + ' included');
    const plan = viewOptions.find(o => o.id === selectedOptionId);
    step('From ' + dateLabel(t.endsAt), plan
      ? plan.name + ' · ' + formatMoney(plan.listPriceCents ?? plan.priceCents, plan.currency) + (plan.billingInterval ? ' / ' + plan.billingInterval : '')
      : (noneChosen ? 'No plan' : 'The plan you choose below'));
    return box;
  };

  const deltaText = (diff, unit, currency) => {
    const abs = Math.abs(diff);
    return (diff > 0 ? '+' : '\u2212') + (unit === 'money' ? formatMoney(abs, currency) : abs.toLocaleString());
  };

  // Server-backed compare: options as columns, grouped rows, changes against the baseline column.
  let focusId = null;
  const renderTable = () => {
    const cols = [];
    if (noneLabel) cols.push({ id: 'none', name: noneLabel, description: config.noneDescription || '', none: true });
    viewOptions.forEach(o => cols.push(o));
    const baseId = cmp.baseline?.optionId || null;
    const isChosen = (c) => c.none ? noneChosen : c.id === selectedOptionId;
    if (!focusId || !cols.some(c => c.id === focusId)) {
      focusId = (cols.find(isChosen) || (recommended && cols.find(c => c.id === recommended.id))
        || cols.find(c => c.id === baseId) || cols.find(c => !c.none) || cols[0]).id;
    }
    const wrap = el('div', 'po-table-wrap');

    // Phones show one column at a time; this picks which.
    const switcher = el('div', 'po-switcher');
    switcher.setAttribute('role', 'tablist');
    switcher.setAttribute('aria-label', 'Show option');
    cols.forEach(c => {
      const b = el('button', 'po-switch' + (c.id === focusId ? ' on' : ''), c.name);
      b.type = 'button';
      b.setAttribute('role', 'tab');
      b.setAttribute('aria-selected', String(c.id === focusId));
      b.onclick = () => { focusId = c.id; render(); };
      switcher.appendChild(b);
    });
    wrap.appendChild(switcher);

    const scroller = el('div', 'po-table-scroll');
    const table = el('table', 'po-table');
    const off = (c) => c.id === focusId ? '' : ' po-c-off';
    const thead = el('thead');
    const hr = el('tr');
    hr.appendChild(el('th', 'po-corner'));
    cols.forEach(c => {
      const chosen = isChosen(c);
      const th = el('th', 'po-colhead' + off(c) + (chosen ? ' selected' : '') + (c.id === baseId ? ' po-base' : '')
        + (recommended && recommended.id === c.id ? ' po-recommended' : ''));
      th.scope = 'col';
      const tags = el('div', 'po-tags');
      if (recommended && recommended.id === c.id) tags.appendChild(el('span', 'po-badge', 'Recommended'));
      if (c.id === baseId) tags.appendChild(el('span', 'po-tag', cmp.baseline.reason === 'first-days'
        ? 'Included for ' + (cmp.timeline?.days || 30) + ' days' : 'You have this'));
      th.appendChild(tags);
      th.appendChild(el('div', 'po-name', c.name));
      if (c.description && !c.none) th.appendChild(el('div', 'po-desc', c.description));
      if (c.none && c.description) th.appendChild(el('div', 'po-desc', c.description));

      const price = el('div', 'po-price');
      let sub = null;
      if (c.none) {
        price.textContent = formatMoney(0, viewOptions[0]?.currency);
      } else if (c.owned) {
        price.textContent = formatMoney(c.listPriceCents ?? c.priceCents, c.currency);
        price.classList.add('po-price-owned');
      } else if (c.creditCents > 0) {
        price.textContent = '+' + formatMoney(c.priceCents, c.currency);
        sub = formatMoney(c.listPriceCents, c.currency) + ' less the ' + formatMoney(c.creditCents, c.currency) + ' you paid';
      } else {
        price.textContent = formatMoney(c.priceCents, c.currency);
      }
      if (c.billingInterval && !c.none) price.appendChild(el('span', 'po-interval', ' / ' + c.billingInterval));
      th.appendChild(price);
      if (c.unavailable) sub = c.unavailable;
      else if (c.switchFrom) sub = 'Instead of your ' + c.switchFrom + ' plan';
      else if (c.billingInterval && cmp.timeline && !c.owned) sub = 'First charge ' + dateLabel(cmp.timeline.endsAt);
      if (sub) th.appendChild(el('div', 'po-price-sub', sub));

      const cta = el('button', 'po-select-btn' + (chosen ? ' po-cta-selected' : ''));
      cta.type = 'button';
      if (c.owned) { cta.textContent = c.billingInterval ? 'Your plan' : 'You have this'; cta.disabled = true; }
      else if (c.unavailable) { cta.textContent = 'Not available'; cta.disabled = true; }
      else if (c.switchFrom) cta.textContent = 'Switch to ' + c.name;
      else if (chosen) cta.textContent = 'Selected';
      else cta.textContent = c.creditCents > 0 ? 'Upgrade' : 'Choose';
      if (!c.switchFrom) cta.setAttribute('aria-pressed', String(chosen));
      if (!cta.disabled) cta.onclick = () => (c.switchFrom ? switchPlan(c) : c.none ? chooseNone() : select(c.id));
      th.appendChild(cta);
      hr.appendChild(th);
    });
    thead.appendChild(hr);
    table.appendChild(thead);

    (cmp.groups || []).forEach(g => {
      const tbody = el('tbody', 'po-group po-tone-' + (g.tone || 'keep'));
      if (g.label) {
        const tr = el('tr', 'po-group-head');
        const th = el('th', null, g.label);
        th.colSpan = cols.length + 1;
        th.scope = 'colgroup';
        if (g.note) th.appendChild(el('span', 'po-group-note', ' ' + g.note));
        tr.appendChild(th);
        tbody.appendChild(tr);
      }
      g.rows.forEach(r => {
        const tr = el('tr');
        const th = el('th', 'po-rowhead');
        th.scope = 'row';
        th.appendChild(el('span', 'po-row-label', r.label));
        if (r.hint) th.appendChild(el('span', 'po-row-hint', r.hint));
        tr.appendChild(th);
        const base = baseId ? r.cells[baseId] : null;
        cols.forEach(c => {
          const cell = r.cells[c.id];
          const td = el('td', 'po-cell' + off(c) + (isChosen(c) ? ' selected' : '') + (c.id === baseId ? ' po-base' : ''));
          if (!cell) { td.appendChild(el('span', 'po-empty', '\u2014')); td.setAttribute('aria-label', 'Not included'); }
          else {
            td.appendChild(el('span', 'po-cell-text', cell.text));
            if (cell.sub) td.appendChild(el('span', 'po-cell-sub', cell.sub));
            if (base && !c.none && c.id !== baseId && cell.value != null && base.value != null && cell.value !== base.value) {
              const diff = cell.value - base.value;
              td.appendChild(el('span', 'po-delta ' + (diff > 0 ? 'po-up' : 'po-down'),
                deltaText(diff, cell.unit || base.unit, c.currency || viewOptions[0]?.currency)));
            }
          }
          tr.appendChild(td);
        });
        tbody.appendChild(tr);
      });
      table.appendChild(tbody);
    });
    scroller.appendChild(table);
    wrap.appendChild(scroller);
    return wrap;
  };

  const render = () => {
    container.innerHTML = '';
    if (required && (selectedOptionId || noneChosen)) ctx.complete?.();

    const heading = document.createElement('h2');
    heading.className = 'po-heading';
    heading.textContent = config.heading || product.name;
    container.appendChild(heading);

    if (compare && cmp) {
      if ((config.timeline === true || config.timeline === 'true') && cmp.timeline) container.appendChild(renderTimeline());
      container.appendChild(renderTable());
      appendSummary();
      return;
    }
    if (compare) { container.appendChild(renderCompare()); appendSummary(); return; }
    const grid = document.createElement('div');
    grid.className = 'po-cards';
    options.forEach(o => {
      const selected = o.id === selectedOptionId;
      const card = document.createElement('button');
      card.type = 'button';
      card.className = 'po-card' + (selected ? ' selected' : '');

      const name = document.createElement('div');
      name.className = 'po-name';
      name.textContent = o.name;
      card.appendChild(name);

      const price = document.createElement('div');
      price.className = 'po-price';
      price.textContent = formatMoney(o.priceCents, o.currency);
      if (o.billingInterval) {
        const interval = document.createElement('span');
        interval.className = 'po-interval';
        interval.textContent = ' / ' + o.billingInterval;
        price.appendChild(interval);
      }
      card.appendChild(price);

      if (o.description) {
        const desc = document.createElement('div');
        desc.className = 'po-desc';
        desc.textContent = o.description;
        card.appendChild(desc);
      }

      const features = parseFeatures(o.featuresJson);
      if (features.length) {
        const ul = document.createElement('ul');
        ul.className = 'po-features';
        features.forEach(f => {
          const li = document.createElement('li');
          li.textContent = f;
          ul.appendChild(li);
        });
        card.appendChild(ul);
      }

      const selectBtn = document.createElement('div');
      selectBtn.className = 'po-select-btn';
      selectBtn.textContent = selected ? 'Selected' : 'Select';
      card.appendChild(selectBtn);

      card.onclick = () => select(o.id);
      grid.appendChild(card);
    });
    container.appendChild(grid);
    appendSummary();
  };

  // Order summary: the direction chosen earlier, the package selected now and its price.
  const appendSummary = () => {
    if (!showSummary) return;
    const box = document.createElement('div');
    box.className = 'po-summary';
    box.setAttribute('role', 'status');
    const picked = viewOptions.find(o => o.id === selectedOptionId);
    const dir = chosenLabel();
    const rows = [];
    if (dir) rows.push(['Your direction', dir]);
    rows.push(['Package', picked ? picked.name : 'Choose a package above']);
    if (picked) rows.push(['Price', formatMoney(picked.priceCents, picked.currency)
      + (picked.billingInterval ? ' / ' + picked.billingInterval : '')]);
    rows.forEach(([k, v]) => {
      const r = document.createElement('div');
      r.className = 'po-summary-row';
      const a = document.createElement('span'); a.className = 'po-summary-k'; a.textContent = k;
      const b = document.createElement('span'); b.className = 'po-summary-v'; b.textContent = v;
      r.append(a, b);
      box.appendChild(r);
    });
    container.appendChild(box);
  };

  render();
}
