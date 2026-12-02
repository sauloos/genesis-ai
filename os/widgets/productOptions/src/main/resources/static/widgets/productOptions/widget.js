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

  const select = async (optionId) => {
    if (simulate) { selectedOptionId = optionId; render(); return; }
    try {
      const res = await fetch(selectionUrl, {
        method: 'POST', headers: HEADERS,
        body: JSON.stringify({ productId: product.id, optionId })
      });
      if (!res.ok) throw new Error('selection failed');
      selectedOptionId = optionId;
      render();
    } catch (e) {
      alert('Could not save your selection. Please try again.');
    }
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

  const render = () => {
    container.innerHTML = '';
    if (required && selectedOptionId) ctx.complete?.();

    const heading = document.createElement('h2');
    heading.className = 'po-heading';
    heading.textContent = config.heading || product.name;
    container.appendChild(heading);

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
    const picked = options.find(o => o.id === selectedOptionId);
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
