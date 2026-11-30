/**
 * agentConnections widget — lets a signed-in client manage their connector keys (gbc_…).
 *
 * API surface used:
 *   GET    /api/client/connector-keys        → [{id, keyPrefix, label, createdAt, lastUsedAt}]
 *   POST   /api/client/connector-keys        body {label} → {key, record}
 *   DELETE /api/client/connector-keys/{id}   → {id, …}
 */

const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

function api(path, init = {}) {
  return fetch(path, { credentials: 'same-origin', ...init, headers: { ...HEADERS, ...(init.headers || {}) } });
}

const MCP_URL  = 'https://www.genesisbrands.ai/mcp/agents';
const REST_URL = 'https://www.genesisbrands.ai/api/connect/agents';

// Two fake keys shown in simulate (admin preview) mode.
const SAMPLE = [
  { id: 'sample-1', keyPrefix: 'gbc_A1b2C3', label: 'My app', createdAt: new Date(Date.now() - 8.64e7 * 3).toISOString(), lastUsedAt: new Date(Date.now() - 3600e3).toISOString() },
  { id: 'sample-2', keyPrefix: 'gbc_X9y8Z7', label: 'Zapier integration', createdAt: new Date(Date.now() - 8.64e7 * 14).toISOString(), lastUsedAt: null }
];

function el(tag, cls, text) {
  const node = document.createElement(tag);
  if (cls) node.className = cls;
  if (text != null) node.textContent = text;
  return node;
}

function fmtDate(iso) {
  if (!iso) return 'Never';
  try { return new Date(iso).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }); }
  catch (_) { return iso; }
}

function fmtRelative(iso) {
  if (!iso) return 'Never';
  try {
    const diff = Date.now() - new Date(iso).getTime();
    if (diff < 60e3) return 'Just now';
    if (diff < 3600e3) return `${Math.floor(diff / 60e3)}m ago`;
    if (diff < 864e5) return `${Math.floor(diff / 3600e3)}h ago`;
    return fmtDate(iso);
  } catch (_) { return iso; }
}

export function mount(container, widget, ctx = {}) {
  container.classList.add('acon-panel');
  const simulate = !!ctx.simulate;

  let keys = [];
  let issuedKey = null;    // the plaintext of the just-created key, shown once
  let nameInput = null;    // reference to the inline name <input>
  let statusEl = null;

  // ── Shell ──────────────────────────────────────────────────────────────────

  const header = el('div', 'acon-label', 'Connections');
  container.appendChild(header);

  const intro = el('p', 'acon-intro',
    'Generate keys to call your brand agents from your own apps, automations and AI models via REST or MCP.');
  container.appendChild(intro);

  // Keys section
  const keysSection = el('div', 'acon-section');
  const keysTitle = el('div', 'acon-section-title', 'API keys');
  keysSection.appendChild(keysTitle);
  const keysList = el('div', 'acon-list');
  keysSection.appendChild(keysList);
  const generateArea = el('div', 'acon-generate');
  keysSection.appendChild(generateArea);
  statusEl = el('div', 'acon-status');
  keysSection.appendChild(statusEl);
  container.appendChild(keysSection);

  // Endpoint URLs section
  const epSection = el('div', 'acon-section');
  const epTitle = el('div', 'acon-section-title', 'Endpoint URLs');
  epSection.appendChild(epTitle);
  const epList = el('div', 'acon-endpoints');
  for (const [label, url] of [['MCP', MCP_URL], ['REST', REST_URL]]) {
    const row = el('div', 'acon-endpoint-row');
    row.appendChild(el('span', 'acon-endpoint-label', label));
    row.appendChild(el('span', 'acon-endpoint-url', url));
    const copy = el('button', 'acon-btn', 'Copy');
    copy.type = 'button';
    copy.addEventListener('click', () => copyText(url, copy));
    row.appendChild(copy);
    epList.appendChild(row);
  }
  epSection.appendChild(epList);
  container.appendChild(epSection);

  // ── Rendering ──────────────────────────────────────────────────────────────

  async function load() {
    if (simulate) {
      keys = structuredClone(SAMPLE);
      render();
      return;
    }
    try {
      const res = await api('/api/client/connector-keys');
      if (!res.ok) throw new Error(`Error ${res.status}`);
      keys = await res.json();
      render();
    } catch (err) {
      keysList.replaceChildren(el('div', 'acon-empty', err.message || 'Could not load keys.'));
    }
  }

  function render() {
    issuedKey = null;
    renderKeys();
    renderGenerateForm();
  }

  function renderKeys() {
    if (!keys.length) {
      keysList.replaceChildren(el('div', 'acon-empty', 'No keys yet. Generate one below.'));
      return;
    }
    keysList.replaceChildren(...keys.map(renderKeyRow));
  }

  function renderKeyRow(key) {
    const row = el('div', 'acon-row');
    row.dataset.keyId = key.id;

    const info = el('div', 'acon-info');
    info.appendChild(el('div', 'acon-name', key.label || 'Unnamed key'));
    const meta = el('div', 'acon-meta');
    meta.appendChild(el('span', 'acon-prefix', key.keyPrefix + '…'));
    meta.appendChild(el('span', null, 'Created ' + fmtDate(key.createdAt)));
    meta.appendChild(el('span', null, 'Last used ' + fmtRelative(key.lastUsedAt)));
    info.appendChild(meta);
    row.appendChild(info);

    const del = el('button', 'acon-btn acon-btn-danger', 'Revoke');
    del.type = 'button';
    del.addEventListener('click', async () => {
      if (!confirm(`Revoke the key "${key.label || 'Unnamed key'}"? Any app using it will stop working immediately.`)) return;
      del.disabled = true;
      statusEl.textContent = '';
      try {
        if (!simulate) {
          const res = await api(`/api/client/connector-keys/${encodeURIComponent(key.id)}`, { method: 'DELETE' });
          if (!res.ok) throw new Error(`Error ${res.status}`);
        }
        keys = keys.filter(k => k.id !== key.id);
        renderKeys();
        renderGenerateForm();
      } catch (err) {
        statusEl.textContent = err.message || 'Could not revoke key.';
        del.disabled = false;
      }
    });
    row.appendChild(del);
    return row;
  }

  function renderGenerateForm() {
    generateArea.replaceChildren();

    if (issuedKey) {
      renderIssuedKey(issuedKey);
      return;
    }

    nameInput = el('input', 'acon-input');
    nameInput.type = 'text';
    nameInput.placeholder = 'Key name (e.g. My app)';
    nameInput.maxLength = 100;
    if (simulate) nameInput.disabled = true;
    generateArea.appendChild(nameInput);

    const genBtn = el('button', 'acon-btn acon-btn-primary', 'Generate key');
    genBtn.type = 'button';
    if (simulate) genBtn.disabled = true;
    genBtn.addEventListener('click', async () => {
      const label = nameInput ? nameInput.value.trim() : '';
      genBtn.disabled = true;
      statusEl.textContent = '';
      try {
        const res = await api('/api/client/connector-keys', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ label: label || null })
        });
        if (!res.ok) throw new Error(`Error ${res.status}`);
        const data = await res.json();
        // data = { key: "gbc_…", record: { id, keyPrefix, label, createdAt, … } }
        keys.unshift(data.record);
        issuedKey = data.key;
        renderKeys();
        renderGenerateForm();
      } catch (err) {
        statusEl.textContent = err.message || 'Could not generate key.';
        genBtn.disabled = false;
      }
    });
    generateArea.appendChild(genBtn);
  }

  function renderIssuedKey(plaintext) {
    generateArea.replaceChildren();

    const reveal = el('div', 'acon-reveal');
    reveal.appendChild(el('div', 'acon-reveal-label', 'Your new key — copy it now'));
    reveal.appendChild(el('div', 'acon-reveal-key', plaintext));
    reveal.appendChild(el('p', 'acon-reveal-note', 'This is the only time it is shown. Store it somewhere safe.'));

    const actions = el('div', 'acon-reveal-actions');
    const copy = el('button', 'acon-btn acon-btn-primary', 'Copy');
    copy.type = 'button';
    copy.addEventListener('click', () => copyText(plaintext, copy));
    actions.appendChild(copy);

    const done = el('button', 'acon-btn', 'Done');
    done.type = 'button';
    done.addEventListener('click', () => { issuedKey = null; renderGenerateForm(); });
    actions.appendChild(done);

    reveal.appendChild(actions);
    generateArea.appendChild(reveal);
  }

  // ── Utilities ──────────────────────────────────────────────────────────────

  function copyText(text, btn) {
    const original = btn.textContent;
    navigator.clipboard.writeText(text).then(() => {
      btn.textContent = 'Copied!';
      setTimeout(() => { btn.textContent = original; }, 2000);
    }).catch(() => {
      // Fallback: select a temporary input
      const tmp = document.createElement('input');
      tmp.value = text;
      tmp.style.position = 'fixed';
      tmp.style.opacity = '0';
      document.body.appendChild(tmp);
      tmp.select();
      document.execCommand('copy');
      document.body.removeChild(tmp);
      btn.textContent = 'Copied!';
      setTimeout(() => { btn.textContent = original; }, 2000);
    });
  }

  load();
}
