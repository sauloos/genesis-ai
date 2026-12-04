// Core Consultant chat view — the reusable base every Consultant live view mounts.
// A tenant extends it by shipping its own agent-views/consultant/live.js that calls
// mountConsultantChat() with its own copy; it never re-implements the chat.
const HEADERS = { 'X-Api-Key': 'genesis-ai-key' };

function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

async function fetchJson(url) {
  const res = await fetch(url, { headers: HEADERS });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    const err = new Error(text || `HTTP ${res.status}`);
    err.status = res.status;
    throw err;
  }
  return res.json();
}

function fetchConversations() {
  return fetchJson('/api/client/consultant/conversations');
}

function fetchMessages(conversationId) {
  return fetchJson(`/api/client/consultant/conversations/${encodeURIComponent(conversationId)}/messages`);
}

async function streamChat(conversationId, message, onToken, assetRef) {
  const res = await fetch('/api/client/consultant/chat', {
    method: 'POST',
    headers: { ...HEADERS, 'Content-Type': 'application/json' },
    body: JSON.stringify(assetRef ? { conversationId, message, assetRef } : { conversationId, message }),
  });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    const err = new Error(text || `HTTP ${res.status}`);
    err.status = res.status;
    throw err;
  }
  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    let sepIdx;
    while ((sepIdx = buffer.indexOf('\n\n')) !== -1) {
      const rawEvent = buffer.slice(0, sepIdx);
      buffer = buffer.slice(sepIdx + 2);
      const dataLines = rawEvent.split('\n')
        .filter(line => line.startsWith('data:'))
        .map(line => line.slice(5).replace(/^ /, ''));
      if (dataLines.length) onToken(dataLines.join('\n'));
    }
  }
}

const ACTIONS_URL = '/api/client/consultant/actions';
const SUGGESTIONS_URL = '/api/client/consultant/suggestions';

async function postAction(id, verb) {
  const res = await fetch(`${ACTIONS_URL}/${encodeURIComponent(id)}/${verb}`, { method: 'POST', headers: HEADERS });
  if (!res.ok) {
    const err = new Error(`HTTP ${res.status}`);
    err.status = res.status;
    throw err;
  }
  return res.json();
}

// A card for an action the Consultant proposed (e.g. a regeneration). Only the client's click
// runs it; the server re-checks ownership and quota on confirm and runs it once.
// After a successful confirm the card can show what was made (resultImageUrl) and a next step
// (resultUrl/resultLabel). The page hears 'consultant.action.done' {type, status}; following the
// link first emits 'consultant.link' {url, handled}, so a widget already on the page can open the
// result in place (it sets handled) instead of the browser navigating.
function buildActionCard(action, bus) {
  const card = document.createElement('div');
  card.className = 'cc-action';
  card.dataset.actionId = action.id;
  card.setAttribute('role', 'group');
  const title = document.createElement('p');
  title.className = 'cc-action-title';
  title.textContent = action.title || 'Confirm this?';
  card.setAttribute('aria-label', title.textContent);
  card.appendChild(title);
  if (action.detail) {
    const detail = document.createElement('p');
    detail.className = 'cc-action-detail';
    detail.textContent = action.detail;
    card.appendChild(detail);
  }
  if (action.cost) {
    const cost = document.createElement('p');
    cost.className = 'cc-action-cost';
    cost.textContent = action.cost;
    card.appendChild(cost);
  }
  const row = document.createElement('div');
  row.className = 'cc-action-row';
  const status = document.createElement('p');
  status.className = 'cc-action-status';
  status.setAttribute('role', 'status');
  const settle = (message, failed) => {
    row.remove();
    status.textContent = message;
    card.classList.toggle('cc-action-failed', !!failed);
    card.classList.add('cc-action-done');
  };
  const answer = async (verb, btn) => {
    row.querySelectorAll('button').forEach(b => { b.disabled = true; });
    btn.textContent = verb === 'confirm' ? 'Working on it…' : 'Closing…';
    try {
      const result = await postAction(action.id, verb);
      if (verb === 'decline') settle('Okay, nothing was changed.');
      else {
        settle(result.resultMessage || 'Started.', result.status === 'FAILED');
        if (result.status !== 'FAILED') showResult(card, result, bus);
        if (bus) bus.emit('consultant.action.done', { type: action.type, status: result.status });
      }
    } catch (err) {
      settle(err.status === 409 ? 'This request was already answered or has expired. Ask again if you still want it.'
        : 'That did not work. Please try again.', true);
    }
  };
  if (action.blockedReason) {
    const reason = document.createElement('p');
    reason.className = 'cc-action-blocked';
    reason.textContent = action.blockedReason;
    card.appendChild(reason);
    if (action.actionUrl) {
      const link = document.createElement('a');
      link.className = 'cc-action-btn cc-action-primary';
      link.href = action.actionUrl;
      link.textContent = action.actionLabel || 'See plans';
      row.appendChild(link);
    }
    const dismiss = document.createElement('button');
    dismiss.type = 'button';
    dismiss.className = 'cc-action-btn';
    dismiss.textContent = 'Dismiss';
    dismiss.onclick = () => answer('decline', dismiss);
    row.appendChild(dismiss);
  } else {
    const confirm = document.createElement('button');
    confirm.type = 'button';
    confirm.className = 'cc-action-btn cc-action-primary';
    confirm.textContent = 'Confirm';
    confirm.onclick = () => answer('confirm', confirm);
    const decline = document.createElement('button');
    decline.type = 'button';
    decline.className = 'cc-action-btn';
    decline.textContent = 'Not now';
    decline.onclick = () => answer('decline', decline);
    row.append(confirm, decline);
  }
  card.append(row, status);
  return card;
}

function showResult(card, result, bus) {
  if (result.resultImageUrl) {
    const img = document.createElement('img');
    img.className = 'cc-action-image';
    img.src = result.resultImageUrl;
    img.alt = result.resultLabel ? `Preview: ${result.resultLabel}` : 'Preview of the result';
    img.loading = 'lazy';
    img.onerror = () => img.remove();
    card.appendChild(img);
  }
  if (result.resultUrl) {
    const next = document.createElement('div');
    next.className = 'cc-action-row';
    const link = document.createElement('a');
    link.className = 'cc-action-btn cc-action-primary';
    link.href = result.resultUrl;
    link.textContent = result.resultLabel || 'Open it';
    link.onclick = (e) => {
      if (!bus) return;
      const p = { url: result.resultUrl, handled: false };
      bus.emit('consultant.link', p);
      if (p.handled) e.preventDefault();
    };
    next.appendChild(link);
    card.appendChild(next);
  }
}

function appendMessage(list, role, text) {
  const bubble = document.createElement('div');
  bubble.classList.add('cc-msg', `cc-msg-${role}`);
  bubble.innerHTML = `<div class="cc-msg-bubble"></div>`;
  bubble.querySelector('.cc-msg-bubble').textContent = text;
  list.appendChild(bubble);
  list.scrollTop = list.scrollHeight;
  return bubble;
}

function renderGate(container, text) {
  container.innerHTML = `<div class="cc-gate">${esc(text)}</div>`;
}

function formatDate(iso) {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  return d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' }) + ' · ' +
    d.toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' });
}

// Reset moment in the client's own day and time. Uses the server's instant when it sends
// one (resetsAt), else the next Monday 00:00 UTC, which is when weekly rounds roll over.
export function resetLabelFor(status, now = new Date()) {
  let at = status && status.resetsAt ? new Date(status.resetsAt) : null;
  if (!at || Number.isNaN(at.getTime())) {
    at = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate()));
    at.setUTCDate(at.getUTCDate() + ((8 - at.getUTCDay()) % 7 || 7));
  }
  return new Intl.DateTimeFormat(undefined, { weekday: 'long', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' }).format(at);
}

function plansLink(url, label) {
  return `<a class="cc-plans-link" href="${esc(url)}">${esc(label)}</a>`;
}

const DEFAULT_TEXT = {
  loading: 'Loading your consultant…',
  signIn: 'Sign in to chat with your consultant.',
  notReady: 'Your consultant isn\'t available for this account yet.',
  placeholder: 'Ask your consultant…',
  label: 'Message to your consultant',
  logLabel: 'Conversation',
  limitReached: 'You\'ve used all your weekly consultant rounds.',
  upgrade: 'See plans',
  empty: 'Ask anything — your consultant knows your account and the knowledge base.',
};

export async function mountConsultantChat(container, options = {}, ctx = {}) {
  const text = { ...DEFAULT_TEXT, ...options };
  const quotaStatusUrl = ctx.quotaStatusUrl || options.quotaStatusUrl;
  const plansUrl = ctx.plansUrl || options.plansUrl || '/live/subscribe';
  container.classList.add('av-view', 'cc-view');
  container.innerHTML = `<div class="av-value">${esc(text.loading)}</div>`;

  // Fetching conversations first both doubles as the auth/brand-readiness gate check
  // (401/409) and seeds the History tab — no separate "am I allowed in" call needed.
  let conversations;
  try {
    conversations = await fetchConversations();
  } catch (err) {
    if (err.status === 401) {
      renderGate(container, text.signIn);
    } else if (err.status === 409) {
      renderGate(container, text.notReady);
    } else {
      container.innerHTML = `<div class="av-error">Could not load your consultant: ${esc(err.message)}</div>`;
    }
    return;
  }

  const inputId = `cc-input-${Math.random().toString(36).slice(2, 9)}`;
  container.innerHTML = `
    <div class="cc-quota-bar" hidden></div>
    <div class="cc-tabs"></div>
    <div class="cc-panel cc-panel-conversation">
      <div class="cc-messages" role="log" aria-live="polite" aria-relevant="additions text" aria-label="${esc(text.logLabel)}"></div>
      <div class="cc-about" hidden></div>
      <form class="cc-composer" data-busy="off">
        <label class="cc-label" for="${inputId}">${esc(text.label)}</label>
        <textarea class="cc-input" id="${inputId}" rows="1" placeholder="${esc(text.placeholder)}" autocomplete="off"></textarea>
        <button class="cc-send" type="submit">Send</button>
      </form>
    </div>
    <div class="cc-panel cc-panel-history" hidden>
      <div class="cc-history-toolbar">
        <button class="cc-new-chat" type="button">New chat</button>
      </div>
      <div class="cc-history-list"></div>
    </div>
  `;

  const quotaBar = container.querySelector('.cc-quota-bar');
  const tabsEl = container.querySelector('.cc-tabs');
  const panelConversation = container.querySelector('.cc-panel-conversation');
  const panelHistory = container.querySelector('.cc-panel-history');
  const list = container.querySelector('.cc-messages');
  const form = container.querySelector('.cc-composer');
  const input = container.querySelector('.cc-input');
  const sendBtn = container.querySelector('.cc-send');
  const historyList = container.querySelector('.cc-history-list');
  const newChatBtn = container.querySelector('.cc-new-chat');

  // "Talking about": a brand-kit item the host opened the chat for (ctx.asset = {id, label}).
  // Its id rides along with every message until the client removes the chip; the server
  // resolves it against the client's own library, so only the opaque id is sent.
  const aboutEl = container.querySelector('.cc-about');
  let about = ctx.asset && ctx.asset.id ? { id: String(ctx.asset.id), label: String(ctx.asset.label || 'this item') } : null;
  function renderAbout() {
    aboutEl.replaceChildren();
    aboutEl.hidden = !about;
    if (!about) return;
    const chip = document.createElement('span');
    chip.className = 'cc-about-chip';
    const lead = document.createElement('span');
    lead.className = 'cc-about-lead';
    lead.textContent = 'Talking about:';
    const name = document.createElement('span');
    name.className = 'cc-about-name';
    name.textContent = about.label;
    const remove = document.createElement('button');
    remove.type = 'button';
    remove.className = 'cc-about-remove';
    remove.setAttribute('aria-label', `Stop talking about ${about.label}`);
    remove.textContent = '×';
    remove.onclick = () => { about = null; renderAbout(); input.focus(); };
    chip.append(lead, ' ', name, remove);
    aboutEl.appendChild(chip);
  }
  renderAbout();

  // Open action cards go at the end of the conversation the client is looking at.
  async function showActionCards() {
    let actions;
    try { actions = await fetchJson(ACTIONS_URL); } catch (_) { return; }
    if (!Array.isArray(actions)) return;
    actions.forEach(a => {
      if (!a || !a.id || list.querySelector(`[data-action-id="${CSS.escape(a.id)}"]`)) return;
      list.querySelector('.cc-empty')?.remove();
      list.appendChild(buildActionCard(a, ctx.bus));
    });
    list.scrollTop = list.scrollHeight;
  }

  // Quota soft-warning banner — only active when the host passes quotaStatusUrl.
  let quotaDismissed = false;
  function updateQuotaBanner(status) {
    if (!status || quotaDismissed) return;
    if (!status.consultantWarning) {
      quotaBar.hidden = true;
      return;
    }
    const rem = status.consultantRoundsRemaining ?? 0;
    const total = status.consultantRoundsPerWeek ?? 0;
    const resetLabel = resetLabelFor(status);
    quotaBar.innerHTML = `
      <span class="cc-quota-bar-msg">You have <strong>${rem}</strong> of ${total} weekly rounds remaining. Resets ${esc(resetLabel)}. ${plansLink(plansUrl, text.upgrade)}</span>
      <button class="cc-quota-bar-dismiss" type="button" title="Dismiss">×</button>
    `;
    quotaBar.querySelector('.cc-quota-bar-dismiss').onclick = () => {
      quotaDismissed = true;
      quotaBar.hidden = true;
    };
    quotaBar.hidden = false;
  }
  async function refreshQuota() {
    if (!quotaStatusUrl) return;
    try {
      const status = await fetchJson(quotaStatusUrl);
      updateQuotaBanner(status);
    } catch (_) { /* quota display is best-effort */ }
  }

  let currentConversationId;   // backing id for the always-present "Current" tab
  let panelConversationId;     // id the shared conversation panel (+ composer) is bound to right now
  let activeTab = 'current';   // 'current' | 'history' | <conversationId> (an opened history tab)
  let openTabs = [];           // [{ conversationId, title }] — dynamically opened history tabs
  let sending = false;         // guards tab switches while a message is in flight

  // One-tap questions for an empty chat, fetched once from the tenant (best-effort: none on error).
  // ctx.suggestions (an array) lets a host supply its own, e.g. the simulate preview.
  let suggestions = Array.isArray(ctx.suggestions) ? ctx.suggestions : null;
  const suggestionsReady = suggestions ? Promise.resolve(suggestions)
    : fetchJson(SUGGESTIONS_URL).then(s => (suggestions = Array.isArray(s) ? s : []), () => (suggestions = []));

  function renderEmptyState() {
    list.innerHTML = '';
    const empty = document.createElement('div');
    empty.className = 'cc-empty';
    const lead = document.createElement('p');
    lead.className = 'cc-empty-lead';
    lead.textContent = text.empty;
    empty.appendChild(lead);
    list.appendChild(empty);
    suggestionsReady.then(() => {
      if (!empty.isConnected || !suggestions.length) return;
      const row = document.createElement('div');
      row.className = 'cc-suggestions';
      row.setAttribute('role', 'group');
      row.setAttribute('aria-label', 'Suggested questions');
      suggestions.slice(0, 4).forEach(q => {
        const chip = document.createElement('button');
        chip.type = 'button';
        chip.className = 'cc-suggestion';
        chip.textContent = q;
        chip.onclick = () => {
          if (sending) return;
          input.value = q;
          form.requestSubmit();
        };
        row.appendChild(chip);
      });
      empty.appendChild(row);
    });
  }

  function tabTitle(conversationId) {
    const found = openTabs.find(t => t.conversationId === conversationId);
    return found ? found.title : 'Conversation';
  }

  function renderTabs() {
    tabsEl.innerHTML = '';
    tabsEl.appendChild(makeTabButton('current', 'Current', false));
    tabsEl.appendChild(makeTabButton('history', 'History', false));
    openTabs.forEach(t => {
      tabsEl.appendChild(makeTabButton(t.conversationId, t.title, true));
    });
  }

  function makeTabButton(key, label, closable) {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'cc-tab' + (key === activeTab ? ' active' : '');
    const labelSpan = document.createElement('span');
    labelSpan.className = 'cc-tab-label';
    labelSpan.textContent = label;
    btn.appendChild(labelSpan);
    if (closable) {
      const closeBtn = document.createElement('span');
      closeBtn.className = 'cc-tab-close';
      closeBtn.textContent = '×';
      closeBtn.onclick = (e) => { e.stopPropagation(); closeTab(key); };
      btn.appendChild(closeBtn);
    }
    btn.onclick = () => selectTab(key);
    return btn;
  }

  async function loadConversationPanel(conversationId) {
    panelConversationId = conversationId;
    list.innerHTML = '<div class="cc-empty">Loading…</div>';
    try {
      const messages = await fetchMessages(conversationId);
      // A tab switch may have moved on while this fetch was in flight.
      if (panelConversationId !== conversationId) return;
      list.innerHTML = '';
      if (messages.length === 0) {
        renderEmptyState();
      } else {
        messages.forEach(m => appendMessage(list, m.role === 'user' ? 'user' : 'assistant', m.content));
        showActionCards();
      }
    } catch (err) {
      if (panelConversationId !== conversationId) return;
      list.innerHTML = `<div class="av-error">Could not load this conversation: ${esc(err.message)}</div>`;
    }
  }

  async function selectTab(key) {
    if (sending) return;
    activeTab = key;
    renderTabs();
    if (key === 'history') {
      panelConversation.hidden = true;
      panelHistory.hidden = false;
      renderHistoryList();
      return;
    }
    panelHistory.hidden = true;
    panelConversation.hidden = false;
    const conversationId = key === 'current' ? currentConversationId : key;
    await loadConversationPanel(conversationId);
  }

  function closeTab(conversationId) {
    if (sending) return;
    openTabs = openTabs.filter(t => t.conversationId !== conversationId);
    if (activeTab === conversationId) {
      selectTab('current');
    } else {
      renderTabs();
    }
  }

  function renderHistoryList() {
    historyList.innerHTML = '';
    if (conversations.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'cc-empty';
      empty.textContent = 'No past conversations yet.';
      historyList.appendChild(empty);
      return;
    }
    conversations.forEach(c => {
      const item = document.createElement('button');
      item.type = 'button';
      item.className = 'cc-history-item';
      if (c.conversationId === currentConversationId || openTabs.some(t => t.conversationId === c.conversationId)) {
        item.classList.add('open');
      }
      item.innerHTML = `<div class="cc-history-title"></div><div class="cc-history-date"></div>`;
      item.querySelector('.cc-history-title').textContent = c.title;
      item.querySelector('.cc-history-date').textContent = formatDate(c.lastMessageAt);
      item.onclick = async () => {
        if (sending) return;
        if (c.conversationId === currentConversationId) {
          await selectTab('current');
          return;
        }
        if (!openTabs.some(t => t.conversationId === c.conversationId)) {
          openTabs.push({ conversationId: c.conversationId, title: c.title });
        }
        await selectTab(c.conversationId);
      };
      historyList.appendChild(item);
    });
  }

  newChatBtn.onclick = () => {
    if (sending) return;
    currentConversationId = crypto.randomUUID();
    panelConversationId = currentConversationId;
    activeTab = 'current';
    renderTabs();
    panelHistory.hidden = true;
    panelConversation.hidden = false;
    renderEmptyState();
    input.focus();
  };

  // Opening the dialog always starts a brand-new chat — past conversations are
  // reached only by opening them from History, never auto-resumed into Current.
  openTabs = [];
  currentConversationId = crypto.randomUUID();
  panelConversationId = currentConversationId;
  renderTabs();
  renderEmptyState();
  refreshQuota();

  const grow = () => { input.style.height = 'auto'; input.style.height = Math.min(input.scrollHeight, 160) + 'px'; };
  input.addEventListener('input', grow);
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); form.requestSubmit(); }
  });

  form.onsubmit = async (e) => {
    e.preventDefault();
    const message = input.value.trim();
    if (!message || sending) return;

    const conversationId = panelConversationId;
    sending = true;
    list.querySelector('.cc-empty')?.remove();
    appendMessage(list, 'user', message);
    input.value = '';
    grow();
    input.disabled = true;
    sendBtn.disabled = true;

    const assistantBubble = appendMessage(list, 'assistant', '');
    const textEl = assistantBubble.querySelector('.cc-msg-bubble');
    let full = '';
    try {
      await streamChat(conversationId, message, (token) => {
        full += token;
        textEl.textContent = full;
        list.scrollTop = list.scrollHeight;
      }, about && about.id);
      if (!full) assistantBubble.remove();
      // Refresh the conversation list in the background so History reflects this
      // conversation's new/updated title and timestamp next time it's opened.
      conversations = await fetchConversations().catch(() => conversations);
      const openTab = openTabs.find(t => t.conversationId === conversationId);
      if (openTab) {
        const updated = conversations.find(c => c.conversationId === conversationId);
        if (updated) openTab.title = updated.title;
        renderTabs();
      }
      refreshQuota();
      showActionCards();
    } catch (err) {
      textEl.textContent = '';
      assistantBubble.classList.add('cc-msg-error');
      if (err.status === 429) {
        let status = null;
        if (quotaStatusUrl) status = await fetchJson(quotaStatusUrl).catch(() => null);
        textEl.innerHTML = `${esc(text.limitReached)} Your rounds reset ${esc(resetLabelFor(status))}. ${plansLink(plansUrl, text.upgrade)} for more.`;
        refreshQuota();
      } else {
        textEl.textContent = err.message || 'Something went wrong — please try again.';
      }
    } finally {
      sending = false;
      input.disabled = false;
      sendBtn.disabled = false;
      input.focus();
    }
  };

  input.focus();
}
