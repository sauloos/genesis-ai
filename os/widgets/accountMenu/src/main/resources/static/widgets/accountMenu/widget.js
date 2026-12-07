/**
 * Account menu widget — a floating button (top-right) with user initials that opens a
 * slide-out drawer containing account navigation and sign-out.
 */
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

function initials(name, email) {
  if (name && name.trim()) {
    const parts = name.trim().split(/\s+/);
    if (parts.length >= 2) return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
    return parts[0].slice(0, 2).toUpperCase();
  }
  return email ? email[0].toUpperCase() : '?';
}

// The links a tenant gets when it sets none. An app sets its own through the `items` config
// (a JSON array of {label, href, icon?}); "[]" shows only sign-out.
const DEFAULT_ITEMS = [
  { label: 'Account Settings', href: '/live/account?tab=profile', icon: '⚙' },
  { label: 'Subscription', href: '/live/account?tab=subscription', icon: '★' },
  { label: 'Connections', href: '/live/account?tab=connections', icon: '⇄' },
  { label: 'Support', href: '/live/account?tab=support', icon: '?' },
];

function parseItems(raw) {
  if (raw == null || raw === '') return DEFAULT_ITEMS;
  if (typeof raw === 'string') { try { raw = JSON.parse(raw); } catch (_) { return DEFAULT_ITEMS; } }
  if (!Array.isArray(raw)) return DEFAULT_ITEMS;
  return raw.filter(i => i && typeof i.label === 'string' && typeof i.href === 'string'
      && (i.href.startsWith('/') && !i.href.startsWith('//')))
    .map(i => ({ label: i.label, href: i.href, icon: typeof i.icon === 'string' ? i.icon : '' }));
}

function safePath(raw) {
  return typeof raw === 'string' && /^\/(?!\/)[^\s\\]*$/.test(raw.trim()) ? raw.trim() : '';
}

async function loadSpaces(ctx) {
  if (ctx.simulate) {
    return [
      { id: 'sim-new', name: 'New brand', detail: 'Being created', active: true },
      { id: 'sim-1', name: 'Your business', detail: null, active: false },
    ];
  }
  try {
    const res = await fetch('/api/client/workspace/spaces', { credentials: 'same-origin', headers: HEADERS });
    if (!res.ok) return [];
    const body = await res.json();
    return Array.isArray(body) ? body.filter(s => s && s.id && s.name) : [];
  } catch (_) { return []; }
}

function brandInitials(name) {
  const words = String(name).trim().split(/\s+/).filter(Boolean);
  if (!words.length) return '?';
  return (words.length > 1 ? words[0][0] + words[1][0] : words[0].slice(0, 2)).toUpperCase();
}

async function loadUnfinished(ctx) {
  if (ctx.simulate) {
    return [{ name: 'Flower Shop ABC', flowName: 'Get started', pageName: 'Questionnaire', url: '/live/get-started?resume=0a1b2c3d4e5f', answered: 23 }];
  }
  try {
    const res = await fetch('/api/client/flows/unfinished', { credentials: 'same-origin', headers: HEADERS });
    if (!res.ok) return [];
    const body = await res.json();
    return Array.isArray(body) ? body.filter(u => u && safePath(u.url)) : [];
  } catch (_) { return []; }
}

/** The address with ?fresh=1, which tells the flow page to start a new session. */
function freshUrl(url) {
  const u = new URL(url, window.location.origin);
  u.searchParams.set('fresh', '1');
  return u.pathname + u.search;
}

/** The resume key of this page's own flow session (the same one-way hash the server lists), or null. */
async function currentKey(ctx) {
  const token = ctx.session && ctx.session.token;
  if (!token || !(window.crypto && window.crypto.subtle)) return null;
  try {
    const hash = await window.crypto.subtle.digest('SHA-256', new TextEncoder().encode(String(token)));
    return Array.from(new Uint8Array(hash).slice(0, 12), b => b.toString(16).padStart(2, '0')).join('');
  } catch (_) { return null; }
}

/** Whether this page's own session is still on a page that asks questions: true, false, or null when unknown. */
async function answeringHere(ctx, key) {
  if (!key || ctx.simulate) return null;
  try {
    const res = await fetch(`/api/client/flows/here?key=${encodeURIComponent(key)}`, { credentials: 'same-origin', headers: HEADERS });
    if (!res.ok) return null;
    const body = await res.json();
    return typeof body.answering === 'boolean' ? body.answering : null;
  } catch (_) { return null; }
}

function resumeKeyOf(url) {
  try { return new URL(url, window.location.origin).searchParams.get('resume'); } catch (_) { return null; }
}

function samePath(url) {
  return String(url).split(/[?#]/)[0].replace(/\/+$/, '') === window.location.pathname.replace(/\/+$/, '');
}

function brandRow(tag, markText, nameText, detailText, tailText, tailClass) {
  const row = document.createElement(tag);
  row.className = 'am-brand';
  const mark = document.createElement('span');
  mark.className = 'am-brand-mark';
  mark.setAttribute('aria-hidden', 'true');
  mark.textContent = markText;
  const text = document.createElement('span');
  text.className = 'am-brand-text';
  const name = document.createElement('span');
  name.className = 'am-brand-name';
  name.textContent = nameText;
  text.appendChild(name);
  if (detailText) {
    const detail = document.createElement('span');
    detail.className = 'am-brand-detail';
    detail.textContent = detailText;
    text.appendChild(detail);
  }
  const tail = document.createElement('span');
  tail.className = tailClass;
  tail.textContent = tailText;
  row.append(mark, text, tail);
  return row;
}

function unfinishedText(u) {
  const answered = Number(u.answered) || 0;
  const so = `${answered} answer${answered === 1 ? '' : 's'} so far`;
  return {
    // Named by what the client already told us (the business name); until then, where they are.
    label: u.name || u.pageName || u.flowName || 'Where you left off',
    detail: u.name ? `Not finished · ${so}` : `${u.flowName && u.pageName ? u.flowName + ' · ' : ''}${so}`,
    mark: u.name ? brandInitials(u.name) : '…',
  };
}

/** "Your brands": every brand opens its home (the current one without switching), and a flow the
 *  client left part-answered gets its own "Continue" row. The questionnaire this page is showing
 *  is the brand they are on: it leads the list as "You're here", named once they have given it. */
function renderBrands(section, spaces, unfinished, hereKey, answering, homeUrl, newUrl, ctx, close) {
  section.replaceChildren();
  const here = hereKey ? unfinished.find(u => resumeKeyOf(u.url) === hereKey) : null;
  const onNewFlow = !!newUrl && samePath(newUrl) && !samePath(homeUrl);
  // Past the questions (their brand is being made, or its directions are showing), the brand
  // they are on is the current one, not a new brand.
  const watching = !here && onNewFlow && answering === false;
  // A new questionnaire with nothing answered yet is still the brand they are making.
  const startingNew = !here && onNewFlow && !watching;
  if (!section.isConnected || (!spaces.length && !unfinished.length && !startingNew)) {
    section.hidden = true;
    return;
  }
  const heading = document.createElement('h2');
  heading.className = 'am-brands-heading';
  heading.id = `am-brands-${Math.random().toString(36).slice(2, 8)}`;
  heading.textContent = 'Your brands';
  section.setAttribute('aria-labelledby', heading.id);
  section.appendChild(heading);
  const status = document.createElement('p');
  status.className = 'am-brands-status';
  status.setAttribute('role', 'status');
  const onHome = samePath(homeUrl);
  const inQuestionnaire = !!here || startingNew;

  if (here || startingNew) {
    const t = here && here.name ? unfinishedText(here)
      : { label: 'New brand', detail: here ? unfinishedText(here).detail.replace(/^.* · /, '') : 'Not started yet', mark: '+' };
    const row = brandRow('div', t.mark, t.label, t.detail, "You're here", 'am-brand-here');
    row.classList.add('am-brand-active');
    row.setAttribute('aria-current', 'page');
    section.appendChild(row);
  }

  for (const space of spaces) {
    if (space.active && (onHome || watching)) {
      const row = brandRow('div', brandInitials(space.name), space.name, space.detail, "You're here", 'am-brand-here');
      row.classList.add('am-brand-active');
      row.setAttribute('aria-current', 'page');
      section.appendChild(row);
      continue;
    }
    if (space.active) {
      // The current brand: straight to its home, nothing to switch. In a questionnaire for another
      // brand it is just one of their brands.
      const row = brandRow('a', brandInitials(space.name), space.name,
        inQuestionnaire ? space.detail : (space.detail || 'Current brand'), 'Home →', 'am-brand-go');
      if (!inQuestionnaire) row.classList.add('am-brand-active');
      row.href = homeUrl;
      row.setAttribute('aria-label', `Open ${space.name} home`);
      row.addEventListener('click', e => {
        if (ctx.simulate) { e.preventDefault(); status.textContent = `Would open ${space.name} (preview).`; return; }
        close();
      });
      section.appendChild(row);
      continue;
    }
    const row = brandRow('button', brandInitials(space.name), space.name, space.detail, 'Open →', 'am-brand-go');
    row.type = 'button';
    row.setAttribute('aria-label', `Open ${space.name}`);
    row.addEventListener('click', async () => {
      if (ctx.simulate) { status.textContent = `Would open ${space.name} (preview).`; return; }
      row.disabled = true;
      status.textContent = `Opening ${space.name}…`;
      try {
        const res = await fetch('/api/client/workspace/spaces/active', {
          method: 'PUT', credentials: 'same-origin', headers: HEADERS, body: JSON.stringify({ id: space.id }),
        });
        if (!res.ok) throw new Error(String(res.status));
        window.location.href = homeUrl;
      } catch (_) {
        row.disabled = false;
        status.textContent = `We could not open ${space.name}. Try again.`;
      }
    });
    section.appendChild(row);
  }

  for (const u of unfinished) {
    if (u === here) continue;
    const url = safePath(u.url);
    const { label, detail, mark } = unfinishedText(u);
    const row = brandRow('a', mark, label, detail, 'Continue →', 'am-brand-go');
    row.classList.add('am-brand-unfinished');
    row.href = url;
    row.setAttribute('aria-label', `Continue ${label}`);
    row.addEventListener('click', e => {
      if (ctx.simulate) { e.preventDefault(); status.textContent = `Would continue ${label} (preview).`; return; }
      close();
    });
    section.appendChild(row);
  }

  if (newUrl && !startingNew) {
    const row = brandRow('a', '+', 'New brand', 'Start another questionnaire', '', 'am-brand-go');
    row.classList.add('am-brand-new');
    row.href = freshUrl(newUrl);
    row.addEventListener('click', e => {
      if (ctx.simulate) { e.preventDefault(); status.textContent = 'Would start a new brand (preview).'; return; }
      close();
    });
    section.appendChild(row);
  }
  section.appendChild(status);
  section.hidden = false;
}

export async function mount(container, widget, ctx = {}) {
  // placement 'inline' renders in normal flow (for the header slot) instead of floating.
  let cfg = widget.config || {};
  if (typeof cfg === 'string') { try { cfg = JSON.parse(cfg) || {}; } catch (_) { cfg = {}; } }
  if (cfg.placement === 'inline') container.classList.add('am-inline');
  // --- trigger button ---
  const btn = document.createElement('button');
  btn.type = 'button';
  btn.className = 'am-trigger';
  btn.setAttribute('aria-label', 'Account menu');

  const avatarEl = document.createElement('span');
  avatarEl.className = 'am-avatar';
  avatarEl.textContent = ctx.simulate ? 'JD' : '…';
  btn.appendChild(avatarEl);
  container.appendChild(btn);

  // --- backdrop + drawer ---
  const backdrop = document.createElement('div');
  backdrop.className = 'am-backdrop';
  backdrop.setAttribute('aria-hidden', 'true');

  const drawer = document.createElement('aside');
  drawer.className = 'am-drawer';
  drawer.setAttribute('role', 'dialog');
  drawer.setAttribute('aria-modal', 'true');
  drawer.setAttribute('aria-label', 'Account menu');
  drawer.setAttribute('tabindex', '-1');
  drawer.inert = true;

  const header = document.createElement('div');
  header.className = 'am-header';

  const userInfo = document.createElement('div');
  userInfo.className = 'am-user-info';

  const nameEl = document.createElement('strong');
  nameEl.className = 'am-user-name';
  nameEl.textContent = ctx.simulate ? 'Jane Doe' : 'Loading…';

  const emailEl = document.createElement('span');
  emailEl.className = 'am-user-email';
  emailEl.textContent = ctx.simulate ? 'jane@example.com' : '';

  userInfo.appendChild(nameEl);
  userInfo.appendChild(emailEl);

  const closeBtn = document.createElement('button');
  closeBtn.type = 'button';
  closeBtn.className = 'am-close';
  closeBtn.setAttribute('aria-label', 'Close account menu');
  closeBtn.innerHTML = '&times;';

  header.appendChild(userInfo);
  header.appendChild(closeBtn);
  drawer.appendChild(header);

  // Non-blocking "Email not confirmed" notice. Hidden until /api/auth/me says the account is
  // unconfirmed; nothing in the product waits on it.
  const showNotice = cfg.showEmailNotice !== false && cfg.showEmailNotice !== 'false';
  const notice = document.createElement('div');
  notice.className = 'am-email-notice';
  notice.hidden = true;
  notice.setAttribute('role', 'status');
  const noticeText = document.createElement('span');
  noticeText.className = 'am-email-notice-text';
  noticeText.textContent = 'Email not confirmed.';
  const resendBtn = document.createElement('button');
  resendBtn.type = 'button';
  resendBtn.className = 'am-email-resend';
  resendBtn.textContent = 'Resend';
  notice.appendChild(noticeText);
  notice.appendChild(resendBtn);
  drawer.appendChild(notice);
  const dot = document.createElement('span');
  dot.className = 'am-trigger-dot';
  dot.hidden = true;
  dot.setAttribute('aria-hidden', 'true');
  btn.appendChild(dot);

  function showUnconfirmed() {
    notice.hidden = false;
    dot.hidden = false;
  }
  resendBtn.addEventListener('click', async () => {
    if (ctx.simulate) { noticeText.textContent = 'Confirmation email sent.'; return; }
    resendBtn.disabled = true;
    try {
      const r = await fetch('/api/auth/confirm-email/resend', { method: 'POST', credentials: 'same-origin', headers: HEADERS });
      if (r.status === 429) noticeText.textContent = 'Please wait a few minutes before asking again.';
      else if (r.ok) {
        const body = await r.json().catch(() => ({}));
        if (body.status === 'confirmed') { notice.hidden = true; dot.hidden = true; return; }
        noticeText.textContent = 'Confirmation email sent. Check your inbox.';
        resendBtn.hidden = true;
        return;
      } else noticeText.textContent = 'Could not send it just now.';
    } catch (_) {
      noticeText.textContent = 'Could not send it just now.';
    }
    resendBtn.disabled = false;
  });
  if (showNotice && ctx.simulate) showUnconfirmed();

  // "Your brands": the client's workspaces from the core endpoint the header switcher uses, so a
  // client in the middle of a new brand can go back to another brand's home. Hidden below two.
  const brands = document.createElement('section');
  brands.className = 'am-brands';
  brands.hidden = true;
  drawer.appendChild(brands);

  const nav = document.createElement('nav');
  nav.className = 'am-nav';

  const menuItems = parseItems(cfg.items);

  menuItems.forEach(({ label, href, icon }) => {
    const a = document.createElement('a');
    a.href = href;
    a.className = 'am-nav-item';
    a.innerHTML = `<span class="am-nav-icon" aria-hidden="true">${icon}</span><span>${label}</span>`;
    nav.appendChild(a);
  });

  // The support address is shown as text, not hidden behind a mailto link.
  const supportEmail = (widget && widget.config && widget.config.supportEmail) || 'support@genesisbrands.ai';
  const supportNote = document.createElement('p');
  supportNote.className = 'am-support-note';
  supportNote.textContent = `Need help? ${supportEmail}`;

  // Sign out button
  const signOutBtn = document.createElement('button');
  signOutBtn.type = 'button';
  signOutBtn.className = 'am-nav-item am-signout';
  signOutBtn.innerHTML = `<span class="am-nav-icon" aria-hidden="true">↩</span><span>Sign out</span>`;
  signOutBtn.onclick = async () => {
    if (ctx.simulate) return; // never sign anyone out in preview
    signOutBtn.disabled = true;
    try {
      await fetch('/api/auth/logout', { method: 'POST', credentials: 'same-origin', headers: HEADERS });
    } catch (_) { /* best-effort */ }
    window.location.href = '/login';
  };

  nav.appendChild(signOutBtn);
  drawer.appendChild(nav);
  drawer.appendChild(supportNote);

  document.body.appendChild(backdrop);
  document.body.appendChild(drawer);

  // --- open/close helpers ---
  function openDrawer() {
    drawer.inert = false;
    drawer.classList.add('am-open');
    backdrop.classList.add('am-open');
    drawer.focus();
  }
  function closeDrawer() {
    drawer.classList.remove('am-open');
    backdrop.classList.remove('am-open');
    drawer.inert = true;
    btn.focus();
  }

  btn.addEventListener('click', openDrawer);
  closeBtn.addEventListener('click', closeDrawer);
  backdrop.addEventListener('click', closeDrawer);
  drawer.addEventListener('keydown', e => {
    if (e.key === 'Escape') closeDrawer();
  });

  const showBrands = cfg.showBrands !== false && cfg.showBrands !== 'false';
  const homeUrl = safePath(cfg.brandHomeUrl) || '/live/home';
  const newUrl = typeof cfg.newBrandUrl === 'string' ? safePath(cfg.newBrandUrl) : '/live/get-started';
  // Loaded on mount and again each time the menu opens: a questionnaire is one long page, and the
  // brand it is for gets its name while the client answers.
  let brandsLoad = 0;
  function refreshBrands() {
    if (!showBrands) return;
    const n = ++brandsLoad;
    Promise.all([loadSpaces(ctx), loadUnfinished(ctx), currentKey(ctx).then(k => answeringHere(ctx, k).then(a => [k, a]))])
      .then(([spaces, unfinished, [hereKey, answering]]) => {
        if (n === brandsLoad) renderBrands(brands, spaces, unfinished, hereKey, answering, homeUrl, newUrl, ctx, closeDrawer);
      })
      .catch(() => {});
  }
  refreshBrands();
  btn.addEventListener('click', refreshBrands);

  // --- fetch profile (skip in simulate mode) ---
  if (ctx.simulate) return;

  // The signed-in identity comes from the core session endpoint, so every tenant has it.
  try {
    const res = await fetch('/api/auth/me', { credentials: 'same-origin', headers: HEADERS });
    const me = res && res.ok ? await res.json() : null;
    if (me && me.authenticated) {
      avatarEl.textContent = initials(me.name, me.email);
      nameEl.textContent = me.name || me.email || '';
      emailEl.textContent = me.email || '';
      if (showNotice && me.emailConfirmed === false) showUnconfirmed();
    }
  } catch (_) {
    // non-fatal — keep placeholder initials, no notice
  }
}
