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

  const nav = document.createElement('nav');
  nav.className = 'am-nav';

  const menuItems = [
    { label: 'Account Settings', href: '/live/account?tab=profile', icon: '⚙' },
    { label: 'Subscription', href: '/live/account?tab=subscription', icon: '★' },
    { label: 'Connections', href: '/live/account?tab=connections', icon: '⇄' },
    { label: 'Support', href: '/live/account?tab=support', icon: '?' },
  ];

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

  try {
    const res = await fetch('/api/client/account/profile', { credentials: 'same-origin', headers: HEADERS });
    if (res && res.ok) {
      const profile = await res.json();
      const ini = initials(profile.name, profile.email);
      avatarEl.textContent = ini;
      nameEl.textContent = profile.name || profile.email;
      emailEl.textContent = profile.email || '';
    }
  } catch (_) {
    // non-fatal — keep placeholder initials
  }
}
