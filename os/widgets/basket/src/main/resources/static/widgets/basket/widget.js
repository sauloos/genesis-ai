// Basket: a button for the app shell header (basket icon + count of products) that opens the basket
// drawer through ctx.panel. The drawer lists the lines by parcel (quantity stepper, free-from-kit and
// print-credit tags, proof state, Save for later / Remove), a "Saved for later" section and a footer
// with the subtotal and Checkout. Backed by /api/client/basket (see api.js).
// Bus: emits `basket.changed` {count, source:'basket'} after every change it makes; reloads when
// another widget emits it (myProducts' Add to basket); answers `basket.open`. "Approve proof" emits
// `product.open` {id} (myProducts opens that product), else goes to config.productsUrl?open=<id>.
// Simulate mode (admin preview) shows a sample basket and sends nothing.
import { createApi, money } from './api.js';

const HEADERS = { 'X-Api-Key': 'genesis-ai-key' };
const BAG = '<path d="M5 8h14l-1 12H6L5 8z"/><path d="M9 8V6a3 3 0 0 1 6 0v2"/>';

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

export function mount(container, widget, ctx) {
  ctx = ctx || {};
  let cfg = (widget && widget.config) || {};
  if (typeof cfg === 'string') { try { cfg = JSON.parse(cfg) || {}; } catch (_) { cfg = {}; } }
  const simulate = !!ctx.simulate;
  const checkoutUrl = cfg.checkoutUrl || '/live/checkout';
  const productsUrl = cfg.productsUrl || '/live/home';
  const api = createApi(simulate);

  container.classList.add('bk-root');
  let basket = null;
  let drawer = null;       // { body, title, cleanup } while the drawer is open
  let errorText = '';
  const pending = new Set();
  const images = new Map(); // url -> object URL

  // ── Header button ───────────────────────────────────────────────────────────
  const trigger = button('', 'bk-trigger');
  trigger.setAttribute('aria-haspopup', 'dialog');
  const icon = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  icon.setAttribute('viewBox', '0 0 24 24');
  icon.setAttribute('aria-hidden', 'true');
  icon.classList.add('bk-icon');
  icon.innerHTML = BAG;
  const badge = el('span', 'bk-badge');
  badge.setAttribute('aria-hidden', 'true');
  const live = el('span', 'bk-sr');
  live.setAttribute('role', 'status');
  live.setAttribute('aria-live', 'polite');
  trigger.append(icon, badge);
  container.append(trigger, live);

  const count = () => (basket && basket.counts ? Number(basket.counts.active) || 0 : 0);
  function paintBadge(announce) {
    const n = count();
    badge.textContent = n > 99 ? '99+' : String(n);
    badge.hidden = n === 0;
    trigger.setAttribute('aria-label', n ? `Basket, ${plural(n, 'product', 'products')}` : 'Basket, empty');
    if (announce) live.textContent = n ? `Basket: ${plural(n, 'product', 'products')}` : 'Basket is empty';
  }
  paintBadge();

  function changed() {
    paintBadge(true);
    if (ctx.bus) ctx.bus.emit('basket.changed', { count: count(), source: 'basket' });
  }

  async function load() {
    try {
      basket = await api.get();
      errorText = '';
    } catch (e) {
      if (e.status === 401 || e.status === 404) return; // signed out, or no basket here: stay quiet
      errorText = 'Could not load your basket.';
    }
    paintBadge(false);
    if (drawer) renderDrawer();
  }

  // ── Images need the key header, so they are fetched once per URL ────────────
  function paint(box, url, alt) {
    box.replaceChildren();
    if (!url) { box.appendChild(el('span', 'bk-thumb-empty', (alt || '?').charAt(0).toUpperCase())); return; }
    const show = src => { const img = el('img'); img.alt = ''; img.src = src; box.replaceChildren(img); };
    if (images.has(url)) { show(images.get(url)); return; }
    fetch(url, { headers: HEADERS, credentials: 'same-origin' })
      .then(r => (r.ok ? r.blob() : Promise.reject(new Error('image'))))
      .then(b => { const u = URL.createObjectURL(b); images.set(url, u); if (box.isConnected) show(u); })
      .catch(() => box.appendChild(el('span', 'bk-thumb-empty', (alt || '?').charAt(0).toUpperCase())));
  }

  // ── Changes ─────────────────────────────────────────────────────────────────
  async function change(lineId, work) {
    if (pending.has(lineId)) return;
    pending.add(lineId);
    errorText = '';
    try {
      basket = await work();
      changed();
    } catch (e) {
      errorText = e.message || 'Something went wrong. Please try again.';
    } finally {
      pending.delete(lineId);
      renderDrawer();
    }
  }
  const setQuantity = (l, q) => {
    const next = Math.max(l.minQuantity || 1, Math.floor(q) || 0);
    if (next === l.quantity) { renderDrawer(); return; }
    change(l.id, () => api.patch(l.id, { quantity: next }));
  };

  function approveProof(l) {
    if (simulate) return;
    const e = { id: l.resourceId, handled: false };
    if (ctx.bus) ctx.bus.emit('product.open', e);
    if (!e.handled) location.href = `${productsUrl}${productsUrl.includes('?') ? '&' : '?'}open=${encodeURIComponent(l.resourceId)}`;
  }

  // ── Drawer ──────────────────────────────────────────────────────────────────
  function openDrawer() {
    if (!ctx.panel) return;
    load();
    ctx.panel.open({
      title: 'Your basket',
      mount: body => {
        drawer = { body };
        renderDrawer();
        return () => { drawer = null; };
      },
    });
  }
  trigger.addEventListener('click', openDrawer);

  function setTitle() {
    const head = drawer.body.closest('.gw-panel');
    const h = head && head.querySelector('.gw-panel-title');
    if (!h) return;
    const n = count();
    h.textContent = n ? `Your basket · ${plural(n, 'product', 'products')}` : 'Your basket';
  }

  function renderDrawer() {
    if (!drawer) return;
    const body = drawer.body;
    const active = document.activeElement;
    const inside = active && body.contains(active) ? active : null;
    const keepKey = inside ? inside.getAttribute('data-key') : null;
    const keepLine = inside && inside.closest('[data-line]') ? inside.closest('[data-line]').getAttribute('data-line') : null;
    setTitle();
    const root = el('div', 'bk-drawer');
    if (errorText) {
      const p = el('p', 'bk-error', errorText);
      p.setAttribute('role', 'alert');
      root.appendChild(p);
    }
    if (!basket) {
      root.appendChild(el('p', 'bk-muted', errorText ? '' : 'Loading your basket…'));
    } else {
      const lines = basket.lines || [];
      const active_ = lines.filter(l => !l.savedForLater);
      const saved = lines.filter(l => l.savedForLater);
      if (!active_.length) {
        const empty = el('div', 'bk-empty');
        empty.append(el('p', 'bk-empty-title', 'Your basket is empty'),
          el('p', 'bk-muted', 'Open a product in My products and choose "Add to basket" to start an order.'));
        root.appendChild(empty);
      }
      const parcels = new Map();
      active_.forEach(l => {
        const k = l.parcelKey || 'p';
        if (!parcels.has(k)) parcels.set(k, { label: l.parcelLabel, eta: l.etaLabel, lines: [] });
        parcels.get(k).lines.push(l);
      });
      const list = el('div', 'bk-parcels');
      list.setAttribute('data-busy', 'off'); // steppers are quick edits, not a veil-worthy wait
      parcels.forEach(p => {
        const sec = el('section', 'bk-parcel');
        sec.appendChild(el('h3', 'bk-parcel-title', [p.label, p.eta].filter(Boolean).join(' · ')));
        p.lines.forEach(l => sec.appendChild(lineRow(l, false)));
        list.appendChild(sec);
      });
      root.appendChild(list);
      if (saved.length) {
        const sec = el('section', 'bk-parcel bk-saved');
        sec.setAttribute('data-busy', 'off');
        sec.appendChild(el('h3', 'bk-parcel-title', `Saved for later · ${saved.length}`));
        saved.forEach(l => sec.appendChild(lineRow(l, true)));
        root.appendChild(sec);
      }
      if (active_.length) root.appendChild(footer(active_));
    }
    body.replaceChildren(root);
    if (keepKey) {
      const row = keepLine ? body.querySelector(`[data-line="${keepLine}"]`) : body;
      const target = row && row.querySelector(`[data-key="${keepKey}"]`);
      if (target && !target.disabled) target.focus({ preventScroll: true });
    }
  }

  function lineRow(l, isSaved) {
    const busy = pending.has(l.id);
    const row = el('article', 'bk-line');
    row.setAttribute('data-line', l.id);
    if (busy) row.setAttribute('aria-busy', 'true');
    const thumb = el('div', 'bk-thumb');
    paint(thumb, l.thumbnailUrl, l.title);
    const main = el('div', 'bk-line-main');
    const top = el('div', 'bk-line-top');
    top.append(el('h4', 'bk-line-title', l.title), el('span', 'bk-price', money(l.lineTotal, basket.currency)));
    main.appendChild(top);
    if (l.optionsSummary) main.appendChild(el('p', 'bk-muted', l.optionsSummary));

    const tags = el('div', 'bk-tags');
    if (l.freeQty > 0) tags.appendChild(el('span', 'bk-tag bk-tag-ok', `${l.freeQty} free from your kit`));
    const credit = Number(l.creditCovered) || 0;
    if (credit > 0) tags.appendChild(el('span', 'bk-tag bk-tag-ok',
      credit >= Number(l.lineTotal) ? 'Paid with print credit' : `${money(credit, basket.currency)} from print credit`));
    if (tags.childElementCount) main.appendChild(tags);

    const proof = el('div', 'bk-proof');
    if (l.proof === 'APPROVED') {
      proof.appendChild(el('span', 'bk-proof-ok', 'Proof approved'));
    } else {
      const link = button('Approve proof', 'bk-link', () => approveProof(l));
      link.setAttribute('data-key', 'approve');
      proof.appendChild(link);
      if (l.proofReason) proof.appendChild(el('span', 'bk-muted', l.proofReason));
    }
    main.appendChild(proof);

    const actions = el('div', 'bk-actions');
    if (!isSaved) {
      const min = l.minQuantity || 1;
      const step = el('div', 'bk-stepper');
      step.setAttribute('role', 'group');
      step.setAttribute('aria-label', `Quantity of ${l.title}`);
      const minus = button('−', 'bk-step-btn', () => setQuantity(l, l.quantity - 1));
      minus.setAttribute('aria-label', 'One fewer');
      minus.setAttribute('data-key', 'minus');
      minus.disabled = busy || l.quantity <= min;
      const input = el('input', 'bk-qty');
      input.type = 'number';
      input.min = String(min);
      input.step = '1';
      input.inputMode = 'numeric';
      input.value = String(l.quantity);
      input.disabled = busy;
      input.setAttribute('aria-label', `${l.title} quantity`);
      input.setAttribute('data-key', 'qty');
      input.addEventListener('change', () => setQuantity(l, Number(input.value)));
      const plus = button('+', 'bk-step-btn', () => setQuantity(l, l.quantity + 1));
      plus.setAttribute('aria-label', 'One more');
      plus.setAttribute('data-key', 'plus');
      plus.disabled = busy;
      step.append(minus, input, plus);
      actions.appendChild(step);
      if (min > 1) main.appendChild(el('p', 'bk-muted', `Minimum order ${min}.`));
    } else {
      actions.appendChild(el('span', 'bk-muted', `${l.quantity} ${l.quantity === 1 ? 'item' : 'items'}`));
    }
    const mv = button(isSaved ? 'Move to basket' : 'Save for later', 'bk-link',
      () => change(l.id, () => api.patch(l.id, { savedForLater: !isSaved })));
    mv.setAttribute('data-key', 'move');
    mv.disabled = busy;
    const rm = button('Remove', 'bk-link bk-link-quiet', () => change(l.id, () => api.remove(l.id)));
    rm.setAttribute('data-key', 'remove');
    rm.disabled = busy;
    actions.append(mv, rm);
    main.appendChild(actions);
    row.append(thumb, main);
    return row;
  }

  function footer(active_) {
    const foot = el('footer', 'bk-footer');
    const sub = el('div', 'bk-subtotal');
    sub.append(el('span', null, 'Subtotal'), el('strong', null, money(basket.subtotal, basket.currency)));
    foot.appendChild(sub);
    foot.appendChild(el('p', 'bk-muted', 'Shipping and tax are worked out at checkout from your address.'));
    const blockers = basket.blockers || [];
    if (blockers.length) {
      const note = el('p', 'bk-blocker', blockers.length === 1
        ? 'One product needs its proof approved before you can check out.'
        : `${blockers.length} products need their proofs approved before you can check out.`);
      note.setAttribute('role', 'status');
      foot.appendChild(note);
    }
    const go = button('Checkout', 'bk-btn bk-btn-primary', () => {
      if (simulate) return;
      location.href = checkoutUrl;
    });
    go.disabled = !basket.canCheckout || !active_.length;
    foot.appendChild(go);
    return foot;
  }

  // ── Bus ─────────────────────────────────────────────────────────────────────
  const offs = [];
  if (ctx.bus) {
    offs.push(ctx.bus.on('basket.changed', e => {
      if (e && e.source === 'basket') return;
      load().then(() => paintBadge(true));
    }));
    offs.push(ctx.bus.on('basket.open', () => openDrawer()));
  }
  load();
  return () => {
    offs.forEach(off => { if (typeof off === 'function') off(); });
    images.forEach(u => URL.revokeObjectURL(u));
    images.clear();
  };
}
