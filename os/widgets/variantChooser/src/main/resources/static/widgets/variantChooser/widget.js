/**
 * Variant chooser (core) — compares the variants of one client work item and lets the visitor
 * choose one. Data comes from the generic client workspace; the choice goes through the core
 * choose endpoint, so nothing here knows what a variant is for a given tenant.
 *
 * Layout: three columns with aligned rows on wide screens; a swipeable carousel with a segmented
 * control below 1000px, plus a sticky action bar on phones.
 *
 * Modes (config.mode):
 * - page (default): a flow step; blocks the page until a variant is chosen, then advances.
 * - inline: a section on a page such as Home. Shows only while nothing is chosen and there is
 *   something to choose between; "Decide later" folds it into a one-line reminder for the session.
 *   ?choose=1 in the URL unfolds it. It also answers the bus topic 'direction.choose' by opening
 *   the chooser (mode panel) in the host drawer, and announces 'variants.ready' { switchable }.
 * - panel: inside that drawer; choosing or switching reloads the page (Undo after a switch).
 */
import { chooseVariant, showPendingUndo } from './switch.js';

const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

const text = v => (typeof v === 'string' ? v.trim() : '');

// The tagline is set in the variant's own headline font. The name comes from model output, so
// only plain family names are accepted.
function fontOf(d) {
  const name = text(d.headlineFont);
  return /^[A-Za-z0-9 ]{2,40}$/.test(name) ? name : '';
}

function loadFonts(names) {
  const unique = [...new Set(names.filter(Boolean))];
  if (!unique.length) return;
  const href = 'https://fonts.googleapis.com/css2?'
    + unique.map(n => 'family=' + encodeURIComponent(n).replace(/%20/g, '+')).join('&') + '&display=swap';
  if ([...document.head.querySelectorAll('link[rel=stylesheet]')].some(l => l.href === href)) return;
  const link = document.createElement('link');
  link.rel = 'stylesheet';
  link.href = href;
  document.head.appendChild(link);
}

function bullets(label, items) {
  const list = (Array.isArray(items) ? items : []).map(text).filter(Boolean).slice(0, 3);
  const row = el('div', 'vc-row vc-fact');
  if (!list.length) return row;
  const ul = el('ul', 'vc-bullets');
  list.forEach(i => ul.appendChild(el('li', '', i)));
  row.append(el('div', 'vc-fact-label', label), ul);
  return row;
}

function fact(label, value) {
  const row = el('div', 'vc-row vc-fact');
  if (!value) return row;
  row.append(el('div', 'vc-fact-label', label), el('div', 'vc-fact-text', value));
  return row;
}

export function mount(container, widget, ctx) {
  ctx = ctx || {};
  const config = widget.config || {};
  let lastSwitchable = false;
  let lastOpen = false;
  const heading = config.heading || 'Your brand directions are ready';
  const intro = config.intro || 'Three ways to be you. Compare them, look inside, then choose the one that feels right.';
  const mode = ['inline', 'panel'].includes(config.mode) ? config.mode : 'page';
  if (mode === 'page') ctx.requireCompletion?.();
  if (mode === 'inline') showPendingUndo();

  const status = (message, isError) => {
    container.innerHTML = '';
    container.append(el('h2', 'vc-heading', heading), el(isError ? 'div' : 'p', isError ? 'vc-error' : 'vc-status', message));
  };

  const labelOf = (item, key) => {
    const v = (item.variants || []).find(x => x.key === key);
    return (v && v.decision && v.decision.label) || key;
  };

  const choose = async (item, variant, controls, errorEl, dialog) => {
    if (ctx.simulate) {
      if (dialog && dialog.open) dialog.close();
      if (mode !== 'page') return;
      ctx.complete?.();
      ctx.onOutcome?.('next');
      return;
    }
    controls.forEach(b => { b.disabled = true; });
    errorEl.textContent = '';
    if (mode !== 'page') {
      const current = (item.variants || []).find(v => v.chosen);
      try {
        await chooseVariant(item.id, variant.key, {
          previous: current ? current.key : null,
          label: labelOf(item, variant.key),
          previousLabel: current ? labelOf(item, current.key) : null,
          then: config.afterChooseUrl,
        });
      } catch (e) {
        controls.forEach(b => { b.disabled = false; });
        errorEl.textContent = e.status === 409
          ? 'Your package includes one direction and it is already chosen. Upgrade to switch.'
          : 'We could not save your choice. Check your connection and try again.';
      }
      return;
    }
    try {
      const res = await fetch(`/api/client/workspace/${encodeURIComponent(item.id)}/variants/${encodeURIComponent(variant.key)}/choose`,
        { method: 'POST', headers: HEADERS });
      if (!res.ok) throw new Error('choose failed');
      if (dialog && dialog.open) dialog.close();
      ctx.complete?.();
      ctx.onOutcome?.('next');
    } catch (e) {
      controls.forEach(b => { b.disabled = false; });
      errorEl.textContent = 'We could not save your choice. Check your connection and try again.';
    }
  };

  // One native <dialog> does both jobs: look inside, and confirm. Focus is trapped and Escape closes it.
  const openDialog = async (item, variant, mode, controls, pageError) => {
    const d = variant.decision || {};
    const name = d.label || variant.key;
    // "Look inside" opens the page viewer (documentPreview). When previews are off or fail, the
    // single cover image below is the fallback, so the chooser always keeps working.
    if (mode === 'look') {
      try {
        const viewer = await import('/widgets/documentPreview/viewer.js');
        // A direction the client owns opens in full; its brand book PDF is then downloadable too.
        const book = variant.locked ? null : (variant.assets || []).find(a => a.kind === 'document' && a.downloadUrl);
        await viewer.openDocumentPreview({
          workItemId: item.id, variantKey: variant.key,
          downloadUrl: book ? book.downloadUrl : undefined,
          downloadLabel: book ? 'Download PDF' : undefined,
          chooseLabel: `Choose ${name}`,
          onChoose: () => openDialog(item, variant, 'confirm', controls, pageError),
        });
        return;
      } catch (e) { /* fall through to the cover dialog */ }
    }
    const dialog = el('dialog', 'vc-dialog');
    const titleId = `vc-title-${Math.random().toString(36).slice(2, 8)}`;
    dialog.setAttribute('aria-labelledby', titleId);
    const head = el('div', 'vc-dialog-head');
    const title = el('h3', 'vc-dialog-title', mode === 'confirm' ? `Choose ${name}?` : `${name} · look inside`);
    title.id = titleId;
    const closeBtn = el('button', 'vc-btn vc-btn-quiet', 'Close');
    closeBtn.type = 'button';
    closeBtn.onclick = () => dialog.close();
    head.append(title, closeBtn);
    dialog.appendChild(head);

    if (mode === 'confirm') {
      const current = (item.variants || []).find(v => v.chosen);
      const onePackage = !current && (item.variants || []).every(v => v.locked);
      let message;
      if (current) {
        message = `Your brand kit, your Consultant and everything we make from now on will follow ${name} ` +
          `instead of ${labelOf(item, current.key)}. Nothing is deleted, and you can switch back at any time.`;
      } else if (onePackage) {
        message = `Your package includes one direction, so ${name} becomes your brand. ` +
          'Everything we build next follows it. To switch later you would need the full package.';
      } else {
        message = `Everything we build next, from your brand book to your assets, follows the ${name} direction. ` +
          'You can switch to another of your directions later.';
      }
      dialog.appendChild(el('p', 'vc-dialog-text', message));
    } else {
      if (d.previewUrl) {
        const img = el('img', 'vc-dialog-img');
        img.src = d.previewUrl;
        img.alt = `${name} preview`;
        dialog.appendChild(img);
      }
      if (d.summary) dialog.appendChild(el('p', 'vc-dialog-text', d.summary));
    }

    const dialogError = el('div', 'vc-error vc-dialog-error');
    dialogError.setAttribute('role', 'alert');
    const actions = el('div', 'vc-dialog-actions');
    const back = el('button', 'vc-btn', mode === 'confirm' ? 'Keep looking' : 'Back to directions');
    back.type = 'button';
    back.onclick = () => dialog.close();
    const go = el('button', 'vc-btn vc-btn-primary', mode === 'confirm' ? `Yes, choose ${name}` : `Choose ${name}`);
    go.type = 'button';
    go.onclick = () => {
      if (mode === 'confirm') choose(item, variant, [go, back, ...controls], dialogError, dialog);
      else { dialog.close(); openDialog(item, variant, 'confirm', controls, pageError); }
    };
    actions.append(back, go);
    dialog.append(dialogError, actions);
    dialog.addEventListener('close', () => dialog.remove());
    container.appendChild(dialog);
    dialog.showModal();
  };

  // What can be chosen: every direction until one is chosen; after that only the ones the client
  // owns (unbought ones stay in the brand kit with their offer).
  const choosable = (item) => {
    const withDecision = (item.variants || []).filter(v => v.decision);
    return withDecision.some(v => v.chosen) ? withDecision.filter(v => !v.locked) : withDecision;
  };

  const render = (item) => {
    const variants = choosable(item);
    container.innerHTML = '';
    loadFonts(variants.map(v => fontOf(v.decision)));

    const pageError = el('div', 'vc-error vc-page-error');
    pageError.setAttribute('role', 'alert');
    const controls = [];

    // A spectrum that teaches the names without a glossary.
    const ribbon = el('div', 'vc-ribbon');
    ribbon.setAttribute('role', 'img');
    ribbon.setAttribute('aria-label', 'From closest to your brand today to boldest: ' + variants.map(v => v.decision.label || v.key).join(', then '));
    const track = el('div', 'vc-ribbon-track');
    variants.forEach(v => track.appendChild(el('span', 'vc-ribbon-stop', v.decision.label || v.key)));
    ribbon.append(el('span', 'vc-ribbon-end', 'Closest to today'), track, el('span', 'vc-ribbon-end', 'Boldest'));

    // Segmented control: names every variant and follows the carousel on narrow screens.
    const segmented = el('div', 'vc-segmented');
    segmented.setAttribute('role', 'tablist');
    const segs = [];

    const grid = el('div', 'vc-cards');
    const cards = [];
    variants.forEach((variant, index) => {
      const d = variant.decision;
      const name = d.label || variant.key;
      const card = el('article', 'vc-card');
      card.dataset.key = variant.key;
      card.dataset.item = item.id;
      card.classList.add('vc-card-enter');
      card.style.setProperty('--vc-delay', `${index * 80}ms`);

      const cover = el('button', 'vc-row vc-cover');
      cover.type = 'button';
      cover.setAttribute('aria-label', `Look inside ${name}`);
      if (d.previewUrl) {
        const img = el('img', 'vc-cover-img');
        img.src = d.previewUrl;
        img.alt = `${name} cover`;
        img.loading = 'lazy';
        cover.appendChild(img);
      }
      cover.appendChild(el('span', 'vc-cover-cue', 'Look inside'));
      cover.onclick = () => openDialog(item, variant, 'look', controls, pageError);

      const nameRow = el('div', 'vc-row vc-name');
      // Logo thumbnail — the logo asset's previewUrl (image) or inlineSvg (SVG-method logos).
      const logoAsset = (variant.assets || []).find(a => a.kind === 'image');
      if (logoAsset && (logoAsset.previewUrl || logoAsset.inlineSvg)) {
        const thumb = el('span', 'vc-logo-thumb');
        if (logoAsset.previewUrl) {
          const img = el('img');
          img.src = logoAsset.previewUrl;
          img.alt = '';
          img.loading = 'lazy';
          thumb.appendChild(img);
        } else {
          // Server-generated SVG markup from the Logo agent.
          thumb.innerHTML = logoAsset.inlineSvg;
        }
        nameRow.appendChild(thumb);
      }
      nameRow.appendChild(el('span', '', name));
      if (variant.chosen) nameRow.appendChild(el('span', 'vc-badge', 'Your direction'));
      const descriptor = el('div', 'vc-row vc-descriptor', d.descriptor || '');

      const taglineRow = el('div', 'vc-row vc-tagline');
      const tag = text(d.tagline);
      if (tag) {
        taglineRow.textContent = `“${tag}”`;
        const font = fontOf(d);
        if (font) taglineRow.style.fontFamily = `"${font}", Georgia, serif`;
      }

      const paletteRow = el('div', 'vc-row vc-palette');
      const colours = (d.palette || []).filter(h => /^#[0-9a-fA-F]{6}$/.test(h || '')).slice(0, 5);
      if (colours.length) {
        paletteRow.setAttribute('role', 'img');
        paletteRow.setAttribute('aria-label', `${name} colour palette`);
        colours.forEach(h => { const s = el('span', 'vc-swatch'); s.style.background = h; paletteRow.appendChild(s); });
      }

      const summaryRow = el('p', 'vc-row vc-summary', d.summary || '');
      const actions = el('div', 'vc-row vc-actions');
      const lookBtn = el('button', 'vc-btn', 'Look inside');
      lookBtn.type = 'button';
      lookBtn.setAttribute('aria-label', `Look inside ${name}`);
      lookBtn.onclick = () => openDialog(item, variant, 'look', controls, pageError);
      const chooseBtn = el('button', 'vc-btn vc-btn-primary', `Choose ${name}`);
      chooseBtn.type = 'button';
      chooseBtn.onclick = () => openDialog(item, variant, 'confirm', controls, pageError);
      controls.push(lookBtn, chooseBtn, cover);
      actions.append(lookBtn, chooseBtn);

      card.append(cover, nameRow, descriptor, taglineRow, paletteRow, summaryRow,
        bullets('Keeps', d.keeps), bullets('Lets go of', d.letsGo), fact('The bet', text(d.bet)), fact('The risk', text(d.risk)), actions);
      grid.appendChild(card);
      cards.push({ card, variant, lookBtn, chooseBtn });

      const seg = el('button', 'vc-seg', name);
      seg.type = 'button';
      seg.setAttribute('role', 'tab');
      seg.onclick = () => card.scrollIntoView({ behavior: 'smooth', inline: 'center', block: 'nearest' });
      segmented.appendChild(seg);
      segs.push(seg);
    });

    // Sticky bar (phones): acts on whichever card is in view.
    const bar = el('div', 'vc-bar');
    const barLook = el('button', 'vc-btn', 'Look inside');
    barLook.type = 'button';
    const barChoose = el('button', 'vc-btn vc-btn-primary', 'Choose');
    barChoose.type = 'button';
    bar.append(barLook, barChoose);
    controls.push(barLook, barChoose);

    let active = Math.max(0, variants.findIndex(v => v.chosen));
    const setActive = (i) => {
      active = i;
      segs.forEach((s, n) => { s.classList.toggle('vc-seg-on', n === i); s.setAttribute('aria-selected', String(n === i)); });
      const v = variants[i];
      const name = v.decision.label || v.key;
      barChoose.textContent = `Choose ${name}`;
      barLook.onclick = () => openDialog(item, v, 'look', controls, pageError);
      barChoose.onclick = () => openDialog(item, v, 'confirm', controls, pageError);
    };
    setActive(active);

    // Track the card nearest the middle of the carousel.
    let frame = 0;
    grid.addEventListener('scroll', () => {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => {
        const mid = grid.scrollLeft + grid.clientWidth / 2;
        let best = 0;
        let bestDist = Infinity;
        cards.forEach(({ card }, n) => {
          const dist = Math.abs(card.offsetLeft + card.offsetWidth / 2 - mid);
          if (dist < bestDist) { best = n; bestDist = dist; }
        });
        if (best !== active) setActive(best);
      });
    }, { passive: true });
    if (active > 0) requestAnimationFrame(() => cards[active].card.scrollIntoView({ inline: 'center', block: 'nearest' }));

    const top = [el(mode === 'panel' ? 'p' : 'h2', mode === 'panel' ? 'vc-intro' : 'vc-heading', mode === 'panel' ? '' : heading)];
    if (mode !== 'panel') top.push(el('p', 'vc-intro', intro));
    container.append(...top.filter(n => n.textContent), ribbon, segmented, pageError, grid, bar);
    if (mode === 'page') {
      container.appendChild(el('div', 'vc-note', 'Your progress is saved — you can come back later and pick up where you left off.'));
    } else if (mode === 'inline') {
      const later = el('button', 'vc-btn vc-btn-quiet vc-later', 'Decide later');
      later.type = 'button';
      later.onclick = () => {
        try { sessionStorage.setItem(laterKey(item), '1'); } catch (_) { /* no storage: fold for now only */ }
        renderReminder(item);
      };
      container.appendChild(later);
    }
  };

  const laterKey = (item) => `vc-later:${item.id}`;

  // "Decide later": a one-line reminder that unfolds the chooser again.
  const renderReminder = (item) => {
    container.innerHTML = '';
    container.classList.add('vc-folded');
    const row = el('div', 'vc-reminder');
    row.appendChild(el('span', 'vc-reminder-text', `Your ${choosable(item).length} brand directions are waiting for your pick.`));
    const open = el('button', 'vc-btn vc-btn-primary', 'Pick now');
    open.type = 'button';
    open.onclick = () => {
      try { sessionStorage.removeItem(laterKey(item)); } catch (_) { /* ignore */ }
      container.classList.remove('vc-folded');
      render(item);
    };
    row.appendChild(open);
    container.appendChild(row);
  };

  // The drawer chooser: mounted by an inline instance when someone asks to choose or switch.
  const openPanel = () => {
    if (!ctx.panel || !ctx.mountWidget) return false;
    ctx.panel.open({
      title: config.panelTitle || 'Choose your direction',
      mount: (body) => { ctx.mountWidget('variantChooser', body, { mode: 'panel', workItemId: config.workItemId, afterChooseUrl: config.afterChooseUrl }); },
    });
    return true;
  };

  const load = async () => {
    status('Loading your directions…');
    let items;
    try {
      const res = await fetch('/api/client/workspace', { headers: HEADERS });
      if (!res.ok) throw new Error('workspace failed');
      items = await res.json();
    } catch (e) {
      status('We could not load your directions. Check your connection and try again.', true);
      return;
    }
    const withChoices = items.filter(i => (i.variants || []).some(v => v.decision));
    // The current item (the provider flags the newest delivered one), else the newest with choices.
    const item = config.workItemId ? withChoices.find(i => i.id === config.workItemId)
      : (withChoices.find(i => i.current) || withChoices[0]);
    if (mode === 'inline') { inline(item); return; }
    if (!item) {
      status('There is nothing to choose from yet.', true);
      return;
    }
    render(item);
  };

  // Inline: visible only while a choice is open; otherwise an invisible bus listener.
  const inline = (item) => {
    const options = item ? choosable(item) : [];
    const chosen = !!item && (item.variants || []).some(v => v.chosen);
    const switchable = chosen && options.length > 1;
    ctx.bus?.emit('variants.ready', { switchable, open: !!item && !chosen && options.length > 1 });
    if (!item || chosen || options.length < 2) {
      container.innerHTML = '';
      container.hidden = true;
      return;
    }
    container.hidden = false;
    const asked = new URLSearchParams(location.search).get('choose') === '1';
    let deferred = false;
    try { deferred = sessionStorage.getItem(laterKey(item)) === '1'; } catch (_) { /* ignore */ }
    if (deferred && !asked) { renderReminder(item); return; }
    render(item);
    if (asked) requestAnimationFrame(() => container.scrollIntoView({ behavior: 'smooth', block: 'start' }));
  };

  if (mode === 'inline' && ctx.bus) {
    // A probe like consultant.available: a widget asks whether switching is possible here.
    ctx.bus.on('variants.available', (p) => { if (p && lastSwitchable) p.available = true; });
    ctx.bus.on('direction.choose', (p) => { if (openPanel() && p) p.handled = true; });
    ctx.bus.on('variants.ready', (p) => {
      lastSwitchable = !!(p && (p.switchable || p.open));
      lastOpen = !!(p && p.open);
    });
    ctx.bus.on('palette.commands', (ask) => {
      if (!ask || !Array.isArray(ask.commands) || !lastSwitchable) return;
      ask.commands.push({
        title: lastOpen ? 'Choose your brand direction' : 'Switch brand direction',
        hint: 'Compare your directions side by side',
        run: () => openPanel(),
      });
    });
  }

  if (ctx.simulate && mode === 'inline') {
    ctx.bus?.emit('variants.ready', { switchable: true, open: true });
  }
  if (ctx.simulate) {
    render({
      id: 'simulate',
      title: 'Sample Brand',
      unlocked: true,
      inProgress: false,
      statusNote: null,
      variants: [
        {
          key: 'anchored',
          chosen: false,
          assets: [],
          versions: [],
          locked: false,
          decision: {
            label: 'Anchored',
            descriptor: 'Builds on who you are today',
            tagline: 'Trusted. Proven. Yours.',
            headlineFont: 'Georgia',
            summary: 'A direction rooted in everything that already works — your reputation, your relationships, your way of doing things. Refined, not reinvented.',
            palette: ['#1a1a2e', '#16213e', '#0f3460', '#e94560', '#f5f5f5'],
            keeps: ['Your loyal client relationships', 'Your signature attention to detail', 'Your earned reputation for reliability'],
            letsGo: ['Outdated visual language', 'Over-explaining your process', 'Playing it too safe with messaging'],
            bet: 'Clients who already trust you will love you even more. New clients who value stability will choose you first.',
            risk: 'The brand may feel familiar rather than fresh to prospects who don\'t know you yet.',
            previewUrl: null,
          },
        },
        {
          key: 'evolved',
          chosen: false,
          assets: [],
          versions: [],
          locked: false,
          decision: {
            label: 'Evolved',
            descriptor: 'A confident step forward',
            tagline: 'Familiar at heart. Sharper at every edge.',
            headlineFont: 'Montserrat',
            summary: 'You keep everything that made you great — but you say it louder, show it bolder, and reach people you haven\'t reached yet. Same values, elevated presence.',
            palette: ['#2d2d2d', '#4a90d9', '#7bc9a0', '#f0c040', '#f8f8f8'],
            keeps: ['Your core positioning and values', 'Your best existing clients', 'Your team\'s creative approach'],
            letsGo: ['Visuals that have dated', 'Messaging that undersells', 'Hesitating before big decisions'],
            bet: 'You attract a wider audience without alienating the people who already believe in you.',
            risk: 'The evolution needs to feel intentional — a half-step could read as inconsistent.',
            previewUrl: null,
          },
        },
        {
          key: 'disruptive',
          chosen: false,
          assets: [],
          versions: [],
          locked: false,
          decision: {
            label: 'Disruptive',
            descriptor: 'The boldest move in your category',
            tagline: 'The industry expected one thing. You delivered another.',
            headlineFont: 'Playfair Display',
            summary: 'A complete repositioning that challenges the conventions of your space. For the brand that is ready to own the conversation — not just join it.',
            palette: ['#0a0a0a', '#ff4136', '#ff851b', '#ffdc00', '#ffffff'],
            keeps: ['Your ambition', 'Your point of view', 'Your appetite to lead'],
            letsGo: ['Category conventions that hold you back', 'Modest language', 'The assumption that the market knows what it wants'],
            bet: 'You become the brand people talk about — the reference point your category is measured against.',
            risk: 'A bolder move takes longer to earn trust. Early messaging needs to be airtight.',
            previewUrl: null,
          },
        },
      ],
    });
    return;
  }
  load();
}
