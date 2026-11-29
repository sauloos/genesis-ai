// The client's print orders (GET /api/client/orders): status, tracking link, cancel while the
// order is still in its hold, and Reorder (fresh quote at today's price, then one confirm).
// Never shows a print partner. Refreshes on bus `order.placed`. Simulate mode uses sample orders
// and fake cancel/reorder: nothing is sent.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const STATUS = {
  ORDERED: 'Order received',
  SENT_TO_PARTNER: 'Being prepared',
  IN_PRODUCTION: 'In production',
  SHIPPED: 'Shipped',
  DELIVERED: 'Delivered',
  CANCELLED: 'Cancelled',
};

const money = (n, cur) => {
  try { return new Intl.NumberFormat(undefined, { style: 'currency', currency: cur || 'USD' }).format(Number(n)); }
  catch (_) { return `${n} ${cur || ''}`.trim(); }
};
const when = iso => { try { return new Date(iso).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }); } catch (_) { return ''; } };
const key = () => (window.crypto && crypto.randomUUID ? crypto.randomUUID() : 'k' + Date.now() + Math.random().toString(16).slice(2));

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

function sampleOrders() {
  const soon = new Date(Date.now() + 40 * 60000).toISOString();
  return [
    { id: 'sim-1', status: 'ORDERED', currency: 'USD', total: 38.5, shipping: 6, createdAt: new Date().toISOString(), holdUntil: soon,
      cancellable: true, lines: [{ resourceId: 'r1', quantity: 100, unitPrice: 0.33, lineTotal: 32.5, status: 'ORDERED' }] },
    { id: 'sim-2', status: 'SHIPPED', currency: 'USD', total: 61, shipping: 9, createdAt: new Date(Date.now() - 6 * 86400000).toISOString(),
      holdUntil: null, cancellable: false,
      lines: [{ resourceId: 'r2', quantity: 25, unitPrice: 2.08, lineTotal: 52, status: 'SHIPPED',
        trackingNumber: 'SIM123', trackingUrl: 'https://example.com/track/SIM123', carrier: 'Sample Post' }] },
  ];
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const simulate = !!ctx.simulate;
  const title = typeof cfg.title === 'string' ? cfg.title : 'Your orders';
  const emptyText = typeof cfg.emptyText === 'string' && cfg.emptyText ? cfg.emptyText : 'You have not ordered anything yet.';
  const showReorder = !(cfg.showReorder === false || cfg.showReorder === 'false');

  container.classList.add('ord-panel');
  container.innerHTML = '';
  if (title) container.appendChild(el('div', 'ord-label', title));
  const status = el('p', 'ord-status', 'Loading…');
  status.setAttribute('role', 'status');
  const list = el('div', 'ord-list');
  container.append(status, list);

  let orders = [];
  let addresses = null;

  async function api(path, init) {
    const res = await fetch('/api/client' + path, { headers: HEADERS, ...init });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(body.message || 'Something went wrong. Please try again.');
    return body;
  }

  async function load() {
    if (simulate) { orders = sampleOrders(); status.textContent = ''; render(); return; }
    try {
      orders = await api('/orders');
      status.textContent = '';
    } catch (e) {
      status.textContent = 'Could not load your orders right now.';
      return;
    }
    render();
  }

  function render() {
    list.innerHTML = '';
    if (!orders.length) { status.textContent = emptyText; return; }
    if (status.textContent === emptyText) status.textContent = '';
    orders.forEach(o => list.appendChild(card(o)));
  }

  function card(o) {
    const c = el('article', 'ord-card');
    const head = el('div', 'ord-head');
    head.appendChild(el('span', 'ord-date', when(o.createdAt)));
    const badge = el('span', 'ord-badge ord-badge-' + String(o.status).toLowerCase().replace(/_/g, '-'), STATUS[o.status] || o.status);
    head.appendChild(badge);
    c.appendChild(head);
    (o.lines || []).forEach(l => {
      const row = el('div', 'ord-line');
      row.appendChild(el('span', 'ord-line-main', `${l.quantity} × ${money(l.unitPrice, o.currency)}`));
      row.appendChild(el('span', 'ord-line-total', money(l.lineTotal, o.currency)));
      c.appendChild(row);
      if (l.trackingUrl || l.trackingNumber) {
        const t = el('div', 'ord-track');
        if (l.trackingUrl && /^https?:\/\//i.test(l.trackingUrl)) {
          const a = el('a', 'ord-link', 'Track parcel' + (l.trackingNumber ? ` (${l.trackingNumber})` : ''));
          a.href = l.trackingUrl;
          a.target = '_blank';
          a.rel = 'noopener noreferrer';
          t.appendChild(a);
        } else {
          t.textContent = 'Tracking: ' + l.trackingNumber;
        }
        if (l.carrier) t.appendChild(el('span', 'ord-carrier', ' · ' + l.carrier));
        c.appendChild(t);
      }
    });
    const foot = el('div', 'ord-foot');
    foot.appendChild(el('span', 'ord-total', 'Total ' + money(o.total, o.currency)));
    const actions = el('div', 'ord-actions');
    if (o.cancellable) {
      const cancel = el('button', 'ord-btn ord-btn-danger', 'Cancel order');
      cancel.type = 'button';
      cancel.addEventListener('click', () => cancelOrder(o, cancel));
      actions.appendChild(cancel);
      if (o.holdUntil) foot.appendChild(el('span', 'ord-hold', 'You can cancel until ' + new Date(o.holdUntil).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })));
    }
    if (showReorder && o.status !== 'CANCELLED') {
      const re = el('button', 'ord-btn', 'Reorder');
      re.type = 'button';
      re.addEventListener('click', () => startReorder(o, c));
      actions.appendChild(re);
    }
    foot.appendChild(actions);
    c.appendChild(foot);
    return c;
  }

  async function cancelOrder(o, btn) {
    if (!window.confirm('Cancel this order? You will be refunded.')) return;
    btn.disabled = true;
    try {
      if (simulate) {
        orders = orders.map(x => (x.id === o.id ? { ...x, status: 'CANCELLED', cancellable: false } : x));
      } else {
        const updated = await api('/orders/' + encodeURIComponent(o.id) + '/cancel', { method: 'POST' });
        orders = orders.map(x => (x.id === o.id ? updated : x));
      }
      render();
    } catch (e) {
      btn.disabled = false;
      status.textContent = e.message;
    }
  }

  async function startReorder(o, cardEl) {
    const old = cardEl.querySelector('.ord-reorder');
    if (old) old.remove();
    const box = el('div', 'ord-reorder');
    box.appendChild(el('p', 'ord-status', 'Getting today\'s price…'));
    cardEl.appendChild(box);
    try {
      let quotes;
      if (simulate) {
        quotes = [{ id: 'sim-q', total: o.total, currency: o.currency, shipping: o.shipping, lines: o.lines }];
        addresses = [{ id: 'sim-a', label: 'Office', name: 'Sample Client', line1: '1 Example Street' }];
      } else {
        quotes = await api('/orders/' + encodeURIComponent(o.id) + '/reorder', { method: 'POST' });
        if (!addresses) addresses = await api('/shipping-addresses');
      }
      box.innerHTML = '';
      if (!addresses.length) {
        box.appendChild(el('p', 'ord-status', 'Add a shipping address first, then reorder.'));
        return;
      }
      const sum = quotes.reduce((s, q) => s + Number(q.total), 0);
      box.appendChild(el('p', 'ord-reorder-price', `Reorder total today: ${money(sum, quotes[0].currency)}, shipping included.`));
      const label = el('label', 'ord-field');
      label.appendChild(el('span', 'ord-field-label', 'Ship to'));
      const sel = el('select', 'ord-select');
      addresses.forEach(a => sel.appendChild(new Option(`${a.label || a.name}, ${a.line1}`, a.id)));
      const def = addresses.find(a => a.defaultAddress);
      if (def) sel.value = def.id;
      label.appendChild(sel);
      const err = el('p', 'ord-error');
      err.setAttribute('role', 'alert');
      const go = el('button', 'ord-btn ord-btn-primary', 'Place reorder');
      go.type = 'button';
      go.addEventListener('click', async () => {
        go.disabled = true;
        err.textContent = '';
        try {
          for (const q of quotes) {
            if (simulate) continue;
            await api('/orders', { method: 'POST', body: JSON.stringify({ quoteId: q.id, proofApproved: true, idempotencyKey: key(), shippingAddressId: sel.value }) });
          }
          if (ctx.bus) ctx.bus.emit('order.placed', { reorderOf: o.id, simulated: simulate });
          box.innerHTML = '';
          box.appendChild(el('p', 'ord-status', simulate ? 'Sample reorder placed (nothing was sent).' : 'Reorder placed. You can cancel it for the next hour.'));
          await load();
        } catch (e) {
          err.textContent = e.message;
          go.disabled = false;
        }
      });
      box.append(label, err, go);
    } catch (e) {
      box.innerHTML = '';
      box.appendChild(el('p', 'ord-error', e.message));
    }
  }

  if (ctx.bus) ctx.bus.on('order.placed', p => { if (!p || !p.reorderOf) load(); });
  await load();
}
