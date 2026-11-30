/**
 * Account status widget — shows the signed-in client's subscription tier and quota usage.
 * Calls GET /api/client/quota (brands/app only); handles 401 (not signed in) gracefully.
 */
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const TIER_LABELS = {
  'starter': 'Starter',
  'growth': 'Growth',
  'pro': 'Professional',
};

const SAMPLE_STATUS = {
  tierKey: 'growth',
  consultantRoundsRemaining: 44,
  consultantRoundsPerWeek: 60,
  improvementRunsRemaining: 7,
  improvementRunsPerMonth: 10,
  assetsRemaining: 12,
  assetsPerMonth: 15,
  consultantWarning: false,
};

function nextMonday() {
  const d = new Date();
  const daysUntil = (8 - d.getDay()) % 7 || 7;
  d.setDate(d.getDate() + daysUntil);
  return d.toLocaleDateString(undefined, { weekday: 'long', month: 'short', day: 'numeric' });
}

function firstOfNextMonth() {
  const d = new Date();
  d.setMonth(d.getMonth() + 1, 1);
  return d.toLocaleDateString(undefined, { month: 'long', day: 'numeric' });
}

function escAttr(s) {
  return String(s).replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');
}

function clamp(val, total) {
  if (!total) return 0;
  return Math.max(0, Math.min(1, val / total));
}

function meter(remaining, total, label, resetLabel, unit) {
  const pct = clamp(remaining, total);
  const warn = pct < 0.2;
  const exhausted = remaining <= 0;
  return `
    <div class="as-meter">
      <div class="as-meter-head">
        <span class="as-meter-label">${label}</span>
        <span class="as-meter-counts${exhausted ? ' as-exhausted' : warn ? ' as-warn' : ''}">${remaining} of ${total} ${unit} left</span>
      </div>
      <div class="as-track" role="progressbar" aria-label="${label}: ${remaining} of ${total} ${unit} left" aria-valuemin="0" aria-valuenow="${remaining}" aria-valuemax="${total}">
        <div class="as-fill${exhausted ? ' as-fill-exhausted' : warn ? ' as-fill-warn' : ''}" style="width:${Math.round(pct * 100)}%"></div>
      </div>
      <div class="as-reset">Resets ${resetLabel}</div>
    </div>
  `;
}

function render(container, status, upgradeUrl) {
  const tierLabel = status.tierKey ? (TIER_LABELS[status.tierKey] || status.tierKey) : null;
  const noTier = !tierLabel;
  const monday = nextMonday();
  const monthStart = firstOfNextMonth();

  container.innerHTML = `
    <div class="as-tier-row">
      ${tierLabel
        ? `<span class="as-tier-chip">${tierLabel}</span>`
        : `<span class="as-tier-none">No active plan</span>`}
      ${upgradeUrl ? `<a class="as-upgrade-link" href="${escAttr(upgradeUrl)}">Upgrade</a>` : ''}
    </div>
    ${noTier
      ? `<p class="as-empty">Purchase a plan to unlock Consultant rounds, improvement runs and social assets.</p>`
      : `
        ${meter(status.consultantRoundsRemaining, status.consultantRoundsPerWeek, 'Consultant rounds', monday, 'rounds')}
        ${meter(status.improvementRunsRemaining, status.improvementRunsPerMonth, 'Improvement runs', monthStart, 'runs')}
        ${meter(status.assetsRemaining, status.assetsPerMonth, 'Social assets', monthStart, 'assets')}
      `}
  `;
}

export function mount(container, widget, ctx = {}) {
  container.classList.add('as-view');
  const config = widget?.config || {};
  const upgradeUrl = config.upgradeUrl || '/live/subscribe';

  const heading = document.createElement('h2');
  heading.className = 'as-heading';
  heading.textContent = config.heading || 'Your plan';
  container.appendChild(heading);

  const body = document.createElement('div');
  body.className = 'as-body';
  container.appendChild(body);

  if (ctx.simulate) {
    render(body, SAMPLE_STATUS, upgradeUrl);
    return;
  }

  body.innerHTML = '<p class="as-loading">Loading…</p>';

  fetch('/api/client/quota', { credentials: 'same-origin', headers: HEADERS, cache: 'no-store' })
    .then(async res => {
      if (res.status === 401) {
        body.innerHTML = '<p class="as-empty">Sign in to see your plan status.</p>';
        return;
      }
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const status = await res.json();
      render(body, status, upgradeUrl);
    })
    .catch(() => {
      body.innerHTML = '<p class="as-empty">Could not load plan status right now.</p>';
    });
}
