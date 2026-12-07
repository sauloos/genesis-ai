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

function renderBrands(section, spaces, homeUrl, ctx) {
  if (!section.isConnected || spaces.length < 2) return;
  const heading = document.createElement('h2');
  heading.className = 'am-brands-heading';
  heading.id = `am-brands-${Math.random().toString(36).slice(2, 8)}`;
  heading.textContent = 'Your brands';
  section.setAttribute('aria-labelledby', heading.id);
  section.appendChild(heading);
  const status = document.createElement('p');
  status.className = 'am-brands-status';
  status.setAttribute('role', 'status');

  for (const space of spaces) {
    const row = document.createElement(space.active ? 'div' : 'button');
    row.className = 'am-brand' + (space.active ? ' am-brand-active' : '');
    if (!space.active) row.type = 'button';
    else row.setAttribute('aria-current', 'true');
    const mark = document.createElement('span');
    mark.className = 'am-brand-mark';
    mark.setAttribute('aria-hidden', 'true');
    mark.textContent = brandInitials(space.name);
    const text = document.createElement('span');
    text.className = 'am-brand-text';
    const name = document.createElement('span');
    name.className = 'am-brand-name';
    name.textContent = space.name;
    text.appendChild(name);
    if (space.detail) {
      const detail = document.createElement('span');
      detail.className = 'am-brand-detail';
      detail.textContent = space.detail;
      text.appendChild(detail);
    }
    const tail = document.createElement('span');
    tail.className = space.active ? 'am-brand-here' : 'am-brand-go';
    tail.textContent = space.active ? "You're here" : 'Open →';
    row.append(mark, text, tail);
    if (!space.active) {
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
    }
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
  if (showBrands) loadSpaces(ctx).then(spaces => renderBrands(brands, spaces, homeUrl, ctx)).catch(() => {});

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
