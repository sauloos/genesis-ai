// The checkout widget's only contact with the server:
//   GET  /api/client/shipping-addresses          (the shippingAddresses widget's API)
//   GET  /api/client/basket                      (is there anything to check out?)
//   POST /api/client/basket/checkout/quote       {shippingAddressId} -> CheckoutQuote
//   POST /api/client/basket/checkout             {quoteId, idempotencyKey, shippingAddressId} -> {orderId, status, payment}
//   GET  /api/client/orders                      (progress of the order just placed)
// Money is a plain number in the quote's currency, as in the resource quote and order APIs.
// Simulate mode answers from a sample basket and sends nothing.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

export const money = (n, currency) => {
  try { return new Intl.NumberFormat(undefined, { style: 'currency', currency: currency || 'USD' }).format(Number(n) || 0); }
  catch (_) { return `${n} ${currency || ''}`.trim(); }
};
export const uuid = () => (window.crypto && crypto.randomUUID ? crypto.randomUUID() : 'k' + Date.now() + Math.random().toString(16).slice(2));

async function call(method, path, body) {
  const res = await fetch(path, { method, headers: HEADERS, credentials: 'same-origin', body: body ? JSON.stringify(body) : undefined });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const err = new Error(data.message || 'Something went wrong. Please try again.');
    err.status = res.status;
    throw err;
  }
  return data;
}

const SAMPLE_ADDRESSES = [
  { id: 'sim-a1', label: 'Office', name: 'Sample Client', line1: '1 Example Street', city: 'Los Angeles', region: 'CA', postalCode: '90012', country: 'US', defaultAddress: true },
  { id: 'sim-a2', label: 'Studio', name: 'Sample Client', line1: '22 Sample Road', city: 'Brooklyn', region: 'NY', postalCode: '11201', country: 'US' },
];

function sampleQuote() {
  const lines = [
    { lineId: 'l1', title: 'Ceramic mug', quantity: 12, unitPrice: 9, lineTotal: 90, freeQty: 2, freeAmount: 18, creditAmount: 0 },
    { lineId: 'l2', title: 'Tote bag', quantity: 6, unitPrice: 7.5, lineTotal: 45, freeQty: 0, freeAmount: 0, creditAmount: 0 },
    { lineId: 'l3', title: 'Brand book', quantity: 1, unitPrice: 48, lineTotal: 48, freeQty: 0, freeAmount: 0, creditAmount: 48 },
  ];
  const parcels = [
    { key: 'p1', label: 'Parcel 1', lineIds: ['l1', 'l2'], shipping: 7.5, etaLabel: 'Arrives in 3–5 days' },
    { key: 'p2', label: 'Parcel 2', lineIds: ['l3'], shipping: 6, etaLabel: 'Arrives in 7–10 days' },
  ];
  const subtotal = lines.reduce((s, l) => s + l.lineTotal, 0);
  const discounts = lines.reduce((s, l) => s + l.creditAmount, 0);
  const shipping = parcels.reduce((s, p) => s + p.shipping, 0);
  const tax = 9.88;
  return { quoteId: 'sim-quote', expiresAt: new Date(Date.now() + 30 * 60000).toISOString(), currency: 'USD', parcels, lines,
    changeWindowMinutes: 120, subtotal, discounts, shipping, tax, total: subtotal - discounts + shipping + tax };
}

export function createApi(simulate) {
  if (simulate) {
    return {
      addresses: async () => SAMPLE_ADDRESSES,
      basket: async () => ({ counts: { active: 3, saved: 1 }, canCheckout: true, blockers: [] }),
      quote: async () => sampleQuote(),
      checkout: async () => ({ orderId: 'sim-order', status: 'ORDERED', payment: { mode: 'PAID_BY_CREDIT' } }),
      orderStatus: async () => 'ORDERED',
    };
  }
  return {
    addresses: () => call('GET', '/api/client/shipping-addresses'),
    basket: () => call('GET', '/api/client/basket'),
    quote: shippingAddressId => call('POST', '/api/client/basket/checkout/quote', { shippingAddressId }),
    checkout: body => call('POST', '/api/client/basket/checkout', body),
    // Best effort: the order's own status, for the progress steps.
    orderStatus: async orderId => {
      const orders = await call('GET', '/api/client/orders');
      const o = Array.isArray(orders) ? orders.find(x => x.id === orderId) : null;
      return o ? o.status : null;
    },
  };
}
