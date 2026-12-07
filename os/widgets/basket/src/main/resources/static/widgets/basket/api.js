// The basket widget's only contact with the server: /api/client/basket (GET, PATCH/DELETE a line).
// Money is a plain number in the basket's currency, as in the resource quote and order APIs.
// Simulate mode keeps a sample basket in memory and never calls the server.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };
const BASE = '/api/client/basket';

export const money = (n, currency) => {
  try { return new Intl.NumberFormat(undefined, { style: 'currency', currency: currency || 'USD' }).format(Number(n) || 0); }
  catch (_) { return `${n} ${currency || ''}`.trim(); }
};

async function call(method, path, body) {
  const res = await fetch(BASE + path, { method, headers: HEADERS, credentials: 'same-origin',
    body: body ? JSON.stringify(body) : undefined });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const err = new Error(data.message || 'Something went wrong. Please try again.');
    err.status = res.status;
    throw err;
  }
  return data;
}

function sampleBasket() {
  const parcel1 = { parcelKey: 'p1', parcelLabel: 'Parcel 1', etaLabel: 'ships in 3–5 days' };
  const parcel2 = { parcelKey: 'p2', parcelLabel: 'Parcel 2', etaLabel: 'ships in 7–10 days' };
  return {
    id: 'sim-basket', brandRef: 'sim', currency: 'USD', lines: [
      { id: 'l1', resourceId: 'r1', title: 'Ceramic mug', optionsSummary: 'White, 11 oz, logo on both sides', quantity: 12, minQuantity: 1,
        thumbnailUrl: null, ...parcel1, unitPrice: 9, lineTotal: 90, freeQty: 2, freeAmount: 18, creditCovered: false,
        proof: 'APPROVED', proofReason: null, savedForLater: false },
      { id: 'l2', resourceId: 'r2', title: 'Tote bag', optionsSummary: 'Natural cotton, one colour', quantity: 6, minQuantity: 6,
        thumbnailUrl: null, ...parcel1, unitPrice: 7.5, lineTotal: 45, freeQty: 0, freeAmount: 0, creditCovered: false,
        proof: 'NEEDS_APPROVAL', proofReason: 'You changed the colour after approving the proof.', savedForLater: false },
      { id: 'l3', resourceId: 'r3', title: 'Brand book', optionsSummary: 'Hardcover, 32 pages', quantity: 1, minQuantity: 1,
        thumbnailUrl: null, ...parcel2, unitPrice: 48, lineTotal: 48, freeQty: 0, freeAmount: 0, creditCovered: true,
        proof: 'APPROVED', proofReason: null, savedForLater: false },
      { id: 'l4', resourceId: 'r4', title: 'Business cards', optionsSummary: 'Matte 400gsm, standard size', quantity: 100, minQuantity: 50,
        thumbnailUrl: null, ...parcel1, unitPrice: 0.4, lineTotal: 40, freeQty: 0, freeAmount: 0, creditCovered: false,
        proof: 'APPROVED', proofReason: null, savedForLater: true },
    ],
  };
}

// Totals the server works out; the sample basket does the same so its steppers behave.
function settle(b) {
  const active = b.lines.filter(l => !l.savedForLater);
  const blockers = active.filter(l => l.proof !== 'APPROVED')
    .map(l => ({ lineId: l.id, message: `Approve the proof for ${l.title}.` }));
  return { ...b, counts: { active: active.length, saved: b.lines.length - active.length },
    subtotal: active.reduce((s, l) => s + l.lineTotal, 0), blockers, canCheckout: active.length > 0 && !blockers.length };
}

export function createApi(simulate) {
  if (!simulate) {
    return {
      get: () => call('GET', ''),
      patch: (id, body) => call('PATCH', '/lines/' + encodeURIComponent(id), body),
      remove: id => call('DELETE', '/lines/' + encodeURIComponent(id)),
    };
  }
  let basket = settle(sampleBasket());
  return {
    get: async () => basket,
    patch: async (id, body) => {
      basket = settle({ ...basket, lines: basket.lines.map(l => {
        if (l.id !== id) return l;
        const next = { ...l };
        if (body.quantity != null) {
          next.quantity = Math.max(l.minQuantity, body.quantity);
          next.lineTotal = Math.max(0, next.quantity - l.freeQty) * l.unitPrice;
        }
        if (body.savedForLater != null) next.savedForLater = !!body.savedForLater;
        return next;
      }) });
      return basket;
    },
    remove: async id => { basket = settle({ ...basket, lines: basket.lines.filter(l => l.id !== id) }); return basket; },
  };
}
