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
