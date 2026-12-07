/**
 * Variant chooser (core) — compares the variants of one client work item and lets the visitor
 * choose one. Data comes from the generic client workspace; the choice goes through the core
 * choose endpoint, so nothing here knows what a variant is for a given tenant.
 *
 * Views (one at a time, same container): the cards (three columns with aligned rows on wide screens,
 * a swipeable carousel below 1000px), "Look inside" (inside.js) and "Compare" (compare.js).
 *
 * Config: heading, intro, mode, panelTitle, workItemId, afterChooseUrl and
 * - reveal: a "ready" eyebrow with how long it took; the cards fade in on the first view only
 * - compare: a link to the side-by-side view
 * - allowLater: "Decide later" (page mode ends with outcome `later`; inline folds into a reminder)
 * - previewOnly (default on): a directions the client has not unlocked carries a Preview tag and a
 *   watermark, and nothing downloadable is shown for it
 * - lookInside: the in-widget Look inside view, reached from Compare and when the page viewer cannot
 *   open (off: the cover dialog). The cards' "Look inside" always tries the page viewer first.
 *
 * Modes (config.mode):
 * - page (default): a flow step; blocks the page until a variant is chosen, then advances. It emits
 *   the bus topic 'variant.chosen' so a host widget can show its own "pick saved" landing.
 * - inline: a section on a page such as Home. Shows while nothing is chosen, and afterwards as a
 *   shelf when the client owns only some directions (the rest locked with their offer). "Decide later"
 *   folds it into a reminder for the session; ?choose=1 unfolds it. It answers the bus topic
 *   'direction.choose' by opening the chooser (mode panel) in the host drawer.
 * - panel: inside that drawer; choosing or switching reloads the page (Undo after a switch).
 */
import { chooseVariant, showPendingUndo } from './switch.js';
import { el, text, fontOf, isHex, loadFonts, reducedMotion } from './parts.js';
import { simulateItem } from './sim.js';

const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };
const UPGRADE_URL = '/live/subscribe';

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
  let firstView = true;       // the staggered reveal runs once
  let view = 'cards';
  let insideIndex = 0;
  const heading = config.heading || 'Your brand directions are ready';
  const intro = config.intro || 'Three ways to be you. Compare them, look inside, then choose the one that feels right.';
  const mode = ['inline', 'panel'].includes(config.mode) ? config.mode : 'page';
  const flag = (key, fallback) => (config[key] === undefined || config[key] === null || config[key] === '' ? fallback : config[key] !== false && config[key] !== 'false');
  const allowLater = flag('allowLater', mode === 'inline');
  const canCompare = flag('compare', true);
  const canLookInside = flag('lookInside', true);
  const previewOnly = flag('previewOnly', true);
  if (mode === 'page') ctx.requireCompletion?.();
  if (mode === 'inline') showPendingUndo();

  const isPhone = () => (container.clientWidth || window.innerWidth) < 700;
  const isPreview = (v) => previewOnly && !!v.locked;

  const status = (message, isError) => {
    container.innerHTML = '';
    container.append(el('h2', 'vc-heading', heading), el(isError ? 'div' : 'p', isError ? 'vc-error' : 'vc-status', message));
  };

  const labelOf = (item, key) => {
    const v = (item.variants || []).find(x => x.key === key);
    return (v && v.decision && v.decision.label) || key;
  };

  // What can be chosen. Before payment every direction stays choosable and can be re-picked; once
  // paid and one is chosen, only the ones the client owns (unbought ones keep their offer).
  const choosable = (item) => {
    const withDecision = (item.variants || []).filter(v => v.decision);
    if (!item.unlocked) return withDecision;
    return withDecision.some(v => v.chosen) ? withDecision.filter(v => !v.locked) : withDecision;
  };

  const choose = async (item, variant, controls, errorEl, dialog) => {
    const d = variant.decision || {};
    const announce = () => {
      (item.variants || []).forEach(v => { v.chosen = v.key === variant.key; });
      ctx.bus?.emit('variant.chosen', {
        itemId: item.id, key: variant.key, label: d.label || variant.key,
        tagline: text(d.tagline), palette: (d.palette || []).filter(isHex), font: fontOf(d),
        previewUrl: d.previewUrl || null,
      });
    };
    if (ctx.simulate) {
      if (dialog && dialog.open) dialog.close();
      if (mode === 'inline') {
        inline(simulateItem({ paid: true, essential: true, chosen: variant.key }));
        return;
      }
      if (mode !== 'page') return;
      announce();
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
          ? (item.switchesLeft === 0 && current
            ? 'You have used the direction switches in your package. Upgrade to switch again.'
            : 'Your package includes one direction and it is already chosen. Upgrade to switch.')
          : 'We could not save your choice. Check your connection and try again.';
      }
      return;
    }
    try {
      const res = await fetch(`/api/client/workspace/${encodeURIComponent(item.id)}/variants/${encodeURIComponent(variant.key)}/choose`,
        { method: 'POST', headers: HEADERS });
      if (!res.ok) throw new Error('choose failed');
      if (dialog && dialog.open) dialog.close();
      announce();
      ctx.complete?.();
      ctx.onOutcome?.('next');
    } catch (e) {
      controls.forEach(b => { b.disabled = false; });
      errorEl.textContent = 'We could not save your choice. Check your connection and try again.';
    }
  };

  // The book's pages in the documentPreview viewer: a few pages shown (watermarked until owned), the rest
  // withheld. False when previews are off or the viewer fails, so the caller can fall back.
  const openPages = async (item, variant, controls) => {
    const name = (variant.decision && variant.decision.label) || variant.key;
    try {
      const viewer = await import('/widgets/documentPreview/viewer.js');
      const book = variant.locked ? null : (variant.assets || []).find(a => a.kind === 'document' && a.downloadUrl);
      const open = () => viewer.openDocumentPreview({
        workItemId: item.id, variantKey: variant.key,
        downloadUrl: book ? book.downloadUrl : undefined,
        downloadLabel: book ? 'Download PDF' : undefined,
        chooseLabel: `Choose ${name}`,
        onChoose: () => openDialog(item, variant, 'confirm', controls),
      });
      // The first look draws the pages on the server, which takes a few seconds: the host's busy veil
      // names the wait. A failure is not toasted; the caller falls back to another view.
      await (ctx.busy ? ctx.busy(open, `Opening the ${name} book`) : open());
      return true;
    } catch (e) {
      return false;
    }
  };

  // One native <dialog> does both jobs: the fallback look, and confirm (a bottom sheet on phones).
  const openDialog = async (item, variant, dialogMode, controls) => {
    const d = variant.decision || {};
    const name = d.label || variant.key;
    if (dialogMode === 'look') {
      // Look inside opens the book's pages (documentPreview). When previews are off or fail, the in-widget
      // Look inside view, or else the cover dialog below, is the fallback.
      if (!ctx.simulate && await openPages(item, variant, controls)) return;
      if (canLookInside) { openInside(item, Math.max(0, choosable(item).findIndex(v => v.key === variant.key))); return; }
    }
    const dialog = el('dialog', 'vc-dialog' + (dialogMode === 'confirm' ? ' vc-confirm' : ''));
    const titleId = `vc-title-${Math.random().toString(36).slice(2, 8)}`;
    dialog.setAttribute('aria-labelledby', titleId);
    const head = el('div', 'vc-dialog-head');
    const title = el('h3', 'vc-dialog-title', dialogMode === 'confirm' ? `Choose ${name}?` : `${name} · look inside`);
    title.id = titleId;
    const closeBtn = el('button', 'vc-btn vc-btn-quiet', 'Close');
    closeBtn.type = 'button';
    closeBtn.onclick = () => dialog.close();
    head.append(title, closeBtn);
    dialog.appendChild(head);

    if (dialogMode === 'confirm') {
      const current = (item.variants || []).find(v => v.chosen);
      const onePackage = !current && item.unlocked && (item.variants || []).every(v => v.locked);
      if (!item.unlocked) {
        // Before payment: the pick is a saved preference, not a purchase.
        const list = el('ul', 'vc-dialog-points');
        ['Your pick is saved.', 'A package comes next. Nothing is charged yet.',
          'The other two stay visible, so you can still look at them.',
          'You can change your pick until you pay.'].forEach(t => list.appendChild(el('li', '', t)));
        dialog.appendChild(list);
      } else {
        let message;
        if (current) {
          message = `Your brand kit, your Consultant and everything we make from now on will follow ${name} ` +
            `instead of ${labelOf(item, current.key)}. Nothing is deleted.` + (
              item.switchesLeft === null || item.switchesLeft === undefined ? ' You can switch back at any time.'
                : item.switchesLeft === 1 ? ' This is the last switch in your package; Undo right after does not count.'
                : item.switchesLeft > 1 ? ` Your package has ${item.switchesLeft} switches left; Undo right after does not count.`
                : '');
        } else if (onePackage) {
          message = `Your package includes one direction, so ${name} becomes your brand. ` +
            'Everything we build next follows it. To switch later you would need the full package.';
        } else {
          message = `Everything we build next, from your brand book to your assets, follows the ${name} direction. ` +
            'You can switch to another of your directions later.';
        }
        dialog.appendChild(el('p', 'vc-dialog-text', message));
      }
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
    const back = el('button', 'vc-btn', dialogMode === 'confirm' ? 'Keep looking' : 'Back to directions');
    back.type = 'button';
    back.onclick = () => dialog.close();
    const go = el('button', 'vc-btn vc-btn-primary', dialogMode === 'confirm' ? `Yes, choose ${name}` : `Choose ${name}`);
    go.type = 'button';
    go.onclick = () => {
      if (dialogMode === 'confirm') choose(item, variant, [go, back, ...controls], dialogError, dialog);
      else { dialog.close(); openDialog(item, variant, 'confirm', controls); }
    };
    actions.append(back, go);
    dialog.append(dialogError, actions);
    dialog.addEventListener('close', () => dialog.remove());
    container.appendChild(dialog);
    dialog.showModal();
  };

  // ---- views --------------------------------------------------------------------------------

  const openInside = async (item, index) => {
    view = 'inside';
    insideIndex = index;
    await showView(item);
    container.scrollIntoView?.({ behavior: reducedMotion() ? 'auto' : 'smooth', block: 'start' });
  };

  const openCompare = async (item) => {
    view = 'compare';
    await showView(item);
    container.scrollIntoView?.({ behavior: reducedMotion() ? 'auto' : 'smooth', block: 'start' });
  };

  const backToCards = (item) => { view = 'cards'; render(item); };

  const showView = async (item) => {
    if (view === 'cards') { render(item); return; }
    const variants = choosable(item);
    container.innerHTML = '';
    container.classList.add('vc-viewing');
    loadFonts(variants.map(v => fontOf(v.decision)));
    const host = el('div', 'vc-view');
    container.appendChild(host);
    const confirm = (v) => openDialog(item, v, 'confirm', []);
    try {
      if (view === 'inside') {
        const { renderInside } = await import('./inside.js');
        const draw = () => renderInside(host, {
          variants, index: insideIndex, title: '', compare: canCompare && variants.length > 1, preview: isPreview,
          isPhone,
          on: {
            back: () => backToCards(item), compare: () => openCompare(item), choose: confirm,
            pick: (i) => { insideIndex = i; draw(); },
            pages: ctx.simulate ? null : (v) => openPages(item, v, []),
          },
        });
        draw();
      } else {
        const { renderCompare } = await import('./compare.js');
        renderCompare(host, {
          variants,
          on: {
            back: () => backToCards(item), choose: confirm,
            look: (i) => (canLookInside ? openInside(item, i) : openDialog(item, variants[i], 'look', [])),
          },
        });
      }
    } catch (e) {
      view = 'cards';
      render(item);
    }
  };

  const minutesTaken = (item) => {
    const start = item.progress && item.progress.startedAt ? Date.parse(item.progress.startedAt) : NaN;
    const end = item.completedAt ? Date.parse(item.completedAt) : NaN;
    if (!Number.isFinite(start) || !Number.isFinite(end)) return 0;
    const m = Math.round((end - start) / 60000);
    return m >= 1 && m <= 600 ? m : 0;
  };

  const render = (item) => {
    const variants = choosable(item);
    container.innerHTML = '';
    container.classList.remove('vc-viewing');
    loadFonts(variants.map(v => fontOf(v.decision)));
    const reveal = firstView && !reducedMotion();
    firstView = false;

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
      const preview = isPreview(variant);
      const card = el('article', 'vc-card');
      card.dataset.key = variant.key;
      card.dataset.item = item.id;
      if (reveal) {
        card.classList.add('vc-card-enter');
        card.style.setProperty('--vc-delay', `${index * 80}ms`);
      }

      const cover = el('button', 'vc-row vc-cover' + (preview ? ' vc-watermark' : ''));
      cover.type = 'button';
      cover.setAttribute('aria-label', `Look inside ${name}`);
      if (d.previewUrl) {
        const img = el('img', 'vc-cover-img');
        img.src = d.previewUrl;
        img.alt = `${name} cover`;
        img.loading = 'lazy';
        cover.appendChild(img);
      }
      if (preview) cover.appendChild(el('span', 'vc-pill vc-cover-tag', 'Preview'));
      cover.appendChild(el('span', 'vc-cover-cue', 'Look inside'));
      cover.onclick = () => openDialog(item, variant, 'look', controls);

      const nameRow = el('div', 'vc-row vc-name');
      // Logo thumbnail — the logo asset's previewUrl (image) or inlineSvg (SVG-method logos). Only for
      // a direction the client owns; a locked one shows the watermarked cover alone.
      const logoAsset = preview ? null : (variant.assets || []).find(a => a.kind === 'image');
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
      else if (d.suggested) nameRow.appendChild(el('span', 'vc-badge vc-badge-soft', 'Our suggestion'));
      const descriptor = el('div', 'vc-row vc-descriptor', d.descriptor || '');

      const taglineRow = el('div', 'vc-row vc-tagline');
      const tag = text(d.tagline);
      if (tag) {
        taglineRow.textContent = `“${tag}”`;
        const font = fontOf(d);
        if (font) taglineRow.style.fontFamily = `"${font}", Georgia, serif`;
      }

      const paletteRow = el('div', 'vc-row vc-palette');
      const colours = (d.palette || []).filter(isHex).slice(0, 5);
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
      lookBtn.onclick = () => openDialog(item, variant, 'look', controls);
      const chooseBtn = el('button', 'vc-btn vc-btn-primary', `Choose ${name}`);
      chooseBtn.type = 'button';
      chooseBtn.onclick = () => openDialog(item, variant, 'confirm', controls);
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
      barLook.onclick = () => openDialog(item, v, 'look', controls);
      barChoose.onclick = () => openDialog(item, v, 'confirm', controls);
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

    const top = [];
    if (flag('reveal', false) && mode !== 'panel') {
      const eyebrow = el('p', 'vc-eyebrow');
      const mark = el('span', 'vc-done', '✓');
      mark.setAttribute('aria-hidden', 'true');
      const minutes = minutesTaken(item);
      eyebrow.append(mark, el('span', '', minutes ? `Ready. It took ${minutes} minute${minutes === 1 ? '' : 's'}.` : 'Ready.'));
      top.push(eyebrow);
    }
    if (mode !== 'panel') top.push(el('h2', 'vc-heading', heading), el('p', 'vc-intro', intro));

    // "Our suggestion": a plain card above the directions, with a reason only when we have one.
    const suggested = variants.find(v => v.decision.suggested);
    let suggestion = null;
    if (suggested && variants.length > 1) {
      suggestion = el('div', 'vc-suggest');
      const sname = suggested.decision.label || suggested.key;
      suggestion.appendChild(el('span', 'vc-suggest-label', 'Our suggestion'));
      suggestion.appendChild(el('b', 'vc-suggest-name', sname));
      const reason = text(suggested.decision.suggestionReason);
      if (reason) suggestion.appendChild(el('span', 'vc-suggest-reason', reason));
    }

    let compareLink = null;
    if (canCompare && variants.length > 1) {
      compareLink = el('button', 'vc-link vc-compare-link', 'Compare them side by side');
      compareLink.type = 'button';
      compareLink.onclick = () => openCompare(item);
    }

    container.append(...top, ...(suggestion ? [suggestion] : []), ribbon, segmented, pageError, grid, bar);
    if (compareLink) container.insertBefore(compareLink, grid);

    if (allowLater && mode !== 'panel') {
      const later = el('button', 'vc-btn vc-btn-quiet vc-later', 'Decide later');
      later.type = 'button';
      later.onclick = () => {
        if (mode === 'inline') {
          try { sessionStorage.setItem(laterKey(item), '1'); } catch (_) { /* no storage: fold for now only */ }
          renderReminder(item);
        } else {
          ctx.onOutcome?.('later');
        }
      };
      container.appendChild(later);
    }
    if (mode === 'page') {
      container.appendChild(el('div', 'vc-note', 'Your progress is saved. You can come back later and pick up where you left off.'));
    }
  };

  const laterKey = (item) => `vc-later:${item.id}`;

  // "Decide later": a folded card that unfolds the chooser again.
  const renderReminder = (item) => {
    container.innerHTML = '';
    container.classList.add('vc-folded');
    const n = choosable(item).length;
    const row = el('div', 'vc-reminder');
    const words = el('div', 'vc-reminder-words');
    words.append(el('span', 'vc-reminder-text', `Your ${n === 3 ? 'three' : n} directions are ready`),
      el('span', 'vc-reminder-sub', 'They will wait for you. Look again whenever you like.'));
    const open = el('button', 'vc-btn vc-btn-primary', 'Choose my brand');
    open.type = 'button';
    open.onclick = () => {
      try { sessionStorage.removeItem(laterKey(item)); } catch (_) { /* ignore */ }
      container.classList.remove('vc-folded');
      view = 'cards';
      render(item);
    };
    row.append(words, open);
    container.appendChild(row);
  };

  // A paid client who owns one direction: theirs on top, the others as locked previews with the offer.
  const renderShelf = (item) => {
    container.innerHTML = '';
    container.classList.remove('vc-folded', 'vc-viewing');
    const all = (item.variants || []).filter(v => v.decision);
    loadFonts(all.map(v => fontOf(v.decision)));
    const mine = all.find(v => v.chosen);
    const others = all.filter(v => v !== mine);
    const offer = (others.find(v => v.offer && v.offer.url) || {}).offer;
    const url = (offer && offer.url) || UPGRADE_URL;
    container.appendChild(el('h2', 'vc-heading', config.heading || 'Your direction'));
    const row = el('div', 'vc-shelf');
    const tile = (v, theirs) => {
      const d = v.decision;
      const t = el('article', 'vc-shelf-card' + (theirs ? ' vc-shelf-mine' : ' vc-shelf-locked'));
      const art = el('div', 'vc-shelf-art' + (theirs ? '' : ' vc-watermark'));
      if (d.previewUrl) {
        const img = el('img');
        img.src = d.previewUrl;
        img.alt = `${d.label || v.key} cover`;
        img.loading = 'lazy';
        art.appendChild(img);
      }
      if (!theirs) art.appendChild(el('span', 'vc-pill vc-cover-tag', 'Preview'));
      t.append(art, el('b', 'vc-shelf-name', d.label || v.key),
        el('span', 'vc-shelf-sub', theirs ? 'Your direction' : 'Locked preview'));
      return t;
    };
    if (mine) row.appendChild(tile(mine, true));
    others.forEach(v => row.appendChild(tile(v, false)));
    container.appendChild(row);
    if (others.length) {
      const up = el('a', 'vc-btn vc-btn-primary vc-shelf-cta', 'Keep all three with Professional');
      up.href = url;
      container.appendChild(up);
    }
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

  // Inline: visible while a choice is open, or as a shelf when only some directions are owned;
  // otherwise an invisible bus listener.
  const inline = (item) => {
    const options = item ? choosable(item) : [];
    const chosen = !!item && (item.variants || []).some(v => v.chosen);
    const switchable = chosen && options.length > 1;
    const lockedOthers = !!item && item.unlocked && chosen && (item.variants || []).some(v => v.decision && v.locked);
    ctx.bus?.emit('variants.ready', { switchable, open: !!item && !chosen && options.length > 1 });
    if (lockedOthers) { renderShelf(item); container.hidden = false; return; }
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
    // Before payment, so the Preview tag, watermark and the confirm copy all show. Choosing in an
    // inline preview moves on to the paid-Essential shelf.
    render(simulateItem({ paid: false, chosen: null }));
    return;
  }
  load();
}
