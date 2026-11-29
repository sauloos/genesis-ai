/**
 * Shared Playground view for the asset agents (stationery, marketing print, signage, merch,
 * packaging, brand pattern, social kit, office templates). Each agent's playground.js only
 * supplies its own hint copy; kind picker, brand source, generate, preview, PDF download and
 * feedback + regenerate live here once. Backend: /api/playground/assets/** (admin only).
 */
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

async function api(path, init) {
  const res = await fetch(`/api/playground/assets${path}`, { headers: HEADERS, ...init });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    let msg = text;
    try { msg = JSON.parse(text).message || text; } catch { /* plain text */ }
    throw new Error(msg || `HTTP ${res.status}`);
  }
  return res.json();
}

/**
 * @param container host element
 * @param opts { agentId, hints?: { placeholder, examples: [string] } }
 */
export async function mountAssetPlayground(container, opts) {
  const { agentId } = opts;
  const hintCopy = opts.hints || {};
  container.classList.add('ap-view');
  container.innerHTML = `
    <div class="ap-grid">
      <div class="ap-form">
        <div class="ap-label">Asset kind</div>
        <select class="ap-select ap-kind"></select>
        <div class="ap-kind-hint"></div>

        <div class="ap-label">Brand</div>
        <div class="ap-brand">
          <label><input type="radio" name="ap-brand-${agentId}" value="sample" checked> Sample brand</label>
          <label><input type="radio" name="ap-brand-${agentId}" value="client"> A client's brand</label>
        </div>
        <div class="ap-client" hidden>
          <input class="ap-input ap-client-q" placeholder="Search clients by email or name">
          <select class="ap-select ap-client-pick"></select>
          <label class="ap-check"><input type="checkbox" class="ap-store"> Save to the client's brand kit</label>
        </div>

        <div class="ap-label">Direction</div>
        <textarea class="ap-input ap-hints" placeholder="${esc(hintCopy.placeholder || 'What is it for? Audience, occasion, offer, tone…')}"></textarea>
        <div class="ap-examples"></div>
        <label class="ap-check"><input type="checkbox" class="ap-proof"> Proof (trim, safe zone, crop marks)</label>

        <div class="ap-footer">
          <button type="button" class="ap-submit ap-generate">Generate</button>
          <span class="ap-status"></span>
        </div>
        <div class="ap-error" hidden></div>
      </div>
      <div class="ap-result">
        <div class="ap-empty">The design appears here.</div>
      </div>
    </div>`;

  const $ = sel => container.querySelector(sel);
  const kindSel = $('.ap-kind');
  const kindHint = $('.ap-kind-hint');
  const clientBox = $('.ap-client');
  const clientQ = $('.ap-client-q');
  const clientPick = $('.ap-client-pick');
  const hintsEl = $('.ap-hints');
  const statusEl = $('.ap-status');
  const errorEl = $('.ap-error');
  const resultEl = $('.ap-result');
  const generateBtn = $('.ap-generate');
  let kinds = [];
  let last = null;
  let pdfUrl = null;

  (hintCopy.examples || []).forEach(text => {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'ap-chip';
    b.textContent = text;
    b.addEventListener('click', () => { hintsEl.value = text; });
    $('.ap-examples').appendChild(b);
  });

  function showError(msg) {
    errorEl.hidden = !msg;
    errorEl.textContent = msg || '';
  }

  function brandSource() {
    return container.querySelector(`input[name="ap-brand-${agentId}"]:checked`).value;
  }

  function updateKindHint() {
    const k = kinds.find(x => x.id === kindSel.value);
    kindHint.textContent = k ? [k.category, k.digital ? 'digital' : 'print', k.hints].filter(Boolean).join(' · ') : '';
  }

  async function searchClients() {
    try {
      const list = await api(`/clients?q=${encodeURIComponent(clientQ.value)}`);
      clientPick.innerHTML = list.length
        ? list.map(c => `<option value="${esc(c.id)}">${esc(c.email)}${c.name ? ' (' + esc(c.name) + ')' : ''}</option>`).join('')
        : '<option value="">No clients found</option>';
    } catch (e) { showError(e.message); }
  }

  container.querySelectorAll(`input[name="ap-brand-${agentId}"]`).forEach(r => r.addEventListener('change', () => {
    clientBox.hidden = brandSource() !== 'client';
    if (!clientBox.hidden && !clientPick.options.length) searchClients();
  }));
  let qTimer = null;
  clientQ.addEventListener('input', () => { clearTimeout(qTimer); qTimer = setTimeout(searchClients, 250); });
  kindSel.addEventListener('change', updateKindHint);

  async function run(feedback) {
    showError('');
    const body = {
      kind: kindSel.value,
      hints: hintsEl.value,
      proof: $('.ap-proof').checked,
      clientRef: brandSource() === 'client' ? clientPick.value || null : null,
      store: brandSource() === 'client' && $('.ap-store').checked,
    };
    if (brandSource() === 'client' && !body.clientRef) { showError('Pick a client first.'); return; }
    if (feedback && last) { body.feedback = feedback; body.previousContent = last.content; }
    generateBtn.disabled = true;
    resultEl.querySelectorAll('button').forEach(b => { b.disabled = true; });
    statusEl.textContent = feedback ? 'Revising…' : 'Designing…';
    try {
      last = await api(`/${encodeURIComponent(agentId)}/generate`, { method: 'POST', body: JSON.stringify(body) });
      renderResult(last);
      statusEl.textContent = '';
    } catch (e) {
      statusEl.textContent = '';
      showError(e.message);
      resultEl.querySelectorAll('button').forEach(b => { b.disabled = false; });
    } finally {
      generateBtn.disabled = false;
    }
  }

  function renderResult(r) {
    if (pdfUrl) { URL.revokeObjectURL(pdfUrl); pdfUrl = null; }
    if (r.pdfBase64) {
      const bin = atob(r.pdfBase64);
      const bytes = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
      pdfUrl = URL.createObjectURL(new Blob([bytes], { type: 'application/pdf' }));
    }
    const reviews = (r.evaluation || []).map(v => `
      <li><strong>Round ${esc(v.round)}: ${esc(v.verdict)}</strong> ${esc(v.summary)}
        ${(v.issues || []).length ? `<ul>${v.issues.map(i => `<li>${esc(i)}</li>`).join('')}</ul>` : ''}</li>`).join('');
    const warnings = (r.warnings || []).map(w => `<div class="ap-warning">${esc(w)}</div>`).join('');
    resultEl.innerHTML = `
      <div class="ap-result-head">
        <div class="ap-result-title">${esc(r.label)}</div>
        ${r.assetId ? `<div class="ap-saved">Saved to the brand kit</div>` : ''}
      </div>
      ${warnings}
      <div class="ap-preview"></div>
      <div class="ap-actions">
        ${pdfUrl ? `<a class="ap-link" download="${esc(r.kind)}.pdf" href="${pdfUrl}">Download PDF</a>` : ''}
      </div>
      ${reviews ? `<div class="ap-label">Design review</div><ul class="ap-reviews">${reviews}</ul>` : ''}
      <div class="ap-label">Feedback</div>
      <textarea class="ap-input ap-feedback" placeholder="What should change?"></textarea>
      <div class="ap-footer"><button type="button" class="ap-submit ap-regenerate">Regenerate</button></div>`;
    const preview = resultEl.querySelector('.ap-preview');
    if (r.previewPng) {
      const img = document.createElement('img');
      img.alt = r.label || 'Preview';
      img.src = r.previewPng;
      preview.appendChild(img);
    } else if (r.html) {
      const frame = document.createElement('iframe');
      frame.setAttribute('sandbox', '');
      frame.title = 'HTML preview';
      frame.srcdoc = r.html;
      preview.appendChild(frame);
    }
    resultEl.querySelector('.ap-regenerate').addEventListener('click', () => {
      const fb = resultEl.querySelector('.ap-feedback').value.trim();
      if (!fb) { showError('Say what should change.'); return; }
      run(fb);
    });
  }

  generateBtn.addEventListener('click', () => run(null));

  try {
    kinds = await api(`/${encodeURIComponent(agentId)}/kinds`);
    kindSel.innerHTML = kinds.map(k => `<option value="${esc(k.id)}">${esc(k.label)}</option>`).join('');
    updateKindHint();
    if (!kinds.length) { generateBtn.disabled = true; showError('This agent has no asset kinds configured.'); }
  } catch (e) {
    generateBtn.disabled = true;
    showError(e.message);
  }

  return () => { if (pdfUrl) URL.revokeObjectURL(pdfUrl); };
}
