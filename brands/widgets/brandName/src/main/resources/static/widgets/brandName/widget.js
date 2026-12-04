// Brand name: the client's name in its forms (brand name, with descriptor, full name, legal name)
// and the words that say what they do, chosen from the Copy agent's options or typed by the client.
// Choosing remakes the brand book and logo files; the job is polled at /api/client/jobs/{id}.
// Backend: GET /api/client/brand-name, POST /api/client/brand-name/descriptor (this module).
import { renderLoading, renderEmpty, renderError } from '../states.js';

const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };
const POLL_MS = 3000;
const POLL_LIMIT = 100;
const MAX_WORDS = 40;

const SAMPLE = {
  brandName: 'Hearth',
  descriptor: 'Family Bakery',
  chosenBy: 'recommended',
  legalName: 'Hearth Bakery Ltd',
  options: [
    { text: 'Family Bakery', reason: 'Says what you make and who makes it. Short enough for a bag label.', recommended: true },
    { text: 'Bread & Pastry', reason: 'Names what people come in for, but leaves out the family.', recommended: false },
    { text: 'Slow-Baked Bread', reason: 'Says how you work. Suits a bolder direction.', recommended: false },
  ],
};

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

function api(path, init) {
  return fetch(path, { credentials: 'same-origin', ...init, headers: { ...HEADERS, ...(init && init.headers) } });
}

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

export function mount(container, widget, ctx = {}) {
  const config = widget.config || {};
  const allowCustom = String(config.allowCustom ?? 'true') !== 'false';
  const accountUrl = typeof config.accountUrl === 'string' && config.accountUrl.startsWith('/') ? config.accountUrl : '/live/account';
  const hideWhenEmpty = String(config.hideWhenEmpty ?? 'false') === 'true';
  let disposed = false;
  container.classList.add('bname');

  async function load() {
    if (ctx.simulate) return show({ ...SAMPLE });
    renderLoading(container);
    try {
      const res = await api('/api/client/brand-name');
      if (res.status === 404 && hideWhenEmpty) { container.replaceChildren(); container.hidden = true; return; }
      if (res.status === 404) return renderEmpty(container, 'Your name and the words that say what you do appear here once your brand is ready.');
      if (!res.ok) throw new Error();
      show(await res.json());
    } catch (_) {
      if (!disposed) renderError(container, 'Your name could not be loaded.', load);
    }
  }

  function ladderRow(list, label, formNode, where) {
    const row = el('div', 'bname-rung');
    const head = el('div', 'bname-rung-label', label);
    const body = el('div', 'bname-rung-body');
    body.append(formNode, el('p', 'bname-where', where));
    row.append(head, body);
    list.append(row);
    return row;
  }

  function show(data) {
    if (disposed) return;
    const panel = el('section', 'bname-panel');
    panel.setAttribute('aria-label', config.heading || 'Your name');
    panel.append(el('h2', 'bname-heading', config.heading || 'Your name'));

    const ladder = el('div', 'bname-ladder');
    ladderRow(ladder, 'Brand name', el('div', 'bname-form bname-form-brand', data.brandName),
      'Your logo, and the first choice everywhere: small items, social avatars, anywhere people already know you.');
    // The server drops words the name already says ("One Way Coffee" + "Coffee Roasters" → "Roasters").
    const shown = 'descriptorShown' in data ? data.descriptorShown : data.descriptor;
    const full = data.fullName || (data.descriptor ? `${data.brandName} ${data.descriptor}` : data.brandName);
    if (shown) {
      const lockup = el('div', 'bname-form bname-form-lockup');
      lockup.append(el('span', null, data.brandName), el('small', null, shown));
      ladderRow(ladder, 'With what you do', lockup,
        'Signs, labels, business cards and your website header: first meetings, where people need to know what you do.');
    }
    if (data.descriptor && full !== data.brandName) {
      ladderRow(ladder, 'Full name', el('div', 'bname-form bname-form-full', full),
        'Written in text, never drawn as a logo: email signatures, press, the first line of your About page.');
    }
    if (data.descriptor && shown !== data.descriptor) {
      ladder.append(el('p', 'bname-note', shown
        ? `Your name already says part of "${data.descriptor}", so we leave that word out next to it.`
        : `Your name already says "${data.descriptor}", so nothing is added next to it.`));
    }
    const legalForm = el('div', 'bname-form bname-form-legal');
    if (data.legalName) legalForm.textContent = data.legalName;
    else legalForm.append(el('span', 'bname-none', 'Not given'));
    const legalRow = ladderRow(ladder, 'Legal name', legalForm, 'Invoices, receipts and terms only. Never on a product or a logo.');
    const edit = el('a', 'bname-link', data.legalName ? 'Change in account settings' : 'Add in account settings');
    edit.href = accountUrl;
    legalRow.querySelector('.bname-rung-body').append(edit);
    panel.append(ladder);

    panel.append(choice(data));
    container.replaceChildren(panel);
  }

  function choice(data) {
    const box = el('form', 'bname-choice');
    box.noValidate = true;
    const fs = el('fieldset', 'bname-fieldset');
    fs.append(el('legend', 'bname-sub', 'What you do, in a few words'));
    const intro = data.chosenBy === 'client'
      ? 'You chose these words. Pick others any time and we will update your brand book and logo files.'
      : data.descriptor
        ? 'We picked the words marked "Our pick". Keep them or choose others, and we will update your brand book and logo files.'
        : 'Choose the words that say what you do, and we will add them to your brand book and logo files.';
    fs.append(el('p', 'bname-intro', intro));

    const name = `bname-${widget.id || 'w'}`;
    const options = Array.isArray(data.options) ? data.options.filter((o) => o && o.text) : [];
    const current = (data.descriptor || '').toLowerCase();
    let anyChecked = false;
    const radios = [];
    options.forEach((o, i) => {
      const id = `${name}-${i}`;
      const lab = el('label', 'bname-opt');
      lab.htmlFor = id;
      const input = el('input');
      input.type = 'radio'; input.name = name; input.id = id; input.value = o.text;
      if (o.text.toLowerCase() === current) { input.checked = true; anyChecked = true; }
      const text = el('span', 'bname-opt-text');
      text.append(el('span', 'bname-opt-words', o.text));
      if (o.recommended) text.append(el('span', 'bname-badge', 'Our pick'));
      if (o.reason) text.append(el('span', 'bname-opt-why', o.reason));
      lab.append(input, text);
      fs.append(lab);
      radios.push(input);
    });

    let own = null;
    if (allowCustom) {
      const id = `${name}-own`;
      const lab = el('label', 'bname-opt bname-opt-own');
      lab.htmlFor = id;
      const input = el('input');
      input.type = 'radio'; input.name = name; input.id = id; input.value = '__own';
      const text = el('span', 'bname-opt-text');
      text.append(el('span', 'bname-opt-words', 'In my own words'));
      own = el('input', 'bname-own');
      own.type = 'text'; own.id = `${id}-text`; own.maxLength = MAX_WORDS; own.autocomplete = 'off';
      own.placeholder = 'e.g. Coffee Roasters';
      own.setAttribute('aria-label', 'What you do, in your own words');
      if (!anyChecked && data.descriptor) { input.checked = true; own.value = data.descriptor; }
      own.addEventListener('focus', () => { input.checked = true; });
      text.append(own);
      lab.append(input, text);
      fs.append(lab);
      radios.push(input);
    }
    box.append(fs);

    const actions = el('div', 'bname-actions');
    const save = el('button', 'bname-save', 'Use these words');
    save.type = 'submit';
    const status = el('p', 'bname-status');
    status.setAttribute('role', 'status');
    status.setAttribute('aria-live', 'polite');
    actions.append(save, status);
    box.append(actions);

    box.addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const picked = radios.find((r) => r.checked);
      let words = picked ? (picked.value === '__own' ? (own.value || '').trim() : picked.value) : '';
      if (!words) { status.textContent = 'Choose an option or type your own words.'; return; }
      if (words.length > MAX_WORDS) { status.textContent = `Keep it to ${MAX_WORDS} characters.`; return; }
      save.disabled = true;
      status.textContent = 'Updating your brand book and logo files. This takes about a minute.';
      try {
        if (ctx.simulate) {
          await wait(800);
          return done({ ...data, descriptor: words, chosenBy: 'client' }, words);
        }
        const res = await api('/api/client/brand-name/descriptor', { method: 'POST', body: JSON.stringify({ descriptor: words }) });
        const body = await res.json().catch(() => ({}));
        if (!res.ok) throw new Error(res.status === 409 ? 'Your brand is already being updated. Try again in a minute.' : (body.message || 'Those words could not be used. Try two to four plain words.'));
        const ok = await poll(body.jobId);
        if (!ok) throw new Error('The update did not finish. Your previous words are still in use.');
        if (ctx.bus) ctx.bus.emit('brand.name.changed', { descriptor: body.descriptor });
        await load();
        flash(`Your brand book and logo files now use "${body.descriptor}".`);
      } catch (e) {
        status.textContent = e.message || 'Something went wrong. Try again.';
        save.disabled = false;
      }
    });
    return box;
  }

  function done(next, words) {
    show(next);
    flash(`Your brand book and logo files now use "${words}".`);
  }

  function flash(text) {
    const s = container.querySelector('.bname-status');
    if (s) s.textContent = text;
  }

  async function poll(jobId) {
    for (let i = 0; i < POLL_LIMIT && !disposed; i++) {
      await wait(POLL_MS);
      try {
        const res = await api(`/api/client/jobs/${encodeURIComponent(jobId)}`);
        if (!res.ok) continue;
        const j = await res.json();
        if (j.status === 'DONE') return true;
        if (j.status === 'FAILED') return false;
      } catch (_) { /* keep polling */ }
    }
    return false;
  }

  load();
  return () => { disposed = true; };
}
