// Resource studio: put one of the client's designs on a print template and order it.
//   options -> proof image -> one price -> approve the proof -> shipping address -> Order
// Opened by config (assetId + templateId, or resourceId), by bus `template.picked` (from
// dashboardCatalog), or into the asset drawer through ctx.mountWidget. Backed by
// /api/client/resources; the shipping step mounts the shippingAddresses widget (selectable) and
// listens for bus `address.picked`. Emits bus `resource.updated` and `order.placed`.
// With config.stepper (the host drawers set it) the same sections read as four steps:
// 1 Pick (the product), 2 Preview (the proof), 3 Options, 4 Order (price, approval, address, order),
// with a sticky footer holding the price and the one primary action; config.startStep picks the first one. Logic and endpoints are the same.
// With config.orderOnly (a product already designed and approved, from myProducts) it is only the order:
// size chips, a quantity stepper with the price tiers, a live price that re-quotes as they change,
// shipping and Order; config.editDesign adds an "Edit design" link that emits bus resource.editDesign.
// Options apply as they change (no "Update proof"): size and quantity re-quote, colour or material
// make a new proof. The price shown is one figure (shipping and tax included); no partner is ever named.
// With orderOnly the Order step has "Add to basket · $X" (POST /api/client/basket/lines, emits bus basket.changed, "View basket" emits
// basket.open) as the primary button and "Buy now" (the order below) beside it; config.basket=false keeps the old single button.
// Simulate mode (admin preview) makes a fake resource, quote and order and sends nothing.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };
// decoration: embroidered or printed (a hat); a change with other limits is made from myProducts' Options step.
const OPTION_LISTS = [['size', 'sizes', 'Size'], ['stock', 'stocks', 'Paper / material'], ['colour', 'colours', 'Colour'],
  ['decoration', 'decorations', 'Decoration']];

const money = (n, cur) => {
  try { return new Intl.NumberFormat(undefined, { style: 'currency', currency: cur || 'USD' }).format(Number(n)); }
  catch (_) { return `${n} ${cur || ''}`.trim(); }
};
const uuid = () => (window.crypto && crypto.randomUUID ? crypto.randomUUID() : 'k' + Date.now() + Math.random().toString(16).slice(2));

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

function fakeResource(assetId, templateId) {
  return {
    id: 'sim-resource', assetId, templateId, templateName: 'Sample template', category: 'stationery',
    options: {}, status: 'DRAFT', renderingAvailable: true,
    optionChoices: {
      sizes: [{ key: 'std', label: 'Standard' }, { key: 'large', label: 'Large' }],
      stocks: [{ key: 'matte', label: 'Matte 400gsm' }, { key: 'gloss', label: 'Gloss 350gsm' }],
      quantityTiers: [25, 50, 100, 250],
    },
  };
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const simulate = !!ctx.simulate;
  const title = typeof cfg.title === 'string' ? cfg.title : 'Print this design';
  const ordersUrl = typeof cfg.ordersUrl === 'string' && cfg.ordersUrl ? cfg.ordersUrl : '/live/orders';
  const stepper = cfg.stepper === true || cfg.stepper === 'true';
  const listen = cfg.listenForPick === true || cfg.listenForPick === 'true';
  const orderOnly = cfg.orderOnly === true || cfg.orderOnly === 'true';
  const editDesign = orderOnly && (cfg.editDesign === true || cfg.editDesign === 'true');
  // orderOnly: the product's photos, set by the host (a JSON list of URLs is accepted too).
  const photoList = (() => {
    let v = cfg.photos;
    if (typeof v === 'string') { try { v = JSON.parse(v); } catch (_) { v = []; } }
    return orderOnly && Array.isArray(v) ? v.filter(u => typeof u === 'string' && u.startsWith('/')) : [];
  })();
  const photoCache = new Map();
  let photoPick = 0;

  container.classList.add('rs-panel');
  if (stepper && !orderOnly) container.classList.add('rs-stepper');
  if (orderOnly) container.classList.add('rs-order-only');
  container.innerHTML = '';
  if (title) container.appendChild(el('div', 'rs-label', title));
  const body = el('div', 'rs-body');
  container.appendChild(body);

  const st = { res: null, quote: null, addressId: null, country: null, proofUrl: null, orderKey: null, busy: false,
    orderBtn: null, done: false, proofState: null };
  const STEPS = ['Pick', 'Preview', 'Options', 'Order'];
  // startStep: where the stepper opens (a host that already showed Pick and Preview opens at Options).
  const startAt = ['pick', 'preview', 'options', 'order'].indexOf(String(cfg.startStep || '').toLowerCase());
  const firstStep = startAt < 0 ? 1 : startAt;
  let step = firstStep;
  let foot = null, footPrice = null, footBack = null, footNext = null, panes = [], stepBtns = [];
  let gen = 0; // bumps on every restart so stale async work is ignored

  async function api(path, init) {
    const res = await fetch('/api/client/resources' + path, { headers: HEADERS, ...init });
    if (!res.ok) {
      const b = await res.json().catch(() => ({}));
      const err = new Error(b.message || 'Something went wrong. Please try again.');
      err.status = res.status;
      throw err;
    }
    return res;
  }
  const json = async (path, init) => (await api(path, init)).json();
  const emitUpdated = () => { if (ctx.bus && st.res) ctx.bus.emit('resource.updated', { resourceId: st.res.id, status: st.res.status, simulated: simulate }); };

  // ── start ──────────────────────────────────────────────────────────────────
  async function start(assetId, templateId, resourceId) {
    const my = ++gen;
    if (st.proofUrl) { URL.revokeObjectURL(st.proofUrl); }
    Object.assign(st, { res: null, quote: null, addressId: null, country: null, proofUrl: null, orderKey: null, busy: false,
      orderBtn: null, done: false, proofState: null });
    step = firstStep;
    body.innerHTML = '';
    body.appendChild(el('p', 'rs-note', 'Setting things up…'));
    try {
      if (simulate) st.res = { ...fakeResource(assetId, templateId), ...(resourceId ? { id: resourceId } : {}) };
      else if (resourceId) st.res = await json('/' + encodeURIComponent(resourceId));
      else st.res = await json('', { method: 'POST', body: JSON.stringify({ assetId, templateId }) });
    } catch (e) {
      if (my === gen) showError(e.message);
      return;
    }
    if (my !== gen) return;
    emitUpdated();
    build();
    if (orderOnly && approvedNow()) await fetchQuote();
    else await refreshProof();
  }
  const approvedNow = () => st.res && (st.res.status === 'APPROVED' || st.res.status === 'ORDERED');

  function showError(msg) {
    body.innerHTML = '';
    const p = el('p', 'rs-error', msg);
    p.setAttribute('role', 'alert');
    body.appendChild(p);
  }

  // ── layout ─────────────────────────────────────────────────────────────────
  let optsHost, proofHost, priceHost, approveHost, shipHost, orderHost, photoHost = null;
  function build() {
    body.innerHTML = '';
    photoHost = null;
    foot = null; panes = []; stepBtns = [];
    const hosts = {
      opts: optsHost = el('div', 'rs-step'), proof: proofHost = el('div', 'rs-step'), price: priceHost = el('div', 'rs-step'),
      approve: approveHost = el('div', 'rs-step'), ship: shipHost = el('div', 'rs-step'), order: orderHost = el('div', 'rs-step'),
    };
    const section = (h, host) => {
      const sec = el('section', 'rs-section');
      if (h) sec.appendChild(el('h4', 'rs-heading', h));
      sec.appendChild(host);
      return sec;
    };
    if (orderOnly) {
      const head = el('div', 'rs-order-head');
      head.appendChild(el('h3', 'rs-name', st.res.templateName));
      if (editDesign && ctx.bus) {
        const edit = el('button', 'rs-link', 'Edit design');
        edit.type = 'button';
        edit.addEventListener('click', () => ctx.bus.emit('resource.editDesign', { resourceId: st.res.id }));
        head.appendChild(edit);
      }
      body.appendChild(head);
      if (photoList.length) {
        photoHost = el('div', 'rs-gallery');
        body.appendChild(photoHost);
      }
      body.append(section('', hosts.opts), section('Price', hosts.price));
      // An older product that was never approved shows its proof to approve here.
      if (!approvedNow()) body.appendChild(section('Check the proof', hosts.proof));
      body.append(section('', hosts.approve), section('Where should it go?', hosts.ship), section('', hosts.order));
    } else if (stepper) {
      const nav = el('ol', 'rs-steps');
      nav.setAttribute('aria-label', 'Steps');
      STEPS.forEach((label, i) => {
        const li = el('li', 'rs-steps-item');
        const b = el('button', 'rs-steps-btn');
        b.type = 'button';
        b.appendChild(el('span', 'rs-steps-num', String(i + 1)));
        b.appendChild(el('span', 'rs-steps-label', label));
        b.addEventListener('click', () => gotoStep(i));
        li.appendChild(b);
        nav.appendChild(li);
        stepBtns.push(b);
      });
      const pick = el('div', 'rs-pane');
      pick.appendChild(el('h3', 'rs-name', st.res.templateName));
      pick.appendChild(el('p', 'rs-note', 'This is the product you are making. Next we show it in your brand.'));
      const prev = el('div', 'rs-pane');
      prev.appendChild(el('h3', 'rs-name', st.res.templateName));
      prev.appendChild(section('', hosts.proof));
      const opt = el('div', 'rs-pane');
      opt.appendChild(section('', hosts.opts));
      const ord = el('div', 'rs-pane');
      ord.append(section('Price', hosts.price), section('Approve', hosts.approve),
        section('Where should it go?', hosts.ship), section('', hosts.order));
      panes = [pick, prev, opt, ord];
      foot = el('div', 'rs-foot');
      footBack = el('button', 'rs-btn', 'Back');
      footBack.type = 'button';
      footBack.addEventListener('click', () => gotoStep(step - 1));
      footPrice = el('div', 'rs-foot-price');
      footPrice.setAttribute('aria-live', 'polite');
      footNext = el('button', 'rs-btn rs-btn-primary', 'Next');
      footNext.type = 'button';
      footNext.addEventListener('click', onFootNext);
      foot.append(footBack, footPrice, footNext);
      body.append(nav, ...panes, foot);
      gotoStep(step);
    } else {
      body.appendChild(el('h3', 'rs-name', st.res.templateName));
      [['1. Choose your options', hosts.opts], ['2. Check the proof', hosts.proof], ['3. Price', hosts.price],
        ['4. Approve', hosts.approve], ['5. Where should it go?', hosts.ship], ['6. Order', hosts.order]]
        .forEach(([h, host]) => body.appendChild(section(h, host)));
    }
    renderOptions();
    renderPhotos();
    renderProof(null);
    renderPrice();
    renderApprove();
    renderShipping();
    renderOrder();
  }

  // ── stepper (drawer) ───────────────────────────────────────────────────────
  function gotoStep(i) {
    step = Math.max(0, Math.min(STEPS.length - 1, i));
    panes.forEach((p, n) => { p.hidden = n !== step; });
    stepBtns.forEach((b, n) => {
      if (n === step) b.setAttribute('aria-current', 'step'); else b.removeAttribute('aria-current');
      b.classList.toggle('rs-steps-done', n < step);
    });
    const scroller = body.closest('.gw-panel-body');
    if (scroller && scroller.scrollTo) scroller.scrollTo(0, 0);
    refreshFoot();
  }

  function onFootNext() {
    if (step < STEPS.length - 1) { gotoStep(step + 1); return; }
    if (st.done) { window.location.href = ordersUrl; return; }
    if (st.orderBtn && !st.orderBtn.disabled) st.orderBtn.click();
  }

  /** Keeps the sticky footer in step with the price and the inline order button. */
  function refreshFoot() {
    if (!stepper || orderOnly || !foot) return;
    footBack.hidden = step === 0;
    footPrice.textContent = st.quote ? money(dueOf(st.quote), st.quote.currency) : '';
    footNext.disabled = false;
    if (step < STEPS.length - 1) {
      footNext.textContent = `Next: ${STEPS[step + 1]}`;
    } else if (st.done) {
      footNext.textContent = 'See my orders';
    } else {
      footNext.textContent = st.orderBtn ? st.orderBtn.textContent : 'Order';
      footNext.disabled = !st.orderBtn || st.orderBtn.disabled;
    }
  }

  // ── 1. options ─────────────────────────────────────────────────────────────
  // Every option applies as it changes (debounced). Size and quantity only re-price; a new colour or
  // material is a different product, so the server withdraws the approval and a new proof is made.
  let applyTimer = null;
  function scheduleApply(next, err) {
    st.res = { ...st.res, options: next };
    st.quote = null;
    renderPrice('', true);
    renderOrder();
    clearTimeout(applyTimer);
    applyTimer = setTimeout(() => applyOptions(next, err), 450);
  }
  async function applyOptions(next, err) {
    const my = gen;
    const wasDraft = st.res.status === 'DRAFT';
    err.textContent = '';
    try {
      if (simulate) st.res = { ...st.res, options: next };
      else st.res = await json('/' + encodeURIComponent(st.res.id), { method: 'PATCH', body: JSON.stringify(next) });
    } catch (e) {
      if (my === gen) { err.textContent = e.message; renderPrice(); }
      return;
    }
    if (my !== gen) return;
    st.orderKey = null;
    emitUpdated();
    renderApprove();
    if (st.res.status === 'DRAFT' && !wasDraft) await refreshProof();
    else await fetchQuote();
  }

  function chipGroup(label, items, current, onPick) {
    const wrap = el('div', 'rs-field');
    wrap.appendChild(el('span', 'rs-field-label', label));
    const row = el('div', 'rs-chips');
    row.setAttribute('role', 'group');
    row.setAttribute('aria-label', label);
    items.forEach(i => {
      const b = el('button', 'rs-chip', i.label || i.key);
      b.type = 'button';
      b.setAttribute('aria-pressed', String(current === i.key));
      b.addEventListener('click', () => {
        row.querySelectorAll('.rs-chip').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
        onPick(i.key);
      });
      row.appendChild(b);
    });
    wrap.appendChild(row);
    return wrap;
  }

  // Quantity: − and + step through the price tiers (or by one), the field takes any whole number.
  function quantityField(tiers, current, onSet) {
    const wrap = el('div', 'rs-field');
    const id = 'rs-qty-' + Math.random().toString(36).slice(2, 8);
    const lab = el('label', 'rs-field-label', 'Quantity');
    lab.htmlFor = id;
    const row = el('div', 'rs-qty');
    const minus = el('button', 'rs-qty-btn', '−');
    const plus = el('button', 'rs-qty-btn', '+');
    minus.type = plus.type = 'button';
    minus.setAttribute('aria-label', 'Fewer');
    plus.setAttribute('aria-label', 'More');
    const input = el('input', 'rs-input rs-qty-input');
    input.id = id;
    input.type = 'number';
    input.min = '1';
    input.step = '1';
    input.inputMode = 'numeric';
    input.value = String(current);
    const set = n => {
      if (!Number.isInteger(n) || n < 1) return;
      input.value = String(n);
      minus.disabled = n <= (tiers.length ? tiers[0] : 1);
      onSet(n);
    };
    minus.addEventListener('click', () => {
      const n = Number(input.value) || 1;
      set(tiers.length ? ([...tiers].reverse().find(t => t < n) || tiers[0]) : Math.max(1, n - 1));
    });
    plus.addEventListener('click', () => {
      const n = Number(input.value) || 0;
      set(tiers.length ? (tiers.find(t => t > n) || n + 1) : n + 1);
    });
    input.addEventListener('change', () => set(Math.round(Number(input.value))));
    minus.disabled = current <= (tiers.length ? tiers[0] : 1);
    row.append(minus, input, plus);
    if (tiers.length) {
      const hint = el('span', 'rs-qty-tiers');
      tiers.forEach((t, i) => {
        const b = el('button', 'rs-link rs-tier', String(t));
        b.type = 'button';
        b.setAttribute('aria-label', `${t} items`);
        b.addEventListener('click', () => set(t));
        hint.appendChild(b);
        if (i < tiers.length - 1) hint.appendChild(el('span', 'rs-tier-sep', '·'));
      });
      row.appendChild(hint);
    }
    wrap.append(lab, row);
    return wrap;
  }

  function renderOptions() {
    optsHost.innerHTML = '';
    const choices = st.res.optionChoices || {};
    const form = el('div', 'rs-fields');
    const err = el('p', 'rs-error');
    err.setAttribute('role', 'alert');
    const opts = () => ({ ...(st.res.options || {}) });
    // orderOnly: colour and material were chosen when the product was made, so only size and quantity.
    const lists = orderOnly ? OPTION_LISTS.filter(([k]) => k === 'size') : OPTION_LISTS;
    lists.forEach(([key, list, label]) => {
      const items = choices[list];
      if (!items || !items.length) return;
      if (items.length === 1) return; // nothing to choose
      form.appendChild(chipGroup(label, items, st.res.options[key] || items[0].key,
        v => scheduleApply({ ...opts(), [key]: v }, err)));
    });
    // A product sold in several colours: the buyer picks one of those the client offered (keeps the approval).
    const offered = Array.isArray(st.res.options.colours) ? st.res.options.colours : [];
    if (orderOnly && offered.length > 1) {
      const items = (choices.colours || []).filter(c => offered.includes(c.key));
      if (items.length > 1) {
        form.appendChild(chipGroup('Colour', items, st.res.options.colour || items[0].key,
          v => {
            scheduleApply({ ...opts(), colour: v }, err);
            renderPhotos();
            // A host showing its own product photos repaints them in this colour.
            if (ctx.bus) ctx.bus.emit('resource.colour', { resourceId: st.res.id, colour: v });
          }));
        form.appendChild(el('p', 'rs-note', 'The design is approved on every one of these colours.'));
      }
    }
    const tiers = (choices.quantityTiers || []).map(Number).filter(n => Number.isInteger(n) && n > 0).sort((a, b) => a - b);
    const qty = Number(st.res.options.quantity) || (tiers.length ? tiers[0] : 1);
    form.appendChild(quantityField(tiers, qty, n => scheduleApply({ ...opts(), quantity: n }, err)));
    optsHost.append(form, err);
    optsHost.appendChild(el('p', 'rs-note', 'The price updates as you change ' + (orderSize(choices) ? 'size or quantity.' : 'the quantity.')));
    if (st.res.status === 'ORDERED') {
      optsHost.querySelectorAll('input,button').forEach(n => { n.disabled = true; });
      optsHost.appendChild(el('p', 'rs-note', 'This item was ordered, so its options are locked. You can order it again below.'));
    }
  }
  const orderSize = choices => (choices.sizes || []).length > 1;

  // ── product photos (orderOnly) ─────────────────────────────────────────────
  // config.photos: the host's photo URLs. A photo URL that carries `colour=` is shown in the colour
  // the buyer has picked; the others (the flat print design) stay as they are.
  function photoUrl(u) {
    const colour = st.res && st.res.options && st.res.options.colour;
    if (!colour || !/[?&]colour=/.test(u)) return u;
    return u.replace(/([?&])colour=[^&]*/, (m, a) => a + 'colour=' + encodeURIComponent(colour));
  }
  function loadPhoto(u) {
    if (!photoCache.has(u)) {
      const p = fetch(u, { headers: { 'X-Api-Key': HEADERS['X-Api-Key'] } })
        .then(r => (r.ok ? r.blob() : null)).then(b => (b ? URL.createObjectURL(b) : null)).catch(() => null)
        .then(x => { if (!x && photoCache.get(u) === p) photoCache.delete(u); return x; });
      photoCache.set(u, p);
    }
    return photoCache.get(u);
  }
  function paintPhoto(box, u, alt) {
    box.innerHTML = '';
    if (simulate) { box.appendChild(el('div', 'rs-proof-sample', 'Sample photo')); return; }
    loadPhoto(u).then(src => {
      if (!src || !box.isConnected) return;
      const img = document.createElement('img');
      img.src = src;
      img.alt = alt;
      box.innerHTML = '';
      box.appendChild(img);
    });
  }
  function renderPhotos() {
    if (!photoHost) return;
    photoHost.innerHTML = '';
    const urls = photoList.map(photoUrl);
    if (photoPick >= urls.length) photoPick = 0;
    const name = (st.res && st.res.templateName) || 'product';
    const stage = el('div', 'rs-stage');
    photoHost.appendChild(stage);
    paintPhoto(stage, urls[photoPick], 'Your ' + name);
    if (urls.length < 2) return;
    const strip = el('div', 'rs-strip');
    strip.setAttribute('role', 'group');
    strip.setAttribute('aria-label', 'Photos');
    urls.forEach((u, i) => {
      const b = el('button', 'rs-strip-btn');
      b.type = 'button';
      b.setAttribute('aria-label', `Photo ${i + 1} of ${urls.length}`);
      b.setAttribute('aria-pressed', String(i === photoPick));
      const t = el('span', 'rs-thumb');
      paintPhoto(t, u, '');
      b.appendChild(t);
      b.addEventListener('click', () => {
        photoPick = i;
        paintPhoto(stage, u, 'Your ' + name);
        strip.querySelectorAll('.rs-strip-btn').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
      });
      strip.appendChild(b);
    });
    photoHost.appendChild(strip);
  }

  // ── 2. proof ───────────────────────────────────────────────────────────────
  function renderProof(state, message) {
    proofHost.innerHTML = '';
    st.proofState = state;
    refreshFoot();
    if (state === 'loading') { proofHost.appendChild(el('p', 'rs-note', 'Making your proof…')); return; }
    if (state === 'error') {
      const p = el('p', 'rs-error', message);
      p.setAttribute('role', 'alert');
      proofHost.appendChild(p);
      const retry = el('button', 'rs-btn', 'Try again');
      retry.type = 'button';
      retry.addEventListener('click', refreshProof);
      proofHost.appendChild(retry);
      return;
    }
    if (state === 'ready') {
      const frame = el('div', 'rs-proof');
      if (simulate) {
        frame.appendChild(el('div', 'rs-proof-sample', 'Sample proof'));
      } else {
        const img = document.createElement('img');
        img.alt = 'Proof of your ' + st.res.templateName;
        img.src = st.proofUrl;
        frame.appendChild(img);
      }
      proofHost.appendChild(frame);
      if (!simulate) {
        const pdf = el('button', 'rs-btn', 'Open PDF proof');
        pdf.type = 'button';
        pdf.addEventListener('click', async () => {
          try {
            const blob = await (await api('/' + encodeURIComponent(st.res.id) + '/proof?format=pdf')).blob();
            window.open(URL.createObjectURL(blob), '_blank', 'noopener');
          } catch (e) { pdf.textContent = e.message; }
        });
        proofHost.appendChild(pdf);
      }
      proofHost.appendChild(el('p', 'rs-note', 'The proof shows your brand on this product. Check the spelling, colours and layout.'));
      return;
    }
    proofHost.appendChild(el('p', 'rs-note', 'Your proof appears here.'));
  }

  async function refreshProof() {
    const my = gen;
    renderProof('loading');
    if (simulate) {
      st.res = { ...st.res, status: 'PROOF_READY' };
      renderProof('ready');
      renderApprove();
      await fetchQuote();
      return;
    }
    try {
      const blob = await (await api('/' + encodeURIComponent(st.res.id) + '/proof?format=png')).blob();
      if (my !== gen) return;
      if (st.proofUrl) URL.revokeObjectURL(st.proofUrl);
      st.proofUrl = URL.createObjectURL(blob);
      st.res = await json('/' + encodeURIComponent(st.res.id));
      renderProof('ready');
      renderApprove();
      emitUpdated();
      await fetchQuote();
    } catch (e) {
      if (my !== gen) return;
      renderProof('error', e.status === 503 ? 'Proofs are not available right now. Please try again later.' : e.message);
    }
  }

  // ── 3. price ───────────────────────────────────────────────────────────────
  /** What the client pays by card: the total less any print credit (older servers send no `due`). */
  const dueOf = q => (q && q.due != null ? Number(q.due) : Number(q && q.total) || 0);

  async function fetchQuote() {
    const my = gen;
    renderPrice('', true);
    try {
      if (simulate) {
        const q = Number(st.res.options.quantity || 25);
        const unitPrice = 0.5, lineTotal = q * unitPrice, shipping = 8, total = lineTotal + shipping;
        st.quote = { id: 'sim-quote', total, currency: 'USD', expiresAt: new Date(Date.now() + 30 * 60000).toISOString(), quantity: q,
          unitPrice, lineTotal, shipping, tax: 0, freeUnits: 0, credit: Math.min(5, total), due: Math.max(0, total - 5) };
      } else {
        st.quote = await json('/' + encodeURIComponent(st.res.id) + '/quote', { method: 'POST', body: JSON.stringify({ country: st.country || undefined }) });
      }
      st.orderKey = uuid();
    } catch (e) {
      if (my !== gen) return;
      st.quote = null;
      renderPrice(e.message);
      renderOrder();
      return;
    }
    if (my !== gen) return;
    renderPrice();
    renderOrder();
  }

  function renderPrice(error, pending) {
    priceHost.innerHTML = '';
    refreshFoot();
    if (error) {
      const p = el('p', 'rs-error', error);
      p.setAttribute('role', 'alert');
      priceHost.appendChild(p);
      return;
    }
    if (pending) { priceHost.appendChild(el('p', 'rs-note', 'Updating the price…')); return; }
    if (!st.quote) {
      priceHost.appendChild(el('p', 'rs-note', orderOnly ? 'Working out your price…' : 'Your price appears once the proof is ready.'));
      return;
    }
    const q = st.quote;
    const credit = Number(q.credit) || 0;
    // The lines that make the total: items, any free items, print credit, shipping, tax.
    const lines = el('dl', 'rs-lines');
    const line = (label, value, cls) => {
      const row = el('div', 'rs-line' + (cls ? ' ' + cls : ''));
      row.append(el('dt', null, label), el('dd', null, value));
      lines.appendChild(row);
    };
    const paid = q.quantity - (q.freeUnits || 0);
    if (q.unitPrice != null && q.lineTotal != null) line(`${paid} × ${money(q.unitPrice, q.currency)}`, money(q.lineTotal, q.currency));
    if (q.freeUnits > 0) line(`${q.freeUnits} included free with your plan`, money(0, q.currency));
    if (Number(q.shipping) > 0) line('Shipping', money(q.shipping, q.currency));
    if (Number(q.tax) > 0) line('Tax', money(q.tax, q.currency));
    if (credit > 0) line('Kit print credit', '−' + money(credit, q.currency));
    line('Total', money(dueOf(q), q.currency), 'rs-line-total');
    priceHost.appendChild(lines);
    priceHost.appendChild(el('p', 'rs-note', `${q.quantity} ${q.quantity === 1 ? 'item' : 'items'}. This price is held for 30 minutes.`));
  }

  // ── 4. approve ─────────────────────────────────────────────────────────────
  function renderApprove() {
    approveHost.innerHTML = '';
    const approved = st.res.status === 'APPROVED' || st.res.status === 'ORDERED';
    if (orderOnly && approved) return; // approved when it was published
    const ready = st.res.status === 'PROOF_READY' || approved;
    const wrap = el('label', 'rs-check');
    const box = el('input');
    box.type = 'checkbox';
    box.checked = approved;
    box.disabled = !ready || st.res.status === 'ORDERED';
    wrap.append(box, el('span', null, 'I have checked the proof and approve it for printing.'));
    approveHost.appendChild(wrap);
    const err = el('p', 'rs-error');
    err.setAttribute('role', 'alert');
    approveHost.appendChild(err);
    box.addEventListener('change', async () => {
      if (!box.checked) { box.checked = approved; return; } // approval is withdrawn by changing options
      box.disabled = true;
      try {
        if (simulate) st.res = { ...st.res, status: 'APPROVED' };
        else st.res = await json('/' + encodeURIComponent(st.res.id) + '/approve-proof', { method: 'POST' });
        emitUpdated();
        renderApprove();
        renderOrder();
      } catch (e) { err.textContent = e.message; box.checked = false; box.disabled = false; }
    });
  }

  // ── 5. shipping ────────────────────────────────────────────────────────────
  let offPick = null;
  async function renderShipping() {
    shipHost.innerHTML = '';
    if (offPick) { offPick(); offPick = null; }
    const stage = el('div', 'rs-ship');
    shipHost.appendChild(stage);
    try {
      if (!ctx.mountWidget || !ctx.bus) throw new Error('no host support');
      offPick = ctx.bus.on('address.picked', p => {
        st.addressId = p && p.id;
        const country = p && p.country;
        renderOrder();
        if (country && country !== st.country) { st.country = country; if (st.res.status !== 'DRAFT') fetchQuote(); }
      });
      await ctx.mountWidget('shippingAddresses', stage, { selectable: true, title: '' });
    } catch (e) {
      stage.innerHTML = '';
      stage.appendChild(el('p', 'rs-error', 'Your addresses are not available right now.'));
    }
  }

  // ── 6. order ───────────────────────────────────────────────────────────────
  function renderOrder(done) {
    orderHost.innerHTML = '';
    st.orderBtn = null;
    st.done = !!done;
    if (done) {
      refreshFoot();
      const p = el('p', 'rs-success', done);
      p.setAttribute('role', 'status');
      orderHost.appendChild(p);
      const a = el('a', 'rs-btn', 'See my orders');
      a.href = ordersUrl;
      orderHost.appendChild(a);
      return;
    }
    const approved = st.res.status === 'APPROVED' || st.res.status === 'ORDERED';
    const missing = [];
    if (!st.quote) missing.push('a price');
    if (!approved) missing.push('proof approval');
    if (!st.addressId && !simulate) missing.push('a shipping address');
    const err = el('p', 'rs-error');
    err.setAttribute('role', 'alert');
    // With a basket (orderOnly), "Add to basket" is the primary action and the single-product order is "Buy now".
    const basketOn = orderOnly && !(cfg.basket === false || cfg.basket === 'false');
    const btn = el('button', basketOn ? 'rs-btn' : 'rs-btn rs-btn-primary', basketOn ? 'Buy now' : !st.quote ? 'Order'
      : dueOf(st.quote) > 0 ? `Order for ${money(dueOf(st.quote), st.quote.currency)}` : 'Order with print credit');
    btn.type = 'button';
    btn.disabled = missing.length > 0;
    if (stepper && !orderOnly) { btn.hidden = true; st.orderBtn = btn; }
    const addMissing = missing.filter(m => m !== 'a shipping address');
    if (basketOn && !addMissing.length && missing.length) orderHost.appendChild(el('p', 'rs-note', 'To buy now, still needed: ' + missing.join(', ') + '.'));
    else if (missing.length) orderHost.appendChild(el('p', 'rs-note', 'Still needed: ' + (basketOn ? addMissing : missing).join(', ') + '.'));
    let addBtn = null;
    const toast = el('div', 'rs-toast');
    toast.setAttribute('role', 'status');
    toast.setAttribute('aria-live', 'polite');
    if (basketOn) {
      const unit = st.quote && st.quote.lineTotal != null ? st.quote.lineTotal : st.quote ? dueOf(st.quote) : null;
      addBtn = el('button', 'rs-btn rs-btn-primary', unit != null ? `Add to basket · ${money(unit, st.quote.currency)}` : 'Add to basket');
      addBtn.type = 'button';
      addBtn.disabled = addMissing.length > 0;
      addBtn.addEventListener('click', async () => {
        addBtn.disabled = true;
        err.textContent = '';
        toast.replaceChildren();
        const name = st.res.name || st.res.templateName || 'Product';
        const qty = st.quote.quantity || Number(st.res.options.quantity) || 1;
        // A basket line takes only the options picked at order; the rest belong to the approved design.
        const lineOptions = {};
        for (const k of ['size', 'colour', 'rush']) {
          if (st.res.options && st.res.options[k] != null && st.res.options[k] !== '') lineOptions[k] = st.res.options[k];
        }
        try {
          let count = null;
          if (!simulate) {
            const r = await fetch('/api/client/basket/lines', { method: 'POST', headers: HEADERS,
              body: JSON.stringify({ resourceId: st.res.id, quantity: qty, options: lineOptions }) });
            const b = await r.json().catch(() => ({}));
            if (!r.ok) throw new Error(b.message || 'Could not add this to your basket. Please try again.');
            count = b.counts ? b.counts.active : null;
            if (ctx.bus) ctx.bus.emit('basket.changed', { count, source: 'resourceStudio' });
          }
          toast.append(el('span', null, `${name} × ${qty} ${simulate ? 'would be added (preview, nothing was sent)' : 'added to your basket'}`));
          const view = el('button', 'rs-link', 'View basket');
          view.type = 'button';
          view.addEventListener('click', () => { if (ctx.bus) ctx.bus.emit('basket.open', {}); });
          toast.appendChild(view);
        } catch (e) {
          err.textContent = e.message;
        }
        addBtn.disabled = false;
      });
    }
    btn.addEventListener('click', async () => {
      btn.disabled = true;
      refreshFoot();
      err.textContent = '';
      try {
        if (!simulate && st.quote.expiresAt && new Date(st.quote.expiresAt).getTime() < Date.now()) {
          await fetchQuote();
          err.textContent = 'Your price had expired, so we refreshed it. Please check it and order again.';
          return;
        }
        if (!simulate) {
          await json('/' + encodeURIComponent(st.res.id) + '/order', { method: 'POST',
            body: JSON.stringify({ quoteId: st.quote.id, shippingAddressId: st.addressId, idempotencyKey: st.orderKey }) });
          st.res = await json('/' + encodeURIComponent(st.res.id));
        } else {
          st.res = { ...st.res, status: 'ORDERED' };
        }
        emitUpdated();
        if (ctx.bus) ctx.bus.emit('order.placed', { resourceId: st.res.id, simulated: simulate });
        renderApprove();
        renderOrder(simulate ? 'Sample order placed (nothing was sent).'
          : 'Thank you, your order is in. We hold it for one hour in case you change your mind, and you can cancel it from your orders until then.');
      } catch (e) {
        err.textContent = e.message;
        btn.disabled = false;
        refreshFoot();
      }
    });
    if (addBtn) {
      const row = el('div', 'rs-actions-row');
      row.append(addBtn, btn);
      orderHost.append(err, row, toast);
    }
    else orderHost.append(err, btn);
    refreshFoot();
  }

  // ── open ───────────────────────────────────────────────────────────────────
  const assetId = typeof cfg.assetId === 'string' ? cfg.assetId : '';
  const templateId = typeof cfg.templateId === 'string' ? cfg.templateId : '';
  const resourceId = typeof cfg.resourceId === 'string' ? cfg.resourceId : '';
  if (ctx.bus && (listen || !(resourceId || (assetId && templateId)))) {
    ctx.bus.on('template.picked', p => { if (p && p.assetId && p.templateId) start(p.assetId, p.templateId, ''); });
  }
  if (resourceId || (assetId && templateId)) {
    await start(assetId, templateId, resourceId);
  } else {
    body.appendChild(el('p', 'rs-note', 'Pick a template to start.'));
  }
}
