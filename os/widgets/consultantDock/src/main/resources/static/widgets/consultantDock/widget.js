// Consultant dock: opens the customer Consultant chat in the host drawer (ctx.panel).
// It answers the app header's bus topics: 'consultant.available' (sets payload.available when the
// Consultant is open to customers) and 'consultant.open' (sets payload.handled and opens the chat).
// The chat is the Consultant's own live view, loaded through agent-loader.js so a tenant's
// AgentViewExtension still applies. Nothing here reimplements chat.
const HEADERS = { 'X-Api-Key': 'genesis-ai-key' };
const AGENT_ID = 'consultant';

function readConfig(widget) {
  const c = widget && widget.config;
  if (typeof c === 'string') { try { return JSON.parse(c) || {}; } catch (_) { return {}; } }
  return c || {};
}

const truthy = (v, dflt) => (v === undefined || v === null || v === '' ? dflt : !(v === false || v === 'false'));

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

// Same gate as the dashboard agents list: /api/agents/live-view lists only agents open to customers.
async function consultantAvailable() {
  try {
    const res = await fetch('/api/agents/live-view', { headers: HEADERS });
    if (!res.ok) return false;
    const agents = await res.json();
    if (!(Array.isArray(agents) && agents.some(a => a.agentId === AGENT_ID && a.hasLiveView))) return false;
  } catch (_) { return false; }
  return consultantAllowed();
}

// The tenant's access rule (e.g. no Consultant before a package is bought). The server enforces it
// on every Consultant call; this only hides the dock. An explicit `allowed: false` hides it, any
// other answer leaves it shown so a transient error never removes the Consultant.
async function consultantAllowed() {
  try {
    const res = await fetch('/api/client/consultant/access', { headers: HEADERS, credentials: 'same-origin' });
    if (!res.ok) return true;
    const body = await res.json();
    return body.allowed !== false;
  } catch (_) { return true; }
}

function sampleTranscript(body) {
  const wrap = el('div', 'cd-sample');
  wrap.append(
    el('div', 'cd-msg cd-msg-you', 'Can you make my tagline warmer?'),
    el('div', 'cd-msg cd-msg-bot', 'Of course. Here are three warmer options that keep your voice. Which one feels most like you?'),
    el('div', 'cd-note', 'Sample conversation. Nothing is sent in preview.'),
  );
  body.appendChild(wrap);
}

export async function mount(container, widget, ctx = {}) {
  container.classList.add('consultant-dock');
  const cfg = readConfig(widget);
  const title = (typeof cfg.title === 'string' && cfg.title.trim()) || 'Your consultant';
  const showLauncher = truthy(cfg.showLauncher, false);
  const shortcut = typeof cfg.shortcut === 'string' ? cfg.shortcut.trim().toLowerCase() : '';

  let available = !!ctx.simulate;

  // Puts the palette's typed question into the chat input once the live view has rendered it.
  function prefill(root, prompt) {
    if (!prompt) return;
    let tries = 0;
    const t = setInterval(() => {
      const input = root.querySelector('textarea, input[type="text"]');
      if (input || ++tries > 40) {
        clearInterval(t);
        if (input) { input.value = prompt; input.dispatchEvent(new Event('input', { bubbles: true })); input.focus(); }
      }
    }, 100);
  }

  // asset: {id, label} of a brand-kit item ("Refine with Consultant"); the chat shows it as a chip.
  function open(prompt = '', asset = null) {
    if (!ctx.panel) return false;
    if (ctx.panel.isOpen && ctx.panel.isOpen()) ctx.panel.close();
    ctx.panel.open({
      title,
      mount(body) {
        if (ctx.simulate) { sampleTranscript(body); return; }
        const inner = el('div', 'cd-chat');
        body.appendChild(inner);
        import('/widgets/agent-loader.js')
          .then(({ mountAgentLiveView }) => mountAgentLiveView(AGENT_ID, inner,
            { agentId: AGENT_ID, engagementId: '', direction: '' },
            { simulate: false, onClose: () => ctx.panel.close(), bus: ctx.bus, ...(asset ? { asset } : {}) }))
          .then(() => prefill(inner, prompt))
          .catch(() => { inner.textContent = 'Your consultant could not load. Please try again.'; });
      },
    });
    return true;
  }

  if (ctx.bus) {
    ctx.bus.on('consultant.available', (p) => { if (p && available) p.available = true; });
    ctx.bus.on('consultant.open', (p) => {
      if (!p || !available) return;
      const asset = p.asset && p.asset.id ? { id: String(p.asset.id), label: String(p.asset.label || '') } : null;
      if (open(typeof p.prompt === 'string' ? p.prompt.trim() : '', asset)) p.handled = true;
    });
  }

  if (!ctx.simulate) available = await consultantAvailable();

  // appHeader probes once at mount; if it mounted before the check finished, tell it now.
  if (available && ctx.bus) ctx.bus.emit('consultant.ready', { available: true });

  if (available && showLauncher) {
    const launcher = el('button', 'cd-launcher', 'Ask');
    launcher.type = 'button';
    launcher.setAttribute('aria-label', title);
    launcher.addEventListener('click', () => open());
    container.appendChild(launcher);
  }

  if (available && shortcut.length === 1) {
    const onKey = (e) => {
      if (!container.isConnected) { document.removeEventListener('keydown', onKey); return; }
      if (!(e.ctrlKey || e.metaKey) || e.altKey || String(e.key).toLowerCase() !== shortcut) return;
      e.preventDefault();
      open();
    };
    document.addEventListener('keydown', onKey);
  }
}
