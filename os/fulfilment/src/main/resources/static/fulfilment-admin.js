// Shared helpers for the print admin pages. The env badge now comes from the admin shell.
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

  return { esc, api, pretty, parseJson, showErrors };
})();
