// Resource studio: put one of the client's designs on a print template and order it.
//   options -> proof image -> one price -> approve the proof -> shipping address -> Order
// Opened by config (assetId + templateId, or resourceId), by bus `template.picked` (from
// dashboardCatalog), or into the asset drawer through ctx.mountWidget. Backed by
// /api/client/resources; the shipping step mounts the shippingAddresses widget (selectable) and
// listens for bus `address.picked`. Emits bus `resource.updated` and `order.placed`.
// With config.stepper (the host drawers set it) the same sections read as four steps:
// 1 Pick (the product), 2 Preview (the proof), 3 Options, 4 Order (price, approval, address, order),
// with a sticky footer holding the price and the one primary action; config.startStep picks the first one. Logic and endpoints are the same.
// The price shown is one figure (shipping and tax included); no partner is ever named.
// Simulate mode (admin preview) makes a fake resource, quote and order and sends nothing.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };
const OPTION_LISTS = [['size', 'sizes', 'Size'], ['stock', 'stocks', 'Paper / material'], ['colour', 'colours', 'Colour']];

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

  container.classList.add('rs-panel');
  if (stepper) container.classList.add('rs-stepper');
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
      if (simulate) st.res = fakeResource(assetId, templateId);
      else if (resourceId) st.res = await json('/' + encodeURIComponent(resourceId));
      else st.res = await json('', { method: 'POST', body: JSON.stringify({ assetId, templateId }) });
    } catch (e) {
      if (my === gen) showError(e.message);
      return;
    }
    if (my !== gen) return;
    emitUpdated();
    build();
    await refreshProof();
  }

  function showError(msg) {
    body.innerHTML = '';
    const p = el('p', 'rs-error', msg);
    p.setAttribute('role', 'alert');
    body.appendChild(p);
  }

  // ── layout ─────────────────────────────────────────────────────────────────
  let optsHost, proofHost, priceHost, approveHost, shipHost, orderHost;
  function build() {
    body.innerHTML = '';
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
    if (stepper) {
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
    if (!stepper || !foot) return;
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
  function renderOptions() {
    optsHost.innerHTML = '';
    const choices = st.res.optionChoices || {};
    const form = el('div', 'rs-fields');
    const inputs = {};
    OPTION_LISTS.forEach(([key, list, label]) => {
      const items = choices[list];
      if (!items || !items.length) return;
      const wrap = el('label', 'rs-field');
      wrap.appendChild(el('span', 'rs-field-label', label));
      const sel = el('select', 'rs-select');
      items.forEach(i => sel.appendChild(new Option(i.label || i.key, i.key)));
      sel.value = st.res.options[key] || items[0].key;
      wrap.appendChild(sel);
      form.appendChild(wrap);
      inputs[key] = sel;
    });
    const tiers = choices.quantityTiers;
    const qWrap = el('label', 'rs-field');
    qWrap.appendChild(el('span', 'rs-field-label', 'Quantity'));
    let qty;
    if (tiers && tiers.length) {
      qty = el('select', 'rs-select');
      tiers.forEach(t => qty.appendChild(new Option(String(t), String(t))));
      qty.value = String(st.res.options.quantity || tiers[0]);
    } else {
      qty = el('input', 'rs-input');
      qty.type = 'number';
      qty.min = '1';
      qty.step = '1';
      qty.value = String(st.res.options.quantity || 1);
    }
    qWrap.appendChild(qty);
    form.appendChild(qWrap);
    optsHost.appendChild(form);
    const err = el('p', 'rs-error');
    err.setAttribute('role', 'alert');
    const go = el('button', 'outcome-btn-inline rs-btn rs-btn-primary', 'Update proof');
    go.type = 'button';
    go.addEventListener('click', async () => {
      const options = {};
      Object.keys(inputs).forEach(k => { options[k] = inputs[k].value; });
      options.quantity = Number(qty.value);
      if (!Number.isInteger(options.quantity) || options.quantity < 1) { err.textContent = 'Quantity must be a whole number, 1 or more.'; return; }
      err.textContent = '';
      go.disabled = true;
      try {
        if (simulate) st.res = { ...st.res, options, status: 'DRAFT' };
        else st.res = await json('/' + encodeURIComponent(st.res.id), { method: 'PATCH', body: JSON.stringify(options) });
        st.quote = null;
        st.orderKey = null;
        emitUpdated();
        renderPrice(); renderApprove(); renderOrder();
        if (stepper) gotoStep(1);
        await refreshProof();
      } catch (e) { err.textContent = e.message; }
      go.disabled = false;
    });
    optsHost.append(err, go);
    if (st.res.status === 'ORDERED') {
      optsHost.querySelectorAll('select,input,button').forEach(n => { n.disabled = true; });
      optsHost.appendChild(el('p', 'rs-note', 'This item was ordered, so its options are locked. You can order it again below.'));
    }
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
    priceHost.innerHTML = '';
    priceHost.appendChild(el('p', 'rs-note', 'Working out your price…'));
    try {
      if (simulate) {
        const q = Number(st.res.options.quantity || 25);
        const total = 8 + q * 0.5;
        st.quote = { id: 'sim-quote', total, currency: 'USD', expiresAt: new Date(Date.now() + 30 * 60000).toISOString(), quantity: q,
          freeUnits: 0, credit: Math.min(5, total), due: Math.max(0, total - 5) };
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

  function renderPrice(error) {
    priceHost.innerHTML = '';
    refreshFoot();
    if (error) {
      const p = el('p', 'rs-error', error);
      p.setAttribute('role', 'alert');
      priceHost.appendChild(p);
      return;
    }
    if (!st.quote) { priceHost.appendChild(el('p', 'rs-note', 'Your price appears once the proof is ready.')); return; }
    const q = st.quote;
    const credit = Number(q.credit) || 0;
    priceHost.appendChild(el('div', 'rs-price', money(dueOf(q), q.currency)));
    if (q.freeUnits > 0) {
      priceHost.appendChild(el('p', 'rs-perk', `${q.freeUnits} of these ${q.freeUnits === 1 ? 'is' : 'are'} included free with your plan.`));
    }
    if (credit > 0) {
      priceHost.appendChild(el('p', 'rs-perk', `${money(credit, q.currency)} paid from your print credit (total ${money(q.total, q.currency)}).`));
    }
    priceHost.appendChild(el('p', 'rs-note', `${q.quantity} ${q.quantity === 1 ? 'item' : 'items'}, shipping and tax included. This price is held for 30 minutes.`));
  }

  // ── 4. approve ─────────────────────────────────────────────────────────────
  function renderApprove() {
    approveHost.innerHTML = '';
    const approved = st.res.status === 'APPROVED' || st.res.status === 'ORDERED';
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
    const btn = el('button', 'rs-btn rs-btn-primary', !st.quote ? 'Order'
      : dueOf(st.quote) > 0 ? `Order for ${money(dueOf(st.quote), st.quote.currency)}` : 'Order with print credit');
    btn.type = 'button';
    btn.disabled = missing.length > 0;
    if (stepper) { btn.hidden = true; st.orderBtn = btn; }
    if (missing.length) orderHost.appendChild(el('p', 'rs-note', 'Still needed: ' + missing.join(', ') + '.'));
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
    orderHost.append(err, btn);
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
