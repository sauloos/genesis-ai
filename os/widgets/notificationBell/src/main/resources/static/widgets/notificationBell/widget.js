const POLL_MS = 60000;
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };
const DEFAULT_INBOX_URL = '/live/dashboard?inbox=1';

// Fake items shown in admin simulate preview.
const SAMPLE = [
  { id: 'nb-s1', title: 'Your brand is ready', done: true, since: new Date(Date.now() - 4 * 36e5).toISOString() },
  { id: 'nb-s2', title: 'Genesis AI is building your brand', done: false, since: new Date(Date.now() - 72e5).toISOString() },
];

// Bell icon — inline SVG using stroke so it respects .nb-icon's stroke token.
function bellSvg() {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  svg.classList.add('nb-icon');
  svg.innerHTML =
    '<path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9"/>' +
    '<path d="M13.73 21a2 2 0 0 1-3.46 0"/>';
  return svg;
}

function el(tag, cls, text) {
  const node = document.createElement(tag);
  if (cls) node.className = cls;
  if (text != null) node.textContent = text;
  return node;
}

function ago(iso) {
  const minutes = Math.round((Date.now() - new Date(iso).getTime()) / 60000);
  if (minutes < 1) return 'just now';
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.round(minutes / 60);
  if (hours < 24) return `${hours} h ago`;
  return new Date(iso).toLocaleDateString(undefined, { day: 'numeric', month: 'short' });
}

/**
 * Derive an ISO timestamp for when this workspace item was last meaningfully updated.
 * We use the most recent version ref's createdAt if present, otherwise null (for items
 * that are still in progress and have not completed any agent run yet).
 */
function latestActivity(item) {
  let best = null;
  for (const v of (item.variants || [])) {
    for (const ver of (v.versions || [])) {
      if (ver.createdAt && (!best || ver.createdAt > best)) best = ver.createdAt;
    }
  }
  return best; // ISO string or null
}

/**
 * Load the saved snapshot from localStorage. Returns {} on any error.
 * Shape: { [itemId]: { inProgress: boolean, latestActivity: string|null } }
 */
function loadSnapshot(key) {
  try {
    return JSON.parse(localStorage.getItem(key) || '{}');
  } catch (_) {
    return {};
  }
}

function saveSnapshot(key, snapshot) {
  try {
    localStorage.setItem(key, JSON.stringify(snapshot));
  } catch (_) {}
}

function loadLastSeen(key) {
  try {
    return localStorage.getItem(key) || null;
  } catch (_) {
    return null;
  }
}

function saveLastSeen(key, iso) {
  try {
    localStorage.setItem(key, iso);
  } catch (_) {}
}

export function mount(container, widget, ctx = {}) {
  container.classList.add('widget-nb');
  const simulate = !!ctx.simulate;

  const SNAP_KEY = `nb_snap_${widget.id}`;
  const SEEN_KEY = `nb_last_seen_${widget.id}`;

  let items = [];        // current workspace items (derived for display)
  let unreadIds = new Set(); // ids of items we consider "new/changed"
  let open = false;
  let decisions = [];       // pending decisions (null API = no decisions endpoint here)
  let decisionCount = 0;
  let decisionsApi = true;
  const inboxUrl = (widget.config && widget.config.inboxUrl) || DEFAULT_INBOX_URL;

  function decisionHref(id) {
    const base = inboxUrl;
    return base + (base.includes('?') ? '&' : '?') + 'decision=' + encodeURIComponent(id);
  }

  // --- DOM scaffold ---

  const backdrop = el('div', 'nb-backdrop');
  backdrop.hidden = true;
  backdrop.setAttribute('aria-hidden', 'true');

  const trigger = el('button', 'nb-trigger');
  trigger.type = 'button';
  trigger.setAttribute('aria-label', 'Notifications');
  trigger.setAttribute('aria-haspopup', 'true');
  trigger.setAttribute('aria-expanded', 'false');
  trigger.appendChild(bellSvg());

  const badge = el('span', 'nb-badge');
  badge.hidden = true;
  badge.setAttribute('aria-live', 'polite');
  badge.setAttribute('aria-label', '');
  trigger.appendChild(badge);

  const panel = el('div', 'nb-panel');
  panel.setAttribute('role', 'dialog');
  panel.setAttribute('aria-label', 'Notifications');
  panel.hidden = true;

  const head = el('div', 'nb-panel-head');
  head.appendChild(el('div', 'nb-panel-title', 'Notifications'));
  const markBtn = el('button', 'nb-mark-read', 'Mark all read');
  markBtn.type = 'button';
  head.appendChild(markBtn);
  panel.appendChild(head);

  const list = el('div', 'nb-list');
  panel.appendChild(list);

  document.body.appendChild(backdrop);
  container.appendChild(trigger);
  container.appendChild(panel);

  // --- Interaction ---

  function openPanel() {
    open = true;
    panel.hidden = false;
    backdrop.hidden = false;
    trigger.setAttribute('aria-expanded', 'true');
    // Mark all read when panel opens.
    markAllRead();
  }

  function closePanel() {
    open = false;
    panel.hidden = true;
    backdrop.hidden = true;
    trigger.setAttribute('aria-expanded', 'false');
  }

  function markAllRead() {
    unreadIds.clear();
    saveLastSeen(SEEN_KEY, new Date().toISOString());
    updateBadge();
    renderList();
  }

  trigger.addEventListener('click', () => {
    if (open) closePanel(); else openPanel();
  });
  backdrop.addEventListener('click', closePanel);
  markBtn.addEventListener('click', markAllRead);

  // Close on Escape.
  document.addEventListener('keydown', e => {
    if (e.key === 'Escape' && open) closePanel();
  });

  // --- Badge ---

  function updateBadge() {
    const count = unreadIds.size + decisionCount;
    badge.hidden = count === 0;
    badge.setAttribute('aria-label', count > 0 ? `${count} unread notification${count === 1 ? '' : 's'}` : '');
  }

  // --- Render ---

  function renderList() {
    if (!items.length && !decisions.length) {
      list.replaceChildren(el('div', 'nb-empty', 'Nothing yet. Notifications about your brand appear here.'));
      return;
    }
    const decisionRows = decisions.slice(0, 5).map(d => {
      const row = el('a', 'nb-item');
      row.href = decisionHref(d.id);
      const dot = el('span', 'nb-dot');
      dot.setAttribute('aria-hidden', 'true');
      const body = el('div', 'nb-item-body');
      body.appendChild(el('div', 'nb-item-title', d.title));
      const meta = el('div', 'nb-item-meta');
      meta.appendChild(el('span', 'nb-status-progress', 'Waiting for you'));
      if (d.createdAt) meta.appendChild(el('span', null, ago(d.createdAt)));
      body.appendChild(meta);
      row.append(dot, body);
      return row;
    });
    const nodes = decisionRows.concat(items.slice(0, Math.max(0, 5 - decisionRows.length)).map(item => {
      const row = el('div', 'nb-item');
      const unread = unreadIds.has(item.id);
      const dot = el('span', unread ? 'nb-dot' : 'nb-dot nb-dot-read');
      dot.setAttribute('aria-hidden', 'true');
      const body = el('div', 'nb-item-body');
      body.appendChild(el('div', 'nb-item-title', item.title));
      const meta = el('div', 'nb-item-meta');
      const statusCls = item.done ? 'nb-status-done' : 'nb-status-progress';
      const statusText = item.done ? 'Ready' : 'In progress';
      meta.appendChild(el('span', statusCls, statusText));
      if (item.since) meta.appendChild(el('span', null, ago(item.since)));
      body.appendChild(meta);
      row.append(dot, body);
      return row;
    }));
    list.replaceChildren(...nodes);
  }

  // --- Derive notifications from workspace items ---

  function processWorkspaceItems(workItems) {
    const lastSeen = loadLastSeen(SEEN_KEY);
    const snapshot = loadSnapshot(SNAP_KEY);
    const newSnapshot = {};
    const newUnread = new Set(unreadIds); // keep existing unread

    for (const wi of workItems) {
      const activity = latestActivity(wi);
      const prevEntry = snapshot[wi.id];
      newSnapshot[wi.id] = { inProgress: wi.inProgress, latestActivity: activity };

      // Item is new (not in snapshot).
      if (!prevEntry) {
        if (!wi.inProgress) {
          // A completed item that appeared for the first time — it's ready.
          newUnread.add(wi.id);
        }
        continue;
      }

      // Item was in progress, now done — it completed.
      if (prevEntry.inProgress && !wi.inProgress) {
        newUnread.add(wi.id);
        continue;
      }

      // Activity timestamp moved past lastSeen (e.g. a re-generation finished).
      if (activity && lastSeen && activity > lastSeen && !wi.inProgress) {
        newUnread.add(wi.id);
      }
    }

    // Remove ids for items that no longer exist.
    for (const id of newUnread) {
      if (!workItems.some(w => w.id === id)) newUnread.delete(id);
    }

    saveSnapshot(SNAP_KEY, newSnapshot);
    unreadIds = newUnread;

    // Build display items (most recent first — DONE before IN-PROGRESS).
    items = workItems
      .slice()
      .sort((a, b) => {
        // Done items first, then by latest activity desc, then in-progress last.
        if (a.inProgress !== b.inProgress) return a.inProgress ? 1 : -1;
        const ta = latestActivity(a) || '';
        const tb = latestActivity(b) || '';
        return tb.localeCompare(ta);
      })
      .map(wi => ({
        id: wi.id,
        title: wi.title || 'Your brand',
        done: !wi.inProgress,
        since: latestActivity(wi),
      }));
  }

  // --- Load ---

  async function loadDecisions() {
    if (!decisionsApi) return;
    try {
      const opts = { credentials: 'include', headers: HEADERS };
      const countRes = await fetch('/api/client/decisions/count', opts);
      if (countRes.status === 404) { decisionsApi = false; return; }
      if (!countRes.ok) return;
      decisionCount = (await countRes.json()).pending || 0;
      if (decisionCount > 0) {
        const listRes = await fetch('/api/client/decisions', opts);
        decisions = listRes.ok ? await listRes.json() : [];
      } else {
        decisions = [];
      }
    } catch (_) { /* keep existing state */ }
  }

  async function load() {
    if (simulate) {
      items = SAMPLE.map(s => ({ ...s }));
      // In simulate mode: treat the first item as unread for demo purposes.
      unreadIds = new Set(['nb-s1']);
      updateBadge();
      if (open) renderList();
      return;
    }

    await loadDecisions();
    updateBadge();
    if (open) renderList();
    try {
      const res = await ctx.session.fetch('/api/client/workspace');
      if (!res.ok) return;
      const workItems = await res.json();
      processWorkspaceItems(workItems);
      updateBadge();
      if (open) renderList();
    } catch (_) { /* keep existing state */ }
  }

  // --- Initial render (before first load, so the panel isn't blank on open) ---
  renderList();
  load();

  // Re-render the list contents when the panel is opened so it's always current.
  const origOpen = openPanel;
  // Patch openPanel to also render list.
  trigger.addEventListener('click', () => {
    if (open) renderList(); // panel was just opened
  }, { capture: true });

  const offChanged = ctx.bus ? ctx.bus.on('decisions.changed', () => { if (container.isConnected) load(); }) : null;

  // --- Background poll ---
  if (!simulate) {
    const timer = setInterval(() => {
      if (!container.isConnected) { clearInterval(timer); return; }
      if (document.hidden) return;
      load();
    }, POLL_MS);
  }

  // --- Cleanup: remove backdrop when container is removed ---
  const observer = new MutationObserver(() => {
    if (!container.isConnected) {
      backdrop.remove();
      if (offChanged) offChanged();
      observer.disconnect();
    }
  });
  observer.observe(document.body, { childList: true, subtree: true });
}
