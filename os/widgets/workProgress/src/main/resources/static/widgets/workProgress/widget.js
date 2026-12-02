/**
 * workProgress (core): live progress of a client's work item while it is being made. Reads the generic
 * workspace (GET /api/client/workspace, `progress` on the item), so it knows nothing about engagements.
 * Shows the steps, a per-direction grid, what we read back from the client's own answers, a
 * "longer than usual" notice, and a customer-safe failure (Contact us, never a retry). Emits bus
 * `work.done` once the item has finished with its variants ready (so all three reveal together) and
 * `work.failed` on failure. Simulate mode plays a realistic fake run.
 */
const HEADERS = { 'X-Api-Key': 'genesis-ai-key' };
const SLOW_FACTOR = 2;          // "longer than usual" past 2x the top of the estimate
const STALE_HEARTBEAT_MS = 5 * 60 * 1000;

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined && text !== null) node.textContent = text;
  return node;
}

const STATE_MARK = { done: '✓', active: '…', failed: '!', pending: '', skipped: '–' };

function stepRow(step) {
  const row = el('li', 'wp-step wp-' + (step.state || 'pending'));
  row.append(el('span', 'wp-mark', STATE_MARK[step.state] || ''), el('span', 'wp-step-label', step.label));
  if (step.state === 'active' && step.detail) row.append(el('span', 'wp-detail', step.detail));
  return row;
}

function groupChips(group) {
  const done = group.steps.filter(s => s.state === 'done').length;
  const active = group.steps.find(s => s.state === 'active');
  const wrap = el('div', 'wp-group');
  wrap.append(el('div', 'wp-group-name', group.label));
  const chips = el('div', 'wp-chips');
  group.steps.forEach(s => {
    const chip = el('span', 'wp-chip wp-' + (s.state || 'pending'), s.label);
    chip.title = s.label + (s.state === 'done' ? ' (done)' : s.state === 'active' ? ' (working)' : '');
    chips.append(chip);
  });
  wrap.append(chips);
  const meter = el('div', 'wp-meter');
  meter.setAttribute('role', 'progressbar');
  meter.setAttribute('aria-valuemin', '0');
  meter.setAttribute('aria-valuemax', String(group.steps.length));
  meter.setAttribute('aria-valuenow', String(done));
  meter.setAttribute('aria-label', group.label);
  const fill = el('div', 'wp-meter-fill');
  fill.style.width = (group.steps.length ? Math.round(100 * done / group.steps.length) : 0) + '%';
  meter.append(fill);
  wrap.append(meter);
  if (active && active.detail) wrap.append(el('div', 'wp-detail', active.detail));
  return wrap;
}

function minutesLine(est) {
  if (!est || est.minMinutes == null || est.maxMinutes == null) return '';
  return est.minMinutes === est.maxMinutes ? `About ${est.minMinutes} minutes`
    : `About ${est.minMinutes}–${est.maxMinutes} minutes`;
}

/** Slow when well past the estimate, or when the run stopped reporting in. */
export function isSlow(progress, estimate, now) {
  if (!progress) return false;
  const started = progress.startedAt ? Date.parse(progress.startedAt) : 0;
  const beat = progress.heartbeatAt ? Date.parse(progress.heartbeatAt) : 0;
  if (beat && now - beat > STALE_HEARTBEAT_MS) return true;
  const est = estimate || progress.estimate;
  if (started && est && est.maxMinutes) return now - started > SLOW_FACTOR * est.maxMinutes * 60000;
  return false;
}

function fakeItem(tick) {
  const mk = (key, label, state, detail) => ({ key, label, state, detail });
  const phase = Math.min(tick, 8);
  const grp = (label, offset) => ({
    variantKey: label.toUpperCase(), label,
    steps: ['Words', 'Colours and type', 'Logo', 'Strategy notes', 'Brand book'].map((l, i) => {
      const at = 3 + i + offset * 0.3;
      return mk('s' + i, l, phase > at + 1 ? 'done' : phase > at ? 'active' : 'pending',
        i === 2 && phase > at && phase <= at + 1 ? 'Attempt 2 of 3' : null);
    })
  });
  const now = Date.now();
  return {
    id: 'sim', inProgress: tick < 11, variants: tick < 11 ? [] : [{ key: 'ANCHORED' }, { key: 'EVOLVED' }, { key: 'DISRUPTIVE' }],
    failure: null,
    progress: {
      startedAt: new Date(now - tick * 60000).toISOString(), heartbeatAt: new Date(now).toISOString(),
      estimate: { minMinutes: 12, maxMinutes: 18 },
      steps: [mk('understand', 'Understanding your brand', phase > 1 ? 'done' : 'active', 'Draft 2 sent back, writing draft 3'),
        mk('briefs', 'Shaping your three directions', phase > 2 ? 'done' : phase > 1 ? 'active' : 'pending'),
        mk('pdfs', 'Putting your brand books together', phase > 8 ? 'done' : 'pending')],
      groups: [grp('Anchored', 0), grp('Evolved', 1), grp('Disruptive', 2)],
      readBack: ['You told us your business is a neighbourhood bakery.', 'You want people to feel welcome.']
    }
  };
}

export function mount(container, widget, ctx) {
  const config = widget.config || {};
  const compact = config.compact === true || config.compact === 'true';
  const showReadBack = !(config.showReadBack === false || config.showReadBack === 'false');
  const leaveUrl = config.leaveUrl || '/live/home';
  const supportUrl = config.supportUrl || '/live/account?tab=support';
  const pollMs = Math.max(2, Number(config.pollSeconds) || 5) * 1000;
  container.classList.add('wp-root');
  if (compact) container.classList.add('wp-compact');
  ctx.requireCompletion?.();

  let timer = null;
  let finished = false;
  let tick = 0;

  const emit = (topic, payload) => ctx.bus?.emit(topic, payload);

  const renderFailure = (item) => {
    const msg = (item.failure && item.failure.message) || 'We hit a problem finishing your brand. We have been told.';
    container.replaceChildren();
    const box = el('div', 'wp-failure');
    box.setAttribute('role', 'alert');
    const link = el('a', 'wp-contact', 'Contact us');
    link.href = (item.failure && item.failure.supportUrl) || supportUrl;
    box.append(el('h2', 'wp-heading', 'This is taking longer than it should'), el('p', 'wp-failure-msg', msg), link);
    container.append(box);
  };

  const render = (item) => {
    const p = item.progress;
    container.replaceChildren();
    const head = el('div', 'wp-head');
    head.append(el('h2', 'wp-heading', 'We are making your brand'));
    const est = minutesLine(p && p.estimate || item.estimate);
    if (est) head.append(el('p', 'wp-estimate', est + '. You can leave this page; we will keep working.'));
    container.append(head);

    if (isSlow(p, item.estimate, Date.now())) {
      const slow = el('div', 'wp-slow', 'This is taking longer than usual. Nothing is lost, and we are still on it.');
      slow.setAttribute('role', 'status');
      container.append(slow);
    }

    if (p && p.steps && p.steps.length) {
      const list = el('ul', 'wp-steps');
      p.steps.forEach(s => list.append(stepRow(s)));
      container.append(list);
    } else {
      container.append(el('p', 'wp-detail', item.stage || 'Getting started'));
    }

    if (p && p.groups && p.groups.length) {
      const grid = el('div', 'wp-grid');
      p.groups.forEach(g => grid.append(groupChips(g)));
      container.append(grid);
    }

    if (showReadBack && !compact && p && p.readBack && p.readBack.length) {
      const rb = el('div', 'wp-readback');
      rb.append(el('h3', 'wp-readback-title', 'What we heard from you'));
      p.readBack.forEach(line => rb.append(el('p', 'wp-readback-line', line)));
      container.append(rb);
    }

    const leave = el('a', 'wp-leave', 'Leave this page, we will email you');
    leave.href = leaveUrl;
    container.append(leave);
  };

  const finish = (item) => {
    finished = true;
    ctx.complete?.();
    emit('work.done', { id: item.id });
  };

  const check = async () => {
    if (finished || !container.isConnected) return;
    let items;
    if (ctx.simulate) {
      items = [fakeItem(tick++)];
    } else {
      try {
        const res = await fetch('/api/client/workspace', { headers: HEADERS });
        if (!res.ok) throw new Error('workspace failed');
        items = await res.json();
      } catch (e) {
        timer = setTimeout(check, pollMs);   // a dropped poll is not a failed run
        return;
      }
    }
    const item = config.workItemId ? items.find(i => i.id === config.workItemId)
      : (items.find(i => i.inProgress) || items[0]);
    if (!item) { timer = setTimeout(check, pollMs); return; }
    if (item.failure) {
      finished = true;
      renderFailure(item);
      emit('work.failed', { id: item.id });
      return;
    }
    if (!item.inProgress && (item.variants || []).length) { finish(item); return; }
    render(item);
    timer = setTimeout(check, ctx.simulate ? 1500 : pollMs);
  };

  check();
  return () => { finished = true; clearTimeout(timer); };
}
