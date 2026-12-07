// Saved shipping addresses: CRUD over /api/client/shipping-addresses. With config.selectable the
// cards get a "Ship here" button that emits `address.picked` { id } on ctx.bus (the default address is
// picked on load), which is how the
// resource studio reuses this widget for its address step (no widget imports another).
// Simulate mode keeps everything in memory and never calls the API.
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const FIELDS = [
  ['label', 'Label (Home, Office…)', 'text', false],
  ['name', 'Full name', 'text', true],
  ['company', 'Company', 'text', false],
  ['line1', 'Address line 1', 'text', true],
  ['line2', 'Address line 2', 'text', false],
  ['city', 'City', 'text', true],
  ['region', 'State / region', 'text', false],
  ['postalCode', 'Postal code', 'text', false],
  ['country', 'Country (2 letters)', 'text', true],
  ['email', 'Email (for delivery updates)', 'email', false],
  ['phone', 'Phone', 'tel', false],
];

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

export async function mount(container, widget, ctx) {
  ctx = ctx || {};
  const cfg = (widget && widget.config) || {};
  const simulate = !!ctx.simulate;
  const selectable = cfg.selectable === true || cfg.selectable === 'true';
  const defaultCountry = (typeof cfg.defaultCountry === 'string' && cfg.defaultCountry.length === 2 ? cfg.defaultCountry : 'US').toUpperCase();
  const title = typeof cfg.title === 'string' ? cfg.title : 'Shipping addresses';

  container.classList.add('shad-panel');
  container.innerHTML = '';
  if (title) container.appendChild(el('div', 'shad-label', title));
  const status = el('p', 'shad-status');
  status.setAttribute('role', 'status');
  const list = el('div', 'shad-list');
  const formHost = el('div', 'shad-form-host');
  const addBtn = el('button', 'shad-btn', 'Add an address');
  addBtn.type = 'button';
  container.append(status, list, addBtn, formHost);

  let items = [];
  let nextFake = 1;
  let pickedId = null;

  function pick(a) {
    pickedId = a.id;
    list.querySelectorAll('.shad-card').forEach(n => n.classList.toggle('shad-card-picked', n.dataset.id === String(a.id)));
    if (ctx.bus) ctx.bus.emit('address.picked', { id: a.id, country: a.country });
  }

  async function api(path, init) {
    const res = await fetch('/api/client/shipping-addresses' + path, { headers: HEADERS, ...init });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(body.message || 'Something went wrong. Please try again.');
    return body;
  }

  async function load() {
    if (simulate) return;
    status.textContent = 'Loading…';
    try { items = await api(''); status.textContent = ''; }
    catch (e) { status.textContent = 'Could not load your addresses.'; }
  }

  function render() {
    list.innerHTML = '';
    if (!items.length && !status.textContent) status.textContent = 'No saved addresses yet.';
    else if (items.length && status.textContent === 'No saved addresses yet.') status.textContent = '';
    items.forEach(a => list.appendChild(card(a)));
  }

  function card(a) {
    const c = el('div', 'shad-card');
    c.dataset.id = String(a.id);
    if (selectable && a.id === pickedId) c.classList.add('shad-card-picked');
    const head = el('div', 'shad-card-head');
    head.appendChild(el('strong', 'shad-name', a.label || a.name));
    if (a.defaultAddress) head.appendChild(el('span', 'shad-badge', 'Default'));
    c.appendChild(head);
    const lines = [a.name, a.company, a.line1, a.line2, [a.city, a.region, a.postalCode].filter(Boolean).join(', '), a.country]
      .filter(Boolean).join('\n');
    const addr = el('div', 'shad-addr', lines);
    c.appendChild(addr);
    const row = el('div', 'shad-actions');
    if (selectable) {
      const use = el('button', 'shad-btn shad-btn-primary', 'Ship here');
      use.type = 'button';
      use.addEventListener('click', () => pick(a));
      row.appendChild(use);
    }
    const edit = el('button', 'shad-btn', 'Edit');
    edit.type = 'button';
    edit.addEventListener('click', () => openForm(a));
    row.appendChild(edit);
    if (!a.defaultAddress) {
      const def = el('button', 'shad-btn', 'Make default');
      def.type = 'button';
      def.addEventListener('click', () => save(a.id, { ...a, defaultAddress: true }));
      row.appendChild(def);
    }
    const del = el('button', 'shad-btn shad-btn-danger', 'Delete');
    del.type = 'button';
    del.addEventListener('click', () => remove(a));
    row.appendChild(del);
    c.appendChild(row);
    return c;
  }

  function openForm(existing) {
    formHost.innerHTML = '';
    addBtn.hidden = true;
    const form = el('form', 'shad-form');
    form.noValidate = true;
    const heading = el('div', 'shad-form-title', existing ? 'Edit address' : 'New address');
    form.appendChild(heading);
    const inputs = {};
    FIELDS.forEach(([key, label, type, required]) => {
      const wrap = el('label', 'shad-field');
      wrap.appendChild(el('span', 'shad-field-label', label + (required ? ' *' : '')));
      const input = el('input', 'shad-input');
      input.type = type;
      input.name = key;
      if (key === 'country') input.maxLength = 2;
      input.value = existing ? (existing[key] || '') : (key === 'country' ? defaultCountry : '');
      wrap.appendChild(input);
      form.appendChild(wrap);
      inputs[key] = input;
    });
    const err = el('p', 'shad-error');
    err.setAttribute('role', 'alert');
    const actions = el('div', 'shad-actions');
    const ok = el('button', 'shad-btn shad-btn-primary', 'Save address');
    ok.type = 'submit';
    const cancel = el('button', 'shad-btn', 'Cancel');
    cancel.type = 'button';
    cancel.addEventListener('click', closeForm);
    actions.append(ok, cancel);
    form.append(err, actions);
    form.addEventListener('submit', async e => {
      e.preventDefault();
      const body = {};
      FIELDS.forEach(([k]) => { body[k] = inputs[k].value.trim(); });
      const missing = FIELDS.filter(([k, , , req]) => req && !body[k]).map(([, l]) => l);
      if (missing.length) { err.textContent = 'Please fill in: ' + missing.join(', ') + '.'; return; }
      if (body.country.length !== 2) { err.textContent = 'Use the two-letter country code, for example US or GB.'; return; }
      ok.disabled = true;
      try { await save(existing ? existing.id : null, body); closeForm(); }
      catch (ex) { err.textContent = ex.message; ok.disabled = false; }
    });
    formHost.appendChild(form);
    inputs.name.focus();
  }

  function closeForm() {
    formHost.innerHTML = '';
    addBtn.hidden = false;
    addBtn.focus();
  }

  async function save(id, body) {
    if (simulate) {
      const savedId = id || ('sim-' + (nextFake++));
      if (id) items = items.map(x => (x.id === id ? { ...x, ...body, id } : x));
      else items.push({ ...body, id: savedId, defaultAddress: items.length === 0 });
      if (body.defaultAddress) items = items.map(x => ({ ...x, defaultAddress: x.id === savedId }));
    } else {
      await api(id ? '/' + encodeURIComponent(id) : '', { method: id ? 'PUT' : 'POST', body: JSON.stringify(body) });
      items = await api('');
    }
    status.textContent = '';
    render();
  }

  async function remove(a) {
    if (!window.confirm('Delete this address? Orders you already placed keep their own copy.')) return;
    try {
      if (!simulate) await api('/' + encodeURIComponent(a.id), { method: 'DELETE' });
      items = items.filter(x => x.id !== a.id);
      status.textContent = '';
      render();
    } catch (e) { status.textContent = e.message; }
  }

  addBtn.addEventListener('click', () => openForm(null));
  if (simulate) {
    items = [{ id: 'sim-0', label: 'Office', name: 'Sample Client', line1: '1 Example Street', city: 'London',
      postalCode: 'E1 6AN', country: 'GB', defaultAddress: true }];
  } else {
    await load();
  }
  render();
  // When picking, the default address (or the only one) is picked to start with; "Ship here" changes it.
  if (selectable && !pickedId) {
    const first = items.find(a => a.defaultAddress) || (items.length === 1 ? items[0] : null);
    if (first) pick(first);
  }
}
