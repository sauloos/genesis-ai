/**
 * Journey Progress widget — shows the signed-in client's current stage in the brand journey.
 * Derives the step from GET /api/client/workspace (ClientWorkItem[]).
 *
 * Step logic (from ClientWorkItem fields):
 *  1  Discovery   — no work items yet (questionnaire not completed)
 *  2  Directions  — item present, inProgress === true, unlocked === false (AI processing)
 *  3  Choose      — item present, inProgress === false, unlocked === false (pick + pay)
 *  4  Crafting    — item present, inProgress === true, unlocked === true (regen after payment)
 *  5  Delivered   — item present, inProgress === false, unlocked === true (all assets ready)
 */

const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

const STEPS = [
  {
    key: 'discovery',
    label: 'Discovery',
    description: 'Complete your brand questionnaire',
    icon: `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 2a9 9 0 0 1 9 9c0 4.97-4.03 9-9 9S3 15.97 3 11A9 9 0 0 1 12 2z"/><path d="M12 7v5l3 3"/></svg>`,
  },
  {
    key: 'directions',
    label: 'Directions',
    description: 'AI generating your brand directions',
    icon: `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 2l2.4 7.4H22l-6.2 4.5 2.4 7.4L12 17l-6.2 4.3 2.4-7.4L2 9.4h7.6z"/></svg>`,
  },
  {
    key: 'choose',
    label: 'Choose',
    description: 'Select your brand direction',
    icon: `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 12l2 2 4-4"/><rect x="3" y="3" width="18" height="18" rx="2"/></svg>`,
  },
  {
    key: 'crafting',
    label: 'Crafting',
    description: 'Finalising your brand assets',
    icon: `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z"/></svg>`,
  },
  {
    key: 'delivered',
    label: 'Delivered',
    description: 'Your brand is ready',
    icon: `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M20 7H4a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2z"/><path d="M16 21V5a2 2 0 0 0-2-2h-4a2 2 0 0 0-2 2v16"/></svg>`,
  },
];

/** Derive 1-based step index from workspace items. */
function deriveStep(items) {
  if (!items || items.length === 0) return 1;
  const item = items[0];
  if (item.inProgress && !item.unlocked) return 2;
  if (!item.inProgress && !item.unlocked) return 3;
  if (item.inProgress && item.unlocked) return 4;
  if (!item.inProgress && item.unlocked) return 5;
  return 1;
}

/** Spinner SVG for the active-and-loading state. */
const SPINNER = `<svg class="jp-spinner" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M12 2v4M12 18v4M4.93 4.93l2.83 2.83M16.24 16.24l2.83 2.83M2 12h4M18 12h4M4.93 19.07l2.83-2.83M16.24 7.76l2.83-2.83"/></svg>`;

/** Render the step list into container for the given 1-based active step. */
function render(container, activeStep, stageText) {
  const ol = document.createElement('ol');
  ol.className = 'jp-steps';
  ol.setAttribute('aria-label', 'Brand journey progress');

  STEPS.forEach((step, i) => {
    const stepNum = i + 1;
    // Delivered is the last step: once reached it is complete, not "in progress".
    const done = stepNum < activeStep || (stepNum === activeStep && stepNum === STEPS.length);
    const active = stepNum === activeStep;
    const upcoming = stepNum > activeStep;

    const li = document.createElement('li');
    li.className = `jp-step${done ? ' jp-done' : active ? ' jp-active' : ' jp-upcoming'}`;
    li.setAttribute('aria-current', active ? 'step' : 'false');

    const iconEl = document.createElement('div');
    iconEl.className = 'jp-icon';
    if (done) {
      iconEl.innerHTML = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M20 6L9 17l-5-5"/></svg>`;
    } else if (active) {
      iconEl.innerHTML = step.icon + SPINNER;
    } else {
      iconEl.innerHTML = step.icon;
    }

    const textEl = document.createElement('div');
    textEl.className = 'jp-text';

    const labelEl = document.createElement('span');
    labelEl.className = 'jp-label';
    labelEl.textContent = step.label;

    const descEl = document.createElement('span');
    descEl.className = 'jp-desc';
    descEl.textContent = active && stageText ? stageText : step.description;

    textEl.appendChild(labelEl);
    textEl.appendChild(descEl);
    li.appendChild(iconEl);
    li.appendChild(textEl);

    // Connector line between steps (not after the last step)
    if (i < STEPS.length - 1) {
      const connector = document.createElement('div');
      connector.className = `jp-connector${done ? ' jp-connector-done' : ''}`;
      connector.setAttribute('aria-hidden', 'true');
      li.appendChild(connector);
    }

    ol.appendChild(li);
  });

  container.innerHTML = '';
  container.appendChild(ol);
}

export function mount(container, widget, ctx = {}) {
  container.classList.add('jp-view');

  if (ctx.simulate) {
    render(container, 3);
    return;
  }

  // Loading skeleton
  container.innerHTML = '<div class="jp-loading" aria-live="polite" aria-busy="true"><span class="jp-loading-text">Loading your journey…</span></div>';

  const hideWhenDelivered = !!(widget && widget.config && (widget.config.hideWhenDelivered === true || widget.config.hideWhenDelivered === 'true'));
  const fetcher = (path) => fetch(path, { credentials: 'same-origin', headers: HEADERS, cache: 'no-store' });

  fetcher('/api/client/workspace')
    .then(async res => {
      if (!res.ok) {
        if (res.status === 401) {
          container.innerHTML = '<p class="jp-empty">Sign in to see your journey progress.</p>';
          return;
        }
        throw new Error(`HTTP ${res.status}`);
      }
      const items = await res.json();
      const step = deriveStep(items);
      if (hideWhenDelivered && step === STEPS.length) {
        container.innerHTML = '';
        container.hidden = true;
        return;
      }
      const first = items && items[0];
      render(container, step, first && first.inProgress && first.stage ? first.stage : null);
    })
    .catch(() => {
      container.innerHTML = '<p class="jp-empty">Could not load your journey progress right now.</p>';
    });
}
