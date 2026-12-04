/**
 * Account settings widget — four tabs: Profile, Security, Subscription, Support.
 * Calls /api/client/account/* (brands/app AccountController).
 */
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

// ── Simulate data ──────────────────────────────────────────────────────────

const SAMPLE_PROFILE = { id: 'sample', name: 'Jane Doe', email: 'jane@example.com', createdAt: new Date().toISOString() };
const SAMPLE_BRANDS = [{ brandKey: 'name:hearth', brandName: 'Hearth', legalName: 'Hearth Bakery Ltd', active: true }];
const SAMPLE_SUBSCRIPTION = { packageKey: 'package.medium', packageLabel: 'Growth', createdAt: new Date().toISOString(), expiresAt: null };

const FAQ = [
  {
    q: 'How do I regenerate my brand assets?',
    a: 'Open the Brand Dashboard, find the asset you want to update, and click the regenerate button. You can optionally leave feedback to guide the new version.',
  },
  {
    q: 'How do I share my brand book?',
    a: 'On the Brand Dashboard, click "Download" next to your brand book to get a PDF you can share with your team, printers, or partners.',
  },
  {
    q: 'How do I upgrade my plan?',
    a: 'Click "Upgrade" on your plan card, or visit /live/subscribe. Plan upgrades take effect immediately.',
  },
  {
    q: 'How do I connect my brand to external tools?',
    a: 'Go to Connections in your account menu. From there you can generate API keys to connect Genesis AI to your own tools and workflows.',
  },
];

// ── Helpers ────────────────────────────────────────────────────────────────

function apiFetch(ctx, path, init) {
  // /api/client/* are plain API routes, not flow-session routes: never go through ctx.session.fetch.
  return fetch(path, { credentials: 'same-origin', ...init, headers: { ...HEADERS, ...(init && init.headers) } });
}

function formatDate(iso) {
  if (!iso) return '—';
  try {
    return new Date(iso).toLocaleDateString(undefined, { year: 'numeric', month: 'long', day: 'numeric' });
  } catch (_) {
    return iso;
  }
}

function flash(el, msg, ok) {
  el.textContent = msg;
  el.className = 'acs-flash ' + (ok ? 'acs-flash-ok' : 'acs-flash-err');
  el.style.display = '';
  setTimeout(() => { el.style.display = 'none'; }, 4000);
}

// ── Tab renderers ──────────────────────────────────────────────────────────

function renderProfile(panel, ctx) {
  panel.innerHTML = '<p class="acs-loading">Loading…</p>';

  async function load() {
    try {
      const res = await apiFetch(ctx, '/api/client/account/profile');
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      return await res.json();
    } catch (_) {
      return null;
    }
  }

  async function init() {
    const profile = ctx.simulate ? SAMPLE_PROFILE : await load();
    if (!profile) {
      panel.innerHTML = '<p class="acs-error">Could not load profile.</p>';
      return;
    }

    panel.innerHTML = `
      <form class="acs-form" id="acs-profile-form" novalidate>
        <div class="acs-field">
          <label class="acs-label" for="acs-name">Name</label>
          <input class="acs-input" id="acs-name" type="text" value="${escHtml(profile.name || '')}" autocomplete="name" />
        </div>
        <div class="acs-field">
          <label class="acs-label" for="acs-email">Email</label>
          <input class="acs-input" id="acs-email" type="email" value="${escHtml(profile.email || '')}" autocomplete="email" />
        </div>
        <div class="acs-actions">
          <button class="acs-btn-primary" type="submit">Save changes</button>
        </div>
        <p class="acs-flash" style="display:none"></p>
      </form>
      <section class="acs-legal" hidden>
        <h3 class="acs-section-title">Legal name</h3>
        <p class="acs-hint">The registered name for invoices and contracts, if it differs from your brand name. We never put it on your logo or products.</p>
        <div class="acs-legal-list"></div>
      </section>
    `;

    renderLegalNames(panel.querySelector('.acs-legal'), ctx);

    if (ctx.simulate) return;

    panel.querySelector('#acs-profile-form').addEventListener('submit', async e => {
      e.preventDefault();
      const btn = panel.querySelector('[type="submit"]');
      const flashEl = panel.querySelector('.acs-flash');
      const submittedEmail = panel.querySelector('#acs-email').value.trim();
      btn.disabled = true;
      btn.textContent = 'Saving…';
      try {
        const res = await apiFetch(ctx, '/api/client/account/profile', {
          method: 'PATCH',
          headers: HEADERS,
          body: JSON.stringify({
            name: panel.querySelector('#acs-name').value.trim(),
            email: submittedEmail,
          }),
        });
        if (!res.ok) {
          const err = await res.json().catch(() => ({}));
          flash(flashEl, err.message || `Error ${res.status}`, false);
        } else {
          const data = await res.json().catch(() => ({}));
          if (data.pending) {
            flash(flashEl,
              `Check your inbox — we've sent a verification link to ${escHtml(submittedEmail)}. Your email will update once confirmed.`,
              true);
          } else {
            flash(flashEl, 'Profile updated.', true);
          }
        }
      } catch (_) {
        flash(flashEl, 'Could not save. Try again.', false);
      } finally {
        btn.disabled = false;
        btn.textContent = 'Save changes';
      }
    });
  }

  init();
}

async function renderLegalNames(section, ctx) {
  let brands = SAMPLE_BRANDS;
  if (!ctx.simulate) {
    try {
      const res = await apiFetch(ctx, '/api/client/account/brands');
      brands = res.ok ? await res.json() : [];
    } catch (_) {
      brands = [];
    }
  }
  const named = brands.filter(b => b.brandKey && b.brandKey.startsWith('name:'));
  if (!named.length) return;
  section.hidden = false;
  const list = section.querySelector('.acs-legal-list');
  const many = named.length > 1;
  named.forEach((b, i) => {
    const form = document.createElement('form');
    form.className = 'acs-form acs-legal-form';
    form.noValidate = true;
    const id = `acs-legal-${i}`;
    form.innerHTML = `
      <div class="acs-field">
        <label class="acs-label" for="${id}">${many ? escHtml(b.brandName) : 'Registered name'}</label>
        <input class="acs-input" id="${id}" type="text" maxlength="200"
               placeholder="e.g. ${escHtml(b.brandName)} Ltd" value="${escHtml(b.legalName || '')}" autocomplete="organization" />
      </div>
      <div class="acs-actions">
        <button class="acs-btn-primary" type="submit">Save legal name</button>
      </div>
      <p class="acs-flash" style="display:none"></p>`;
    list.appendChild(form);
    if (ctx.simulate) return;
    form.addEventListener('submit', async e => {
      e.preventDefault();
      const btn = form.querySelector('[type="submit"]');
      const flashEl = form.querySelector('.acs-flash');
      btn.disabled = true;
      try {
        const res = await apiFetch(ctx, '/api/client/account/brands/legal-name', {
          method: 'PATCH',
          body: JSON.stringify({ brandKey: b.brandKey, legalName: form.querySelector('input').value.trim() }),
        });
        if (!res.ok) {
          const err = await res.json().catch(() => ({}));
          flash(flashEl, err.message || 'Could not save. Try again.', false);
        } else {
          flash(flashEl, 'Legal name saved.', true);
        }
      } catch (_) {
        flash(flashEl, 'Could not save. Try again.', false);
      } finally {
        btn.disabled = false;
      }
    });
  });
}

function renderSecurity(panel, ctx) {
  panel.innerHTML = `
    <form class="acs-form" id="acs-pw-form" novalidate>
      <div class="acs-field">
        <label class="acs-label" for="acs-cur-pw">Current password</label>
        <input class="acs-input" id="acs-cur-pw" type="password" autocomplete="current-password" />
      </div>
      <div class="acs-field">
        <label class="acs-label" for="acs-new-pw">New password</label>
        <input class="acs-input" id="acs-new-pw" type="password" autocomplete="new-password" placeholder="At least 8 characters" />
      </div>
      <div class="acs-field">
        <label class="acs-label" for="acs-confirm-pw">Confirm new password</label>
        <input class="acs-input" id="acs-confirm-pw" type="password" autocomplete="new-password" />
      </div>
      <div class="acs-actions">
        <button class="acs-btn-primary" type="submit">Change password</button>
      </div>
      <p class="acs-flash" style="display:none"></p>
    </form>
  `;

  if (ctx.simulate) return;

  panel.querySelector('#acs-pw-form').addEventListener('submit', async e => {
    e.preventDefault();
    const btn = panel.querySelector('[type="submit"]');
    const flashEl = panel.querySelector('.acs-flash');
    const currentPw = panel.querySelector('#acs-cur-pw').value;
    const newPw = panel.querySelector('#acs-new-pw').value;
    const confirmPw = panel.querySelector('#acs-confirm-pw').value;

    if (newPw.length < 8) {
      flash(flashEl, 'New password must be at least 8 characters.', false);
      return;
    }
    if (newPw !== confirmPw) {
      flash(flashEl, 'Passwords do not match.', false);
      return;
    }

    btn.disabled = true;
    btn.textContent = 'Saving…';
    try {
      const res = await apiFetch(ctx, '/api/client/account/change-password', {
        method: 'POST',
        headers: HEADERS,
        body: JSON.stringify({ currentPassword: currentPw, newPassword: newPw }),
      });
      if (res.status === 204 || res.ok) {
        panel.querySelector('#acs-cur-pw').value = '';
        panel.querySelector('#acs-new-pw').value = '';
        panel.querySelector('#acs-confirm-pw').value = '';
        flash(flashEl, 'Password changed successfully.', true);
      } else {
        const err = await res.json().catch(() => ({}));
        flash(flashEl, err.message || `Error ${res.status}`, false);
      }
    } catch (_) {
      flash(flashEl, 'Could not change password. Try again.', false);
    } finally {
      btn.disabled = false;
      btn.textContent = 'Change password';
    }
  });
}

function renderSubscription(panel, ctx) {
  panel.innerHTML = '<p class="acs-loading">Loading…</p>';

  async function init() {
    let sub = SAMPLE_SUBSCRIPTION;
    if (!ctx.simulate) {
      try {
        const res = await apiFetch(ctx, '/api/client/account/subscription');
        if (res.ok) sub = await res.json();
      } catch (_) {
        panel.innerHTML = '<p class="acs-error">Could not load subscription.</p>';
        return;
      }
    }

    const hasPaidPlan = !!sub.packageKey;

    // Billing portal button — only shown for paid plans
    let billingPortalHtml = '';
    if (ctx.simulate) {
      billingPortalHtml = `
        <button class="acs-btn-secondary acs-billing-btn" disabled title="Not available in preview">Manage billing <span class="acs-billing-note">(Stripe not active)</span></button>
      `;
    } else if (hasPaidPlan) {
      billingPortalHtml = `<button class="acs-btn-secondary acs-billing-btn" id="acs-billing-portal-btn">Manage billing</button>`;
    }

    panel.innerHTML = `
      <div class="acs-sub-card">
        <div class="acs-sub-plan">
          <span class="acs-plan-chip">${escHtml(sub.packageLabel || 'Free')}</span>
        </div>
        ${sub.createdAt ? `<p class="acs-sub-meta">Active since ${formatDate(sub.createdAt)}</p>` : ''}
        ${sub.expiresAt ? `<p class="acs-sub-meta">Renews ${formatDate(sub.expiresAt)}</p>` : ''}
        ${billingPortalHtml ? `<div class="acs-sub-billing">${billingPortalHtml}</div>` : ''}
      </div>
      <div class="acs-sub-info">
        ${hasPaidPlan
          ? `<p>Your <strong>${escHtml(sub.packageLabel)}</strong> plan gives you access to AI brand generation, the Brand Consultant, improvement runs and social asset creation. For higher limits, upgrade your plan.</p>`
          : `<p>You are on the <strong>Free</strong> tier. Purchase a plan to unlock brand generation, the Consultant and social asset creation.</p>`}
      </div>
    `;

    if (!ctx.simulate && hasPaidPlan) {
      const billingBtn = panel.querySelector('#acs-billing-portal-btn');
      if (billingBtn) {
        billingBtn.addEventListener('click', async () => {
          billingBtn.disabled = true;
          billingBtn.textContent = 'Opening…';
          try {
            const res = await apiFetch(ctx, '/api/client/account/billing-portal', { method: 'POST' });
            if (res.ok) {
              const data = await res.json();
              window.open(data.url, '_blank', 'noopener,noreferrer');
            } else if (res.status === 404) {
              // No Stripe subscription — hide the button silently
              billingBtn.closest('.acs-sub-billing')?.remove();
            } else {
              billingBtn.disabled = false;
              billingBtn.textContent = 'Manage billing';
            }
          } catch (_) {
            billingBtn.disabled = false;
            billingBtn.textContent = 'Manage billing';
          }
        });
      }
    }
  }

  init();
}

function renderConnections(panel, ctx) {
  panel.innerHTML = '';
  const types = ['channelConnections', 'agentConnections'];
  if (typeof ctx.mountWidget !== 'function') {
    panel.innerHTML = '<p class="acs-loading">Connections are not available here.</p>';
    return;
  }
  types.forEach(type => {
    const holder = document.createElement('div');
    holder.className = 'acs-connections-slot';
    panel.appendChild(holder);
    Promise.resolve(ctx.mountWidget(type, holder, {})).catch(() => holder.remove());
  });
}

function renderSupport(panel, config) {
  const email = (config && config.supportEmail) || 'support@genesisbrands.ai';
  const faqHtml = FAQ.map(({ q, a }) => `
    <details class="acs-faq-item">
      <summary class="acs-faq-q">${escHtml(q)}</summary>
      <p class="acs-faq-a">${escHtml(a)}</p>
    </details>
  `).join('');

  panel.innerHTML = `
    <div class="acs-support-contact">
      <p>Need help? Email us at
        <a class="acs-support-link" href="mailto:${escHtml(email)}">${escHtml(email)}</a>.
        We typically respond within one business day.
      </p>
    </div>
    <h3 class="acs-faq-heading">Frequently asked questions</h3>
    <div class="acs-faq">${faqHtml}</div>
  `;
}

// ── Escape helper ──────────────────────────────────────────────────────────

function escHtml(str) {
  return String(str ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

// ── Mount ─────────────────────────────────────────────────────────────────

export function mount(container, widget, ctx = {}) {
  const TABS = [
    { key: 'profile', label: 'Profile' },
    { key: 'security', label: 'Security' },
    { key: 'subscription', label: 'Subscription' },
    { key: 'connections', label: 'Connections' },
    { key: 'support', label: 'Support' },
  ];
  const config = (widget && widget.config) || {};

  // Check for email verification outcome in the URL
  let globalBanner = '';
  try {
    const params = new URLSearchParams(window.location.search);
    if (params.get('emailVerified') === 'true') {
      globalBanner = '<p class="acs-flash acs-flash-ok acs-banner">Your email address has been updated successfully.</p>';
    } else if (params.get('emailError') === 'true') {
      globalBanner = '<p class="acs-flash acs-flash-err acs-banner">Email verification failed. The link may have expired — please try again.</p>';
    }
  } catch (_) { /* ignore */ }

  container.innerHTML = `
    <div class="acs-root">
      ${globalBanner}
      <div class="acs-tabs" role="tablist"></div>
      <div class="acs-panel"></div>
    </div>
  `;

  const tablist = container.querySelector('.acs-tabs');
  const panel = container.querySelector('.acs-panel');

  let activeTab = 'profile';

  function activateTab(key) {
    activeTab = key;
    tablist.querySelectorAll('.acs-tab').forEach(t => {
      const active = t.dataset.tab === key;
      t.classList.toggle('acs-tab-active', active);
      t.setAttribute('aria-selected', String(active));
    });
    panel.innerHTML = '';
    if (key === 'profile') renderProfile(panel, ctx);
    else if (key === 'security') renderSecurity(panel, ctx);
    else if (key === 'subscription') renderSubscription(panel, ctx);
    else if (key === 'connections') renderConnections(panel, ctx);
    else if (key === 'support') renderSupport(panel, config);
  }

  TABS.forEach(({ key, label }) => {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.role = 'tab';
    btn.className = 'acs-tab';
    btn.dataset.tab = key;
    btn.textContent = label;
    btn.setAttribute('aria-selected', 'false');
    btn.addEventListener('click', () => activateTab(key));
    tablist.appendChild(btn);
  });

  let initial = 'profile';
  try {
    const t = new URLSearchParams(window.location.search).get('tab');
    if (t && TABS.some(x => x.key === t)) initial = t;
  } catch (_) { /* ignore */ }
  activateTab(initial);
}
