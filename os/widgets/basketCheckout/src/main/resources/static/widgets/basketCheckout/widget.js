// Basket checkout: one page to place the order for everything in the basket.
//   Deliver to (saved addresses; "Add an address" mounts shippingAddresses in the drawer)
//   Delivery (shipping + arrival per parcel) -> Pay with -> Order summary + "Pay $X and place order"
// then the confirmation in the same widget: what was placed, each parcel's progress, next links.
// Backed by /api/client/basket/checkout/** (see api.js). Payment follows the single-product order:
// the server charges print credit and the client's saved card (payment.mode PAID_BY_CREDIT or
// SAVED_CARD), so the widget only confirms. A CLIENT_SECRET answer needs a card step this app has
// no client for yet, so it is reported to the client instead of guessed at.
// Simulate mode (admin preview) shows a sample basket and sends nothing.
import { createApi, money, uuid } from './api.js';

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}
function button(text, cls, onclick) {
  const b = el('button', cls, text);
  b.type = 'button';
  if (onclick) b.addEventListener('click', onclick);
  return b;
}
const plural = (n, one, many) => `${n} ${n === 1 ? one : many}`;
const STEPS = ['Placed', 'Printing', 'Shipped', 'Delivered'];
// How far an order has got, as an index into STEPS.
const STEP_OF = { ORDERED: 0, SENT_TO_PARTNER: 0, IN_PRODUCTION: 1, SHIPPED: 2, DELIVERED: 3 };

function addressLines(a) {
  return [a.name, a.company, a.line1, a.line2, [a.city, a.region, a.postalCode].filter(Boolean).join(', '), a.country].filter(Boolean);
}

export function mount(container, widget, ctx) {
  ctx = ctx || {};
  let cfg = (widget && widget.config) || {};
  if (typeof cfg === 'string') { try { cfg = JSON.parse(cfg) || {}; } catch (_) { cfg = {}; } }
  const simulate = !!ctx.simulate;
  const ordersUrl = cfg.ordersUrl || '/live/orders';
  const productsUrl = cfg.productsUrl || '/live/home';
  const basketUrl = cfg.basketUrl || '/live/home';
  const hasOutcomes = !simulate && Array.isArray(ctx.outcomes) && ctx.outcomes.length > 0;
  const api = createApi(simulate);

  container.classList.add('bc-root');
  const st = { addresses: [], addressId: null, quote: null, quoteAt: 0, key: null, loading: true, quoting: false,
    paying: false, error: '', quoteError: '', placed: null };
  if (ctx.requireCompletion && hasOutcomes) ctx.requireCompletion();

  const live = el('p', 'bc-sr');
  live.setAttribute('role', 'status');
  live.setAttribute('aria-live', 'polite');
  const view = el('div', 'bc-view');
  container.append(live, view);
  let gen = 0;

  // ── Load ────────────────────────────────────────────────────────────────────
  async function start() {
    render();
    try {
      const [basket, addresses] = await Promise.all([api.basket(), api.addresses()]);
      st.addresses = Array.isArray(addresses) ? addresses : [];
      const active = basket && basket.counts ? basket.counts.active : 0;
      if (!active) { st.loading = false; st.empty = true; render(); return; }
      if (basket.canCheckout === false) { st.loading = false; st.blocked = true; render(); return; }
      const pick = st.addresses.find(a => a.defaultAddress) || st.addresses[0];
      st.addressId = pick ? pick.id : null;
      st.loading = false;
      render();
      if (st.addressId) await requote();
    } catch (e) {
      st.loading = false;
      st.error = e.status === 401 ? 'Please sign in again to check out.' : 'Could not load your checkout. Please try again.';
      render();
    }
  }

  async function requote() {
    const my = ++gen;
    st.quote = null; st.quoteError = ''; st.quoting = true;
    render();
    try {
      const q = await api.quote(st.addressId);
      if (my !== gen) return;
      st.quote = q; st.quoteAt = Date.now(); st.key = uuid();
    } catch (e) {
      if (my !== gen) return;
      st.quoteError = e.message;
    }
    st.quoting = false;
    render();
    if (st.quote) live.textContent = `Total ${money(st.quote.total, st.quote.currency)}`;
  }

  async function reloadAddresses(selectId) {
    try {
      st.addresses = await api.addresses();
    } catch (_) { return; }
    const chosen = st.addresses.find(a => a.id === selectId) || st.addresses.find(a => a.id === st.addressId)
      || st.addresses.find(a => a.defaultAddress) || st.addresses[0];
    const next = chosen ? chosen.id : null;
    if (next !== st.addressId || !st.quote) { st.addressId = next; if (next) await requote(); else render(); } else render();
  }

  function addAddress() {
    if (!ctx.panel || !ctx.mountWidget) return;
    let picked = null;
    const off = ctx.bus ? ctx.bus.on('address.picked', e => { if (e && e.id) { picked = e.id; ctx.panel.close(); } }) : null;
    ctx.panel.open({
      title: 'Where should it go?',
      mount: body => { ctx.mountWidget('shippingAddresses', body, { selectable: true, title: '' }); },
      onClose: () => {
        if (typeof off === 'function') off();
        if (simulate && picked && !st.addresses.some(a => a.id === picked)) {
          st.addresses = [...st.addresses, { id: picked, label: 'New address', name: 'Sample Client', line1: '3 New Street', city: 'Austin', region: 'TX', postalCode: '73301', country: 'US' }];
        }
        reloadAddresses(picked);
      },
    });
  }

  // ── Pay ─────────────────────────────────────────────────────────────────────
  async function pay() {
    if (st.paying || !st.quote || !st.addressId) return;
    st.error = '';
    if (!simulate && st.quote.expiresAt && new Date(st.quote.expiresAt).getTime() < Date.now()) {
      await requote();
      st.error = 'Your prices had expired, so we checked them again. Please look them over and place your order.';
      render();
      return;
    }
    st.paying = true;
    render();
    const work = async () => {
      const res = await api.checkout({ quoteId: st.quote.quoteId, idempotencyKey: st.key, shippingAddressId: st.addressId });
      const mode = res.payment && res.payment.mode;
      if (mode === 'CLIENT_SECRET') {
        // Nothing in this app takes a card on the page; never mark such an order as paid.
        const err = new Error('We could not take your payment on this page. Add a card in Settings, then place your order again.');
        err.keepKey = true;
        throw err;
      }
      return res;
    };
    try {
      const res = await (ctx.busy && !simulate ? ctx.busy(work, 'Placing your order') : work());
      st.placed = { orderId: res.orderId, quote: st.quote, status: res.status, holdUntil: res.holdUntil };
      if (ctx.bus) {
        ctx.bus.emit('order.placed', { orderId: res.orderId, simulated: simulate });
        ctx.bus.emit('basket.changed', { count: 0, source: 'basketCheckout' });
      }
      if (ctx.complete && hasOutcomes) ctx.complete();
      st.paying = false;
      render();
      refreshProgress();
    } catch (e) {
      st.paying = false;
      st.error = e.message || 'Your order was not placed. Please try again.';
      render();
    }
  }

  async function refreshProgress() {
    if (!st.placed) return;
    try {
      const status = await api.orderStatus(st.placed.orderId);
      if (status) { st.placed.status = status; render(); }
    } catch (_) { /* the steps stay at Placed */ }
  }

  // ── Render ──────────────────────────────────────────────────────────────────
  function render() {
    const focusKey = document.activeElement && view.contains(document.activeElement) ? document.activeElement.getAttribute('data-key') : null;
    view.replaceChildren(st.placed ? confirmation() : checkoutView());
    if (focusKey) { const t = view.querySelector(`[data-key="${focusKey}"]`); if (t && !t.disabled) t.focus({ preventScroll: true }); }
  }

  function section(title, ...kids) {
    const s = el('section', 'bc-card');
    s.appendChild(el('h3', 'bc-h', title));
    kids.forEach(k => k && s.appendChild(k));
    return s;
  }
  function note(text, cls) {
    const p = el('p', cls || 'bc-muted', text);
    return p;
  }

  function checkoutView() {
    const root = el('div', 'bc-page');
    root.appendChild(el('h2', 'bc-title', 'Checkout'));
    if (st.loading) { root.appendChild(note('Loading your checkout…')); return root; }
    if (st.empty) {
      const box = el('div', 'bc-card bc-center');
      box.append(el('p', 'bc-h', 'Your basket is empty'), note('Add a product to your basket first.'));
      const a = el('a', 'bc-btn', 'Back to My products');
      a.href = basketUrl;
      box.appendChild(a);
      root.appendChild(box);
      return root;
    }
    if (st.blocked) {
      const box = el('div', 'bc-card bc-center');
      box.append(el('p', 'bc-h', 'A proof needs your approval'), note('Approve the proof for each product in your basket, then come back to check out.'));
      const a = el('a', 'bc-btn', 'Back to My products');
      a.href = basketUrl;
      box.appendChild(a);
      root.appendChild(box);
      return root;
    }
    if (st.error && !st.quote && !st.quoting && !st.addresses.length) {
      const p = note(st.error, 'bc-error');
      p.setAttribute('role', 'alert');
      root.appendChild(p);
    }
    const cols = el('div', 'bc-cols');
    const left = el('div', 'bc-col');
    left.append(deliverTo(), delivery(), payWith());
    cols.append(left, summary());
    root.appendChild(cols);
    return root;
  }

  function deliverTo() {
    const list = el('div', 'bc-addresses');
    list.setAttribute('role', 'radiogroup');
    list.setAttribute('aria-label', 'Deliver to');
    st.addresses.forEach(a => {
      const on = a.id === st.addressId;
      const card = button('', 'bc-address' + (on ? ' bc-address-on' : ''), () => {
        if (st.addressId === a.id || st.paying) return;
        st.addressId = a.id;
        requote();
      });
      card.setAttribute('role', 'radio');
      card.setAttribute('aria-checked', String(on));
      card.setAttribute('data-key', 'addr-' + a.id);
      const head = el('span', 'bc-address-head');
      head.append(el('strong', null, a.label || a.name));
      if (a.defaultAddress) head.appendChild(el('span', 'bc-tag', 'Default'));
      card.appendChild(head);
      addressLines(a).forEach(l => card.appendChild(el('span', 'bc-line-text', l)));
      list.appendChild(card);
    });
    const add = button(st.addresses.length ? 'Add another address' : 'Add an address', 'bc-btn', addAddress);
    add.setAttribute('data-key', 'add-address');
    return section('Deliver to', st.addresses.length ? list : note('Add an address so we know where to send your order.'), add);
  }

  function delivery() {
    const q = st.quote;
    let body;
    if (!st.addressId) body = note('Choose an address to see delivery.');
    else if (st.quoting) body = note('Working out delivery…');
    else if (st.quoteError) { body = note(st.quoteError, 'bc-error'); body.setAttribute('role', 'alert'); }
    else if (!q) body = note('Delivery appears once you choose an address.');
    else {
      body = el('div', 'bc-parcels');
      q.parcels.forEach(p => {
        const row = el('div', 'bc-parcel');
        const titles = (p.lineIds || []).map(id => (q.lines.find(l => l.lineId === id) || {}).title).filter(Boolean);
        const info = el('div');
        info.append(el('strong', null, p.label), note(titles.join(', ')), note(p.etaLabel));
        row.append(info, el('strong', 'bc-money', Number(p.shipping) > 0 ? money(p.shipping, q.currency) : 'Free'));
        body.appendChild(row);
      });
    }
    return section('Delivery', body);
  }

  function dueOf(q) { return Number(q.total) || 0; }

  function payWith() {
    const q = st.quote;
    let text = 'Your saved card';
    if (q && dueOf(q) <= 0) text = 'Print credit and your kit cover this order. Nothing to pay.';
    else if (q && q.lines.some(l => l.creditAmount > 0)) text = 'Print credit first, then your saved card';
    return section('Pay with', note(text, 'bc-text'));
  }

  function summary() {
    const aside = el('aside', 'bc-card bc-summary');
    aside.appendChild(el('h3', 'bc-h', 'Order summary'));
    const q = st.quote;
    if (!q) {
      aside.appendChild(note(st.quoting ? 'Updating your prices…' : 'Your total appears once you choose an address.'));
      return aside;
    }
    const lines = el('ul', 'bc-items');
    q.lines.forEach(l => {
      const li = el('li', 'bc-item');
      const name = el('span', null, `${l.title} × ${l.quantity}`);
      li.append(name, el('span', 'bc-money', money(l.lineTotal + (l.freeAmount || 0), q.currency)));
      lines.appendChild(li);
    });
    aside.appendChild(lines);
    const rows = el('dl', 'bc-rows');
    const row = (label, value, cls) => {
      const r = el('div', 'bc-row' + (cls ? ' ' + cls : ''));
      r.append(el('dt', null, label), el('dd', null, value));
      rows.appendChild(r);
    };
    const free = q.lines.reduce((s, l) => s + (Number(l.freeAmount) || 0), 0);
    const credit = q.lines.reduce((s, l) => s + (Number(l.creditAmount) || 0), 0);
    row('Subtotal', money(Number(q.subtotal) + free, q.currency));
    if (free > 0) row('Free from your kit', '−' + money(free, q.currency), 'bc-row-good');
    if (credit > 0) row('Print credit', '−' + money(credit, q.currency), 'bc-row-good');
    row('Shipping', Number(q.shipping) > 0 ? money(q.shipping, q.currency) : 'Free');
    row('Tax', money(q.tax, q.currency));
    row('Total', money(q.total, q.currency), 'bc-row-total');
    aside.appendChild(rows);
    const mins = Math.floor((Date.now() - st.quoteAt) / 60000);
    aside.appendChild(note(mins < 1 ? 'Prices checked just now.' : `Prices checked ${plural(mins, 'minute', 'minutes')} ago.`));
    if (st.error) {
      const p = note(st.error, 'bc-error');
      p.setAttribute('role', 'alert');
      aside.appendChild(p);
    }
    const due = dueOf(q);
    const go = button(st.paying ? 'Placing your order…' : due > 0 ? `Pay ${money(due, q.currency)} and place order` : 'Place order', 'bc-btn bc-btn-primary', pay);
    go.setAttribute('data-key', 'pay');
    go.disabled = st.paying || st.quoting || !st.addressId;
    aside.appendChild(go);
    const mins2 = Number(q.changeWindowMinutes) || 60;
    const win = mins2 % 60 === 0 ? plural(mins2 / 60, 'hour', 'hours') : plural(mins2, 'minute', 'minutes');
    aside.appendChild(note(`You can change or cancel for ${win} after ordering.`));
    return aside;
  }

  function confirmation() {
    const { quote: q, status } = st.placed;
    const root = el('div', 'bc-page bc-done');
    const head = el('div', 'bc-card bc-center');
    const title = el('h2', 'bc-title', `Order placed: ${plural(q.lines.length, 'product', 'products')} in ${plural(q.parcels.length, 'parcel', 'parcels')}`);
    title.setAttribute('tabindex', '-1');
    const until = st.placed.holdUntil ? new Date(st.placed.holdUntil) : null;
    const change = until && !isNaN(until)
      ? ` You can change or cancel until ${until.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.`
      : '';
    head.append(title, note('We have your order and will email you as it moves.' + change));
    root.appendChild(head);
    const reached = STEP_OF[status] == null ? 0 : STEP_OF[status];
    q.parcels.forEach(p => {
      const card = el('section', 'bc-card');
      const titles = (p.lineIds || []).map(id => (q.lines.find(l => l.lineId === id) || {}).title).filter(Boolean);
      card.append(el('h3', 'bc-h', p.label), note(titles.join(', ')));
      const steps = el('ol', 'bc-steps');
      STEPS.forEach((label, i) => {
        const li = el('li', 'bc-step' + (i < reached ? ' bc-step-done' : i === reached ? ' bc-step-now' : ''), label);
        if (i === reached) li.setAttribute('aria-current', 'step');
        steps.appendChild(li);
      });
      card.appendChild(steps);
      root.appendChild(card);
    });
    const actions = el('div', 'bc-actions');
    const orders = el('a', 'bc-btn bc-btn-primary', 'See it in Orders');
    orders.href = ordersUrl;
    const back = hasOutcomes
      ? button('Back to My products', 'bc-btn', () => ctx.onOutcome && ctx.onOutcome('next'))
      : Object.assign(el('a', 'bc-btn', 'Back to My products'), { href: productsUrl });
    actions.append(orders, back);
    root.appendChild(actions);
    queueMicrotask(() => title.focus({ preventScroll: true }));
    return root;
  }

  start();
}
