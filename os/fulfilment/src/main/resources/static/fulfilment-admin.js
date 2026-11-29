// Shared helpers for the print-templates, print-pricing and starter-kits admin pages.
window.FA = (() => {
  const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  async function api(path, opts = {}) {
    const init = { credentials: 'include', ...opts };
    if (typeof init.body === 'string') init.headers = { 'Content-Type': 'application/json', ...(init.headers || {}) };
    const r = await fetch(path, init);
    if (!r.ok) {
      let body = null;
      try { body = await r.json(); } catch {}
      const err = new Error((body && body.message) || ('HTTP ' + r.status));
      err.errors = (body && body.errors) || null;
      err.status = r.status;
      throw err;
    }
    const t = await r.text();
    return t ? JSON.parse(t) : null;
  }

  const pretty = v => (v == null ? '' : JSON.stringify(v, null, 2));

  function parseJson(text, label) {
    const t = (text || '').trim();
    if (!t) return null;
    try { return JSON.parse(t); } catch (e) { throw new Error(label + ' is not valid JSON: ' + e.message); }
  }

  function showErrors(el, err) {
    const list = err.errors && err.errors.length ? err.errors : [err.message];
    el.innerHTML = '<ul>' + list.map(e => '<li>' + esc(e) + '</li>').join('') + '</ul>';
  }

  (async () => {
    try {
      const r = await fetch('/api/admin/env', { credentials: 'include' });
      if (!r.ok) return;
      const { env } = await r.json();
      const col = { PRODUCTION: '#ef4444', QA: '#f59e0b', DEV: '#6b7280' }[env] || '#888';
      const el = document.createElement('div');
      el.id = 'env-badge';
      el.innerHTML = '<span style="width:7px;height:7px;border-radius:50%;background:' + col + ';display:inline-block"></span>'
        + '<span style="font-size:10px;font-weight:700;letter-spacing:0.5px;color:' + col + ';text-transform:uppercase">' + esc(env) + '</span>';
      document.body.appendChild(el);
    } catch {}
  })();

  return { esc, api, pretty, parseJson, showErrors };
})();
