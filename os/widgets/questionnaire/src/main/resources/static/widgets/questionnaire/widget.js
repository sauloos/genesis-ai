/**
 * Questionnaire widget — embeds an existing Questionnaire's question set on one PageFlow page.
 * The visitor steps through it inside the widget via /api/questionnaires/**; the page only
 * advances once they submit. Blocks the page's outcome buttons until then.
 *
 * Three things shape this file:
 *
 * A step is a group of questions, not one question. Questions sharing a `stepKey` render on
 * one screen, because some things only make sense answered together — a value proposition's
 * six blanks are one thought, not six interrogations.
 *
 * Which questions apply is decided by the server, never here. After every saved step the
 * widget re-asks /active-questions rather than evaluating conditions itself, so there is one
 * implementation of the skip rules and the client is not the thing deciding what a brief is
 * allowed to be missing. Position is therefore tracked by question id, not by index: the list
 * can grow or shrink underneath us between steps.
 *
 * Every answer type lives in one TYPES entry — how it renders, how its value is collected.
 * A type with no entry is reported rather than silently skipped.
 */
const KEY = 'genesis-ai-key';
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': KEY };

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

function parseConfig(q) {
  if (!q.configJson) return {};
  try {
    return JSON.parse(q.configJson) || {};
  } catch (e) {
    return {};
  }
}

/** An answer the client has not given. Zero and false are answers; empty containers are not. */
function isEmpty(value) {
  if (value === undefined || value === null) return true;
  if (typeof value === 'string') return value.trim() === '';
  if (Array.isArray(value)) return value.length === 0;
  if (typeof value === 'object') return Object.keys(value).length === 0;
  return false;
}

function buildMicIcon() {
  const svgNS = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(svgNS, 'svg');
  svg.setAttribute('width', '14');
  svg.setAttribute('height', '14');
  svg.setAttribute('viewBox', '0 0 16 16');
  svg.setAttribute('fill', 'none');
  const rect = document.createElementNS(svgNS, 'rect');
  rect.setAttribute('x', '5');
  rect.setAttribute('y', '1');
  rect.setAttribute('width', '6');
  rect.setAttribute('height', '9');
  rect.setAttribute('rx', '3');
  rect.setAttribute('fill', 'currentColor');
  const path = document.createElementNS(svgNS, 'path');
  path.setAttribute('d', 'M3 7v1a5 5 0 0010 0V7M8 13v2');
  path.setAttribute('stroke', 'currentColor');
  path.setAttribute('stroke-width', '1.5');
  path.setAttribute('stroke-linecap', 'round');
  svg.append(rect, path);
  return svg;
}

/** Selection is state, not just colour: aria-pressed for assistive tech, `selected` for the tick style. */
function setPressed(node, on) {
  node.classList.toggle('selected', !!on);
  node.setAttribute('aria-pressed', on ? 'true' : 'false');
}

function renderStatus(container, message) {
  container.innerHTML = '';
  container.appendChild(el('div', 'q-embed-status', message));
}

/** Consecutive questions sharing a step key are one screen; everything else is its own. */
function buildSteps(questions) {
  const steps = [];
  questions.forEach(q => {
    const last = steps[steps.length - 1];
    if (q.stepKey && last && last[0].stepKey === q.stepKey) {
      last.push(q);
    } else {
      steps.push([q]);
    }
  });
  return steps;
}

export async function mount(container, widget, ctx) {
  ctx.requireCompletion?.();
  // Answers save in the background as people click; the host's busy veil must never block them.
  container.dataset.busy = 'off';

  // Scopes element ids to this mount; never document-wide.
  const uid = 'q' + Math.random().toString(36).slice(2, 8);

  const state = {
    questionnaireId: (widget.config || {}).questionnaireId,
    sections: [],
    allQuestions: [],   // every question, for resolving signal references
    questions: [],      // the ones that currently apply
    steps: [],
    stepIndex: 0,
    responseId: null,
    answers: {},        // by question id
    questionIdBySignal: {},
    mediaRecorder: null,
    recordingFor: null,
    title: '',
    description: '',
    maxPart: 0,         // furthest part reached: finished parts up to here can be reopened
    save: 'idle',       // idle | saving | saved | error
    dirty: new Set(),   // answers kept locally whose save has not gone through yet
    retry: null
  };

  // Admin Simulate: every question and part can be reached without answering. Required checks,
  // the rail's "finished parts only" gate and the final submit are relaxed; live is untouched.
  const sim = !!ctx.simulate;

  // Per-question element handles for the current step, rebuilt on every render.
  let refs = {};

  const release = (message) => {
    ctx.complete?.();
    renderStatus(container, message);
  };

  const signalValue = (signalKey) => state.answers[state.questionIdBySignal[signalKey]];

  const showError = (q, message) => {
    const node = refs[q.id] && refs[q.id].error;
    if (node) node.textContent = message || '';
  };

  const clearErrors = () => Object.values(refs).forEach(r => { if (r.error) r.error.textContent = ''; });

  // ── Renderers ─────────────────────────────────────────────────────────────

  const renderText = (body, q) => {
    const config = parseConfig(q);
    const row = el('div', 'q-embed-text-row');
    const field = document.createElement(q.type === 'LONG_TEXT' ? 'textarea' : 'input');
    if (q.type === 'URL') field.type = 'url';
    else if (q.type !== 'LONG_TEXT') field.type = 'text';
    if (config.placeholder) field.placeholder = config.placeholder;
    if (config.maxLength) field.maxLength = config.maxLength;
    field.value = state.answers[q.id] || '';
    row.appendChild(field);
    refs[q.id].field = field;

    if (q.allowVoice) {
      const micBtn = el('button', 'q-embed-mic-btn');
      micBtn.type = 'button';
      micBtn.title = 'Record answer';
      micBtn.appendChild(buildMicIcon());
      micBtn.onclick = () => toggleRecording(q);
      row.appendChild(micBtn);
      refs[q.id].micBtn = micBtn;
    }
    body.appendChild(row);

    if (q.allowVoice) {
      refs[q.id].voiceStatus = el('div', 'q-embed-voice-status', 'Talk it through if that is easier. We write it down for you.');
      body.appendChild(refs[q.id].voiceStatus);
    }
  };

  const collectText = (q) => refs[q.id].field.value.trim();

  const collectUrl = (q) => {
    const value = refs[q.id].field.value.trim();
    if (!value) return '';
    const withScheme = /^https?:\/\//i.test(value) ? value : 'https://' + value;
    try {
      new URL(withScheme);
    } catch (e) {
      return { error: 'That does not look like a web address.' };
    }
    return withScheme;
  };

  const renderSlider = (body, q) => {
    const config = parseConfig(q);
    const min = config.min ?? 0, max = config.max ?? 100, step = config.step ?? 1;
    const labels = Array.isArray(config.labels) ? config.labels : null;
    const existing = state.answers[q.id];
    const val = existing !== undefined ? existing : Math.round((min + max) / 2);

    const wrap = el('div', 'q-embed-slider-wrap');
    const input = document.createElement('input');
    input.type = 'range';
    input.min = min; input.max = max; input.step = step; input.value = val;
    refs[q.id].slider = input;

    // A number means nothing on "classic … modern"; the word under the handle is the answer
    // the client is actually giving, so show that where the scale has words.
    const describe = (v) => (labels && labels[v - min] !== undefined ? labels[v - min] : String(v));
    const valueEl = el('div', 'q-embed-slider-value', describe(Number(val)));
    // Screen readers announce the word, not the number.
    input.setAttribute('aria-valuetext', describe(Number(val)));
    input.oninput = () => {
      valueEl.textContent = describe(Number(input.value));
      input.setAttribute('aria-valuetext', describe(Number(input.value)));
    };
    wrap.appendChild(input);

    // "Warm … cool" means nothing as two words. Where the scale IS a spectrum, the config
    // carries the spectrum's colours and the band shows it — inline, because a theme cannot
    // know a client's artwork and widget CSS may hold no colour of its own.
    if (Array.isArray(config.trackColors) && config.trackColors.length > 1) {
      const band = el('div', 'q-embed-slider-band');
      band.style.background = 'linear-gradient(90deg, ' + config.trackColors.join(', ') + ')';
      wrap.appendChild(band);
    }

    const ends = el('div', 'q-embed-slider-labels');
    ends.append(el('span', null, config.minLabel || describe(min)),
      el('span', null, config.maxLabel || describe(max)));
    wrap.append(ends, valueEl);
    body.appendChild(wrap);
  };

  const renderChoice = (body, q) => {
    const config = parseConfig(q);
    const options = (config.options || []).map(normaliseOption);
    const existing = state.answers[q.id];
    const selected = q.type === 'MULTI_SELECT'
      ? (Array.isArray(existing) ? existing : [])
      : (existing !== undefined ? [existing] : []);

    const list = el('div', 'q-embed-choice-list');
    const chosen = new Set(selected);
    options.forEach(opt => {
      const btn = el('button', 'q-embed-choice-btn', opt.label);
      btn.type = 'button';
      setPressed(btn, chosen.has(opt.value));
      btn.onclick = () => {
        if (q.type === 'SINGLE_SELECT') {
          chosen.clear();
          chosen.add(opt.value);
          list.querySelectorAll('.q-embed-choice-btn').forEach(b => setPressed(b, false));
          setPressed(btn, true);
        } else if (chosen.has(opt.value)) {
          chosen.delete(opt.value);
          setPressed(btn, false);
        } else {
          chosen.add(opt.value);
          setPressed(btn, true);
        }
      };
      list.appendChild(btn);
    });
    body.appendChild(list);
    refs[q.id].chosen = chosen;
  };

  /**
   * Fill {signal.key} placeholders from what the client has already said. Shared by the
   * synthesis, which shows a whole paragraph back, and by a type specimen, which sets the
   * client's own sentence so they judge their words rather than a typographer's pangram.
   */
  const fillTemplate = (text, missing) =>
    (text || '').replace(/\{([^{}]+)\}/g, (whole, signalKey) => {
      const value = signalValue(signalKey.trim());
      if (isEmpty(value)) return missing;
      return Array.isArray(value) ? joinWords(value) : String(value);
    });

  /** "a", "a and b", "a, b and c" — a template reads a multi-pick back as a sentence, so a
   *  bare comma join ("protect, change people") is wrong where the words are the subject. */
  const joinWords = (values) => {
    const parts = values.map(String).filter((v) => v.trim() !== '');
    if (parts.length < 2) return parts.join('');
    return parts.slice(0, -1).join(', ') + ' and ' + parts[parts.length - 1];
  };

  /** Options may be plain strings or objects; everything downstream wants the object form. */
  function normaliseOption(opt) {
    if (typeof opt === 'string') return { value: opt, label: opt };
    return {
      value: opt.value !== undefined ? opt.value : opt.label,
      label: opt.label !== undefined ? opt.label : String(opt.value),
      icon: opt.icon,
      imageUrl: opt.imageUrl,
      colors: opt.colors,
      fontFamily: opt.fontFamily,
      sampleText: opt.sampleText,
      fallbackText: opt.fallbackText,
      note: opt.note
    };
  }

  const collectChoice = (q) => {
    const chosen = Array.from(refs[q.id].chosen);
    return q.type === 'SINGLE_SELECT' ? (chosen[0] ?? '') : chosen;
  };

  /**
   * A word bank with room to add your own. The bank is a prompt, not a ceiling: a client
   * whose word is missing would otherwise pick the nearest one on the list, which quietly
   * replaces their vocabulary with ours.
   */
  /** "n of max chosen" with a thin meter; just "n chosen" when there is no limit. */
  const buildCounter = (max) => {
    const node = el('div', 'q-embed-chip-counter');
    node.setAttribute('role', 'status');
    const label = el('span');
    node.appendChild(label);
    let fill = null;
    if (max) {
      const meter = el('span', 'q-embed-meter');
      meter.setAttribute('aria-hidden', 'true');
      fill = el('i');
      meter.appendChild(fill);
      node.appendChild(meter);
    }
    return {
      node,
      update: (n) => {
        label.textContent = max ? n + ' of ' + max + ' chosen' : n + ' chosen';
        if (fill) fill.style.width = Math.min(100, (n / max) * 100) + '%';
      }
    };
  };

  const renderChips = (body, q) => {
    const config = parseConfig(q);
    const max = config.maxSelect || 0;
    const existing = Array.isArray(state.answers[q.id]) ? state.answers[q.id] : [];
    const chosen = new Set(existing);
    const bank = (config.bank || config.options || []).map(o => (typeof o === 'string' ? o : o.label));
    existing.forEach(v => { if (!bank.includes(v)) bank.push(v); });

    const count = buildCounter(max);
    const counter = count.node;
    const list = el('div', 'q-embed-chip-list');

    const updateCounter = () => count.update(chosen.size);

    const addChip = (word) => {
      const chip = el('button', 'q-embed-chip', word);
      chip.type = 'button';
      setPressed(chip, chosen.has(word));
      chip.onclick = () => {
        if (chosen.has(word)) {
          chosen.delete(word);
          setPressed(chip, false);
        } else {
          if (max && chosen.size >= max) {
            showError(q, 'That is the most you can pick — deselect one first.');
            return;
          }
          chosen.add(word);
          setPressed(chip, true);
        }
        showError(q, '');
        updateCounter();
      };
      list.appendChild(chip);
    };

    bank.forEach(addChip);
    body.appendChild(list);

    const addRow = el('div', 'q-embed-chip-add');
    const input = document.createElement('input');
    input.type = 'text';
    input.placeholder = config.addPlaceholder || 'Add your own…';
    const addBtn = el('button', 'q-embed-chip-add-btn', 'Add');
    addBtn.type = 'button';
    const submitWord = () => {
      const word = input.value.trim();
      if (!word) return;
      if (!bank.includes(word)) {
        bank.push(word);
        addChip(word);
      }
      if (!chosen.has(word)) {
        if (max && chosen.size >= max) {
          showError(q, 'That is the most you can pick — deselect one first.');
          return;
        }
        chosen.add(word);
        Array.from(list.children).forEach(c => {
          if (c.textContent === word) setPressed(c, true);
        });
      }
      input.value = '';
      updateCounter();
    };
    addBtn.onclick = submitWord;
    input.onkeydown = (e) => { if (e.key === 'Enter') { e.preventDefault(); submitWord(); } };
    addRow.append(input, addBtn);
    body.append(addRow, counter);
    updateCounter();

    refs[q.id].chosen = chosen;
  };

  const collectChips = (q) => Array.from(refs[q.id].chosen);

  /**
   * Ranking a set the client picked earlier, resolved through `sourceSignal` — which is why
   * signal keys exist: the ranking question refers to what the chips question captured, not
   * to a question id that could change.
   *
   * Clicking assigns the next place rather than dragging, because dragging is a poor bet on
   * a phone and unusable by keyboard.
   */
  const renderRanking = (body, q) => {
    const config = parseConfig(q);
    const source = config.sourceSignal ? signalValue(config.sourceSignal) : null;
    const candidates = (Array.isArray(source) && source.length ? source
      : (config.options || []).map(o => (typeof o === 'string' ? o : o.label)));
    const limit = config.pick || candidates.length;

    if (!candidates.length) {
      body.appendChild(el('div', 'q-embed-help',
        'Nothing to rank yet — this follows on from an earlier question.'));
      refs[q.id].ranked = [];
      return;
    }

    const existing = Array.isArray(state.answers[q.id]) ? state.answers[q.id] : [];
    const ranked = existing.filter(v => candidates.includes(v));
    const list = el('div', 'q-embed-rank-list');
    const hint = el('div', 'q-embed-chip-counter');

    const paint = () => {
      hint.textContent = ranked.length >= limit
        ? 'In order. Click a choice to take it back out.'
        : 'Click them in order — ' + (limit - ranked.length) + ' to go.';
      Array.from(list.children).forEach(row => {
        const place = ranked.indexOf(row.dataset.value);
        setPressed(row, place >= 0);
        row.firstChild.textContent = place >= 0 ? String(place + 1) : '';
      });
    };

    candidates.forEach(value => {
      const row = el('button', 'q-embed-rank-row');
      row.type = 'button';
      row.dataset.value = value;
      row.append(el('span', 'q-embed-rank-place'), el('span', 'q-embed-rank-label', value));
      row.onclick = () => {
        const place = ranked.indexOf(value);
        if (place >= 0) {
          ranked.splice(place, 1);
        } else if (ranked.length < limit) {
          ranked.push(value);
        } else {
          showError(q, 'You have ranked as many as this question takes.');
          return;
        }
        showError(q, '');
        paint();
      };
      list.appendChild(row);
    });

    body.append(list, hint);
    paint();
    refs[q.id].ranked = ranked;
  };

  const collectRanking = (q) => (refs[q.id].ranked || []).slice();

  /**
   * One tile grid behind four answer types — icons, reference imagery, palettes and type
   * specimens all ask the same question ("which of these") and differ only in what a tile
   * shows. Palette colours and specimen faces arrive as config data and are applied inline,
   * because a theme cannot know a client's artwork and widget CSS may hold no colour of its own.
   */
  const renderTiles = (body, q) => {
    const config = parseConfig(q);
    const options = (config.options || []).map(normaliseOption);
    const max = config.maxSelect || 1;
    const existing = state.answers[q.id];
    const chosen = new Set(Array.isArray(existing) ? existing : (existing !== undefined ? [existing] : []));

    const grid = el('div', 'q-embed-tile-grid');
    if (config.columns) grid.style.setProperty('--q-embed-tile-columns', String(config.columns));

    options.forEach(opt => {
      const tile = el('button', 'q-embed-tile');
      tile.type = 'button';
      setPressed(tile, chosen.has(opt.value));
      tile.appendChild(buildTileFace(q.type, opt));
      tile.appendChild(el('span', 'q-embed-tile-label', opt.label));
      if (opt.note) tile.appendChild(el('span', 'q-embed-tile-note', opt.note));
      tile.onclick = () => {
        if (chosen.has(opt.value)) {
          chosen.delete(opt.value);
          setPressed(tile, false);
        } else {
          if (max === 1) {
            chosen.clear();
            grid.querySelectorAll('.q-embed-tile').forEach(t => setPressed(t, false));
          } else if (chosen.size >= max) {
            showError(q, 'You can choose up to ' + max + ' — deselect one first.');
            return;
          }
          chosen.add(opt.value);
          setPressed(tile, true);
        }
        showError(q, '');
        updateCount();
      };
      grid.appendChild(tile);
    });

    body.appendChild(grid);
    let updateCount = () => {};
    if (max > 1) {
      const count = buildCounter(max);
      updateCount = () => count.update(chosen.size);
      updateCount();
      body.appendChild(count.node);
    }
    refs[q.id].chosen = chosen;
    refs[q.id].single = max === 1;
  };

  function buildTileFace(type, opt) {
    if (type === 'PALETTE_CHOICE') {
      const strip = el('span', 'q-embed-swatch-strip');
      (opt.colors || []).forEach(colour => {
        const swatch = el('span', 'q-embed-swatch');
        swatch.style.background = colour;
        strip.appendChild(swatch);
      });
      return strip;
    }
    if (type === 'TYPE_SPECIMEN') {
      const text = fillTemplate(opt.sampleText, opt.fallbackText || 'Handgloves');
      const specimen = el('span', 'q-embed-specimen', text.trim() || 'Handgloves');
      if (opt.fontFamily) specimen.style.fontFamily = opt.fontFamily;
      return specimen;
    }
    if (type === 'IMAGE_CHOICE' || opt.imageUrl) {
      const frame = el('span', 'q-embed-tile-image');
      if (opt.imageUrl) {
        const img = el('img');
        img.src = opt.imageUrl;
        img.alt = opt.label;
        img.loading = 'lazy';
        frame.appendChild(img);
      }
      return frame;
    }
    return el('span', 'q-embed-tile-icon', opt.icon || '');
  }

  const collectTiles = (q) => {
    const chosen = Array.from(refs[q.id].chosen);
    return refs[q.id].single ? (chosen[0] ?? '') : chosen;
  };

  /**
   * Uploads. An image keeps its single-object answer shape; a file upload is always a list,
   * because "your current logo" arrives as an AI file plus a PDF plus a PNG more often than
   * it arrives as one file.
   */
  const renderUpload = (body, q) => {
    const config = parseConfig(q);
    const multiple = q.type === 'FILE_UPLOAD';
    const maxFiles = multiple ? (config.maxFiles || 10) : 1;

    const savedItems = () => {
      const current = state.answers[q.id];
      return multiple ? (Array.isArray(current) ? current : [])
        : (current && current.blobPath ? [current] : []);
    };

    const fileInput = document.createElement('input');
    fileInput.type = 'file';
    fileInput.accept = config.accept || (multiple ? '' : 'image/*');
    if (multiple) fileInput.multiple = true;
    fileInput.style.display = 'none';
    body.appendChild(fileInput);

    const dropZone = el('div', 'q-embed-dropzone',
      config.cta || (multiple ? 'Click to choose files' : 'Click to upload an image'));
    dropZone.setAttribute('role', 'button');
    dropZone.tabIndex = 0;
    dropZone.onclick = () => { if (!refs[q.id].uploading.length) fileInput.click(); };
    dropZone.onkeydown = (e) => {
      if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); dropZone.onclick(); }
    };
    // Dropping works as well as clicking: the zone has always said "drop it in".
    dropZone.ondragover = (e) => { e.preventDefault(); dropZone.classList.add('dragging'); };
    dropZone.ondragleave = () => dropZone.classList.remove('dragging');
    dropZone.ondrop = (e) => {
      e.preventDefault();
      dropZone.classList.remove('dragging');
      upload(Array.from((e.dataTransfer && e.dataTransfer.files) || []));
    };
    body.appendChild(dropZone);

    const preview = el('div', 'q-embed-upload-list');
    body.appendChild(preview);

    refs[q.id].uploading = [];

    const paint = () => {
      preview.innerHTML = '';
      const saved = savedItems();
      dropZone.classList.toggle('busy', refs[q.id].uploading.length > 0);

      saved.forEach(item => {
        const row = el('div', 'q-embed-upload-row');
        if (!multiple || /\.(png|jpe?g|gif|webp|svg)$/i.test(item.blobPath || '')) {
          const img = el('img', 'q-embed-upload-thumb');
          img.src = item.blobPath;
          img.alt = item.name || 'uploaded file';
          row.appendChild(img);
        }
        row.appendChild(el('span', 'q-embed-upload-name', item.name || 'Uploaded'));
        row.appendChild(el('span', 'q-embed-upload-state done', 'Uploaded'));
        const removeBtn = el('button', 'q-embed-nav-btn q-embed-nav-ghost', 'Remove');
        removeBtn.type = 'button';
        removeBtn.onclick = async () => {
          const next = multiple ? savedItems().filter(s => s !== item) : null;
          try {
            await saveAnswer(q.id, multiple ? next : '');
          } catch (e) {
            showError(q, "We couldn't remove that file. Try again.");
            return;
          }
          state.answers[q.id] = multiple ? next : undefined;
          paint();
        };
        row.appendChild(removeBtn);
        preview.appendChild(row);
      });

      refs[q.id].uploading.forEach(file => {
        const row = el('div', 'q-embed-upload-row');
        row.appendChild(el('span', 'q-embed-upload-name', file.name));
        row.appendChild(el('span', 'q-embed-upload-state', 'Uploading…'));
        preview.appendChild(row);
      });
    };

    // A file is uploaded the moment it is picked, so the client sees it land (or fail) on
    // this screen, rather than a "ready" row that silently uploads on Next.
    const upload = async (picked) => {
      if (!picked.length || refs[q.id].uploading.length) return;
      showError(q, '');
      const room = maxFiles - (multiple ? savedItems().length : 0);
      if (room <= 0) {
        showError(q, 'That is the most files this question takes — remove one to add another.');
        return;
      }
      const batch = picked.slice(0, room);
      if (picked.length > batch.length) {
        showError(q, 'Taking the first ' + batch.length + ' — this question takes ' + maxFiles + ' files.');
      }

      refs[q.id].uploading = batch;
      paint();
      const result = await uploadFiles(q, batch);
      refs[q.id].uploading = [];

      if (result.error) {
        showError(q, result.error);
      } else if (multiple) {
        // The server stores what it was sent as the whole answer, so earlier files are put back.
        const earlier = savedItems();
        const combined = earlier.concat(result.items);
        if (earlier.length) {
          try {
            await saveAnswer(q.id, combined);
          } catch (e) {
            showError(q, "The file uploaded but we couldn't save the list. Choose it again to retry.");
            paint();
            return;
          }
        }
        state.answers[q.id] = combined;
      } else {
        state.answers[q.id] = result.items;
      }
      paint();
    };

    fileInput.onchange = (e) => {
      const picked = Array.from(e.target.files || []);
      fileInput.value = '';  // picking the same file again still fires change
      upload(picked);
    };

    paint();
  };

  const uploadFiles = async (q, files) => {
    const multiple = q.type === 'FILE_UPLOAD';
    const form = new FormData();
    if (multiple) {
      files.forEach(file => form.append('files', file));
    } else {
      form.append('image', files[0]);
    }
    let res;
    try {
      res = await fetch(
        `/api/questionnaires/responses/${state.responseId}/answers/${q.id}/${multiple ? 'file' : 'image'}`,
        { method: 'POST', headers: { 'X-Api-Key': KEY }, body: form }
      );
    } catch (e) {
      return { error: 'The upload could not reach us. Check your connection and choose the file again.' };
    }
    if (!res.ok) {
      const tooBig = res.status === 413;
      return { error: tooBig
        ? 'That file is too large — files up to 50 MB go through.'
        : 'That upload did not go through (' + res.status + '). Choose the file again to retry.' };
    }
    const body = await res.json();
    return { items: JSON.parse(body.valueJson) };
  };

  /** Files are already saved by the time the client leaves the step; this only waits for them. */
  const saveUpload = async (q) => {
    if (refs[q.id].uploading && refs[q.id].uploading.length) {
      return { error: 'Still uploading — one moment.' };
    }
    return state.answers[q.id];
  };

  /**
   * A synthesis is shown back, not asked. The template is filled from what the client has
   * already said, and they correct the wording — which is the workshop's own move: say it
   * back to them and let them tell you what you got wrong.
   */
  const renderSynthesis = (body, q) => {
    const config = parseConfig(q);
    const filled = fillTemplate(config.template, '…');

    const existing = state.answers[q.id];
    const field = document.createElement('textarea');
    field.className = 'q-embed-synthesis';
    field.value = !isEmpty(existing) ? existing : filled;
    field.rows = config.rows || 4;
    body.appendChild(field);
    body.appendChild(el('div', 'q-embed-help',
      config.note || 'This is in our words — change anything that does not sound like you.'));
    refs[q.id].field = field;
  };

  // How every answer type renders and how its value is read back. `save` replaces `collect`
  // for types whose value only exists after a round trip.
  const TYPES = {
    SHORT_TEXT: { render: renderText, collect: collectText },
    LONG_TEXT: { render: renderText, collect: collectText },
    URL: { render: renderText, collect: collectUrl },
    SLIDER: { render: renderSlider, collect: (q) => Number(refs[q.id].slider.value) },
    SINGLE_SELECT: { render: renderChoice, collect: collectChoice },
    MULTI_SELECT: { render: renderChoice, collect: collectChoice },
    CHIP_PICK: { render: renderChips, collect: collectChips },
    RANKING: { render: renderRanking, collect: collectRanking },
    ICON_GRID: { render: renderTiles, collect: collectTiles },
    IMAGE_CHOICE: { render: renderTiles, collect: collectTiles },
    PALETTE_CHOICE: { render: renderTiles, collect: collectTiles },
    TYPE_SPECIMEN: { render: renderTiles, collect: collectTiles },
    IMAGE_UPLOAD: { render: renderUpload, save: saveUpload },
    FILE_UPLOAD: { render: renderUpload, save: saveUpload },
    SYNTHESIS: { render: renderSynthesis, collect: collectText }
  };

  // ── Saving and navigation ─────────────────────────────────────────────────

  /**
   * Visible save state, shown wherever the widget has a `.q-embed-savestate` node. A failed save
   * is never silent: the visitor sees "Couldn't save" with a retry, and the step does not advance.
   */
  const paintSave = () => {
    container.querySelectorAll('.q-embed-savestate').forEach(node => {
      node.textContent = '';
      node.classList.toggle('error', state.save === 'error');
      if (state.save === 'saving') node.textContent = 'Saving…';
      else if (state.save === 'saved') node.textContent = '\u2713 Saved';
      else if (state.save === 'error') {
        node.append(document.createTextNode("Couldn't save. "));
        const retry = el('button', 'q-embed-savestate-retry', 'Retry');
        retry.type = 'button';
        retry.onclick = () => { if (state.retry) state.retry(); };
        node.appendChild(retry);
      }
    });
  };
  const setSave = (kind) => { state.save = kind; paintSave(); };
  const saveStateNode = () => {
    const node = el('span', 'q-embed-savestate');
    node.setAttribute('role', 'status');
    node.setAttribute('aria-live', 'polite');
    return node;
  };

  /** PUTs one answer; throws unless the server accepted it (a 4xx/5xx is a failure, not a save). */
  async function saveAnswer(questionId, value) {
    let res;
    try {
      res = await fetch(`/api/questionnaires/responses/${state.responseId}/answers/${questionId}`, {
        method: 'PUT', headers: HEADERS, body: JSON.stringify({ value })
      });
    } catch (e) {
      throw new Error('network');
    }
    if (!res.ok) throw new Error('http ' + res.status);
  }

  /** Re-saves answers whose background save (on Back) failed; false when one still will not go. */
  const flushDirty = async () => {
    for (const id of Array.from(state.dirty)) {
      try {
        await saveAnswer(id, state.answers[id]);
        state.dirty.delete(id);
      } catch (e) {
        setSave('error');
        return false;
      }
    }
    return true;
  };

  /** Keeps what the visitor typed on this step without validating it, so Back never loses edits. */
  const keepDraft = () => {
    const step = state.steps[state.stepIndex];
    if (!step) return;
    step.forEach(q => {
      const handler = TYPES[q.type];
      if (!handler || handler.save || !refs[q.id]) return;
      let value;
      try { value = handler.collect(q); } catch (e) { return; }
      if (isEmpty(value) || (value && value.error)) return;
      if (JSON.stringify(value) === JSON.stringify(state.answers[q.id])) return;
      state.answers[q.id] = value;
      state.dirty.add(q.id);
      setSave('saving');
      saveAnswer(q.id, value).then(() => {
        state.dirty.delete(q.id);
        if (!state.dirty.size) setSave('saved');
      }).catch(() => setSave('error'));
    });
  };

  /** Saves every answer on the current step; false when one is missing or malformed. */
  const persistStep = async () => {
    clearErrors();
    const step = state.steps[state.stepIndex];

    for (const q of step) {
      const handler = TYPES[q.type];
      if (!handler) {
        if (q.required && !sim) {
          showError(q, 'This question cannot be answered in this version of the questionnaire. '
            + 'Please let us know.');
          return false;
        }
        continue;
      }

      let value;
      try {
        value = handler.save ? await handler.save(q) : handler.collect(q);
      } catch (e) {
        if (sim) continue;
        throw e;
      }

      if (value && value.error) {
        if (sim) continue;
        showError(q, value.error);
        return false;
      }
      if (isEmpty(value)) {
        if (q.required && !sim) {
          showError(q, 'This one we do need.');
          return false;
        }
        continue;
      }

      state.answers[q.id] = value;
      if (!handler.save) {
        setSave('saving');
        try {
          await saveAnswer(q.id, value);
          state.dirty.delete(q.id);
        } catch (e) {
          state.dirty.add(q.id);
          if (sim) continue;
          setSave('error');
          showError(q, "We couldn't save this answer. Check your connection and try again.");
          return false;
        }
      }
    }
    if (!(await flushDirty()) && !sim) return false;
    setSave('saved');
    return true;
  };

  /** Re-asks the server which questions still apply, keeping the client where it was. */
  const refreshActive = async (anchorQuestionId) => {
    const res = await fetch(`/api/questionnaires/responses/${state.responseId}/active-questions`, { headers: HEADERS });
    if (!res.ok) throw new Error('active-questions ' + res.status);
    const active = await res.json();
    state.questions = Array.isArray(active) ? active : [];
    state.steps = buildSteps(state.questions);

    if (anchorQuestionId) {
      const found = state.steps.findIndex(step => step.some(q => q.id === anchorQuestionId));
      if (found >= 0) state.stepIndex = found;
    }
    if (state.stepIndex > state.steps.length) state.stepIndex = state.steps.length;
  };

  // Config values may arrive as an object, a JSON string (the admin form) or a boolean.
  const cfg = widget.config || {};
  const cfgValue = (key) => {
    let v = cfg[key];
    if (typeof v === 'string') {
      const t = v.trim();
      if (t === 'true') return true;
      if (t === 'false') return false;
      if (t.startsWith('{') || t.startsWith('[')) { try { v = JSON.parse(t); } catch (e) { /* keep text */ } }
    }
    return v;
  };
  const cfgObject = (key) => {
    const v = cfgValue(key);
    return v && typeof v === 'object' && !Array.isArray(v) ? v : {};
  };

  const submit = async () => {
    // Simulate never submits: the response stays unsent and the finished screen shows directly.
    if (!sim) {
      const res = await fetch(`/api/questionnaires/responses/${state.responseId}/submit`,
        { method: 'POST', headers: HEADERS });
      if (!res.ok) throw new Error('submit ' + res.status);
    }
    if (cfgValue('finished') === false) {
      ctx.complete?.();
      container.innerHTML = '';
      ctx.advance?.('next');
      return;
    }
    renderFinished();
  };

  // ── Parts: derived from the questionnaire's own sections, never hardcoded ─────────────

  // Rough minutes a question takes, used only when a section does not state its own `minutes`.
  const MINUTES = {
    LONG_TEXT: 2, SHORT_TEXT: 0.5, URL: 0.5, SLIDER: 0.3, SINGLE_SELECT: 0.3, MULTI_SELECT: 0.5, CHIP_PICK: 1,
    RANKING: 0.7, ICON_GRID: 0.7, IMAGE_CHOICE: 0.3, PALETTE_CHOICE: 0.5, TYPE_SPECIMEN: 0.5,
    IMAGE_UPLOAD: 0.7, FILE_UPLOAD: 0.7, SYNTHESIS: 0.7
  };

  // Before a response exists nothing is "active" yet, so the full set stands in for it.
  const currentQuestions = () => (state.responseId && state.questions.length ? state.questions : state.allQuestions);

  const getParts = () => state.sections.map(s => {
    const questions = currentQuestions().filter(q => q.sectionKey === s.key);
    const estimate = Math.max(1, Math.round(questions.reduce((n, q) => n + (MINUTES[q.type] || 0.5), 0)));
    return {
      key: s.key, title: s.title || s.key, intent: s.intent, reflect: s.reflect, questions,
      minutes: Number(s.minutes) > 0 ? Number(s.minutes) : estimate
    };
  }).filter(p => p.questions.length);

  const partOfStep = (parts, stepIndex) => {
    const step = state.steps[stepIndex];
    return step ? parts.findIndex(p => p.key === step[0].sectionKey) : -1;
  };
  const stepsOfPart = (parts, partIndex) => {
    const out = [];
    state.steps.forEach((step, i) => { if (parts[partIndex] && step[0].sectionKey === parts[partIndex].key) out.push(i); });
    return out;
  };

  /**
   * One frame for every screen: a parts rail on a wide container, a segmented bar on a narrow one
   * (the switch is a container query in widget.css), the screen's own content, and a sticky footer.
   * pos = { cur, done, canJump, label }: the part shown as current, how many are finished, whether
   * finished parts can be reopened from the rail, and the top-bar text when there is no current part.
   */
  // The active theme's logo (the tenant's mark), drawn as a mask in the theme's text colour.
  const showLogo = widget.config?.railLogo === true || widget.config?.railLogo === 'true';
  const logoNode = () => {
    const logo = el('div', 'q-embed-logo');
    logo.setAttribute('role', 'img');
    logo.setAttribute('aria-label', String(widget.config?.railLogoAlt || '').trim() || 'Logo');
    return logo;
  };

  const buildFrame = (pos) => {
    container.innerHTML = '';
    refs = {};
    const parts = getParts();
    const app = el('div', 'q-embed-app' + (parts.length ? ' has-rail' : ''));

    if (parts.length) {
      const rail = el('nav', 'q-embed-rail');
      rail.setAttribute('aria-label', 'Your progress');
      const eyebrow = String(widget.config?.railEyebrow || '').trim();
      const railTitle = String(widget.config?.railTitle || '').trim() || state.title;
      if (showLogo || eyebrow || railTitle) {
        const head = el('div', 'q-embed-rail-head');
        if (showLogo) head.appendChild(logoNode());
        if (eyebrow) head.appendChild(el('div', 'q-embed-rail-eyebrow', eyebrow));
        if (railTitle) head.appendChild(el('div', 'q-embed-rail-title', railTitle));
        rail.appendChild(head);
      }
      const list = el('ol', 'q-embed-parts');
      parts.forEach((p, i) => {
        const done = i < pos.done;
        const item = el('li');
        const btn = el('button', 'q-embed-part' + (done ? ' done' : ''));
        btn.type = 'button';
        if (i === pos.cur) btn.setAttribute('aria-current', 'step');
        const dot = el('span', 'q-embed-dot', done ? '✓' : String(i + 1));
        dot.setAttribute('aria-hidden', 'true');
        btn.append(dot, document.createTextNode(p.title), el('small', null, done ? 'Done' : p.minutes + ' min'));
        if (pos.canJump && (sim || i <= state.maxPart) && i !== pos.cur) btn.onclick = () => jumpToPart(i);
        else btn.disabled = i !== pos.cur;
        item.appendChild(btn);
        list.appendChild(item);
      });
      rail.appendChild(list);
      const noteTitle = String(widget.config?.railNoteTitle || '').trim();
      const noteText = String(widget.config?.railNote || '').trim();
      if (noteTitle || noteText) {
        const note = el('div', 'q-embed-rail-note');
        if (noteTitle) note.appendChild(el('b', null, noteTitle));
        if (noteText) note.appendChild(el('p', null, noteText));
        rail.appendChild(note);
      }
      const saved = el('div', 'q-embed-rail-saved');
      saved.appendChild(saveStateNode());
      rail.appendChild(saved);
      app.appendChild(rail);
    }

    const col = el('div', 'q-embed-col');
    const top = el('div', 'q-embed-top');
    // On a narrow screen the rail is hidden, so the mark leads the progress bar instead.
    if (showLogo) top.appendChild(logoNode());
    const row = el('div', 'q-embed-top-row');
    if (parts.length && pos.cur >= 0 && pos.cur < parts.length) {
      const label = el('span');
      label.append(el('b', null, 'Part ' + (pos.cur + 1) + ' of ' + parts.length), document.createTextNode(' · ' + parts[pos.cur].title));
      row.append(label, saveStateNode());
      top.appendChild(row);
      const segs = el('div', 'q-embed-acts');
      if (!sim || !pos.canJump) segs.setAttribute('aria-hidden', 'true');
      parts.forEach((p, i) => {
        const cls = 'q-embed-act' + (i < pos.done ? ' done' : '') + (i === pos.cur ? ' current' : '');
        if (sim && pos.canJump) {
          // Simulate: the phone bar segments jump to any part (44px hit area, see widget.css).
          const seg = button(cls + ' q-embed-act-btn', '', () => jumpToPart(i));
          seg.setAttribute('aria-label', 'Go to part ' + (i + 1) + ': ' + p.title);
          if (i === pos.cur) seg.setAttribute('aria-current', 'step');
          segs.appendChild(seg);
        } else {
          segs.appendChild(el('span', cls));
        }
      });
      top.appendChild(segs);
    } else {
      row.append(el('b', null, String(widget.config?.railTitle || '').trim() || state.title || ''), el('span', null, pos.label || ''));
      top.appendChild(row);
    }
    col.appendChild(top);
    const main = el('div', 'q-embed-main');
    col.appendChild(main);
    const footer = el('footer', 'q-embed-footer');
    col.appendChild(footer);
    app.appendChild(col);
    container.appendChild(app);
    return { main, footer, parts };
  };

  /** A new screen starts at its heading: focus it (so it is read out) and bring it into view. */
  const settle = (heading) => {
    if (heading) {
      heading.tabIndex = -1;
      if (state.rendered) heading.focus({ preventScroll: true });
    }
    if (state.rendered && container.getBoundingClientRect().top < 0) container.scrollIntoView({ block: 'start' });
    state.rendered = true;
    paintSave();
  };

  // ── Help drawer: the host's panel, content from the core help endpoint. Never touches an answer ──

  const openHelp = (q) => {
    ctx.bus?.emit('questionnaire.help', { questionId: q.id });
    ctx.panel.open({
      title: 'A hand with this question',
      mount(body) {
        body.classList.add('q-help');
        body.appendChild(el('p', 'q-help-prompt', q.prompt));
        const slot = el('div', 'q-help-body');
        slot.setAttribute('aria-live', 'polite');
        slot.appendChild(el('p', 'q-help-note', 'Looking…'));
        body.appendChild(slot);
        body.appendChild(el('p', 'q-help-note', 'This is only guidance. It never changes your answer.'));
        body.appendChild(button('q-help-back', 'Back to my answer', () => ctx.panel.close()));
        fetch(`/api/public/questionnaire/questions/${encodeURIComponent(q.id)}/help`, { headers: HEADERS })
          .then(r => { if (!r.ok) throw new Error('help ' + r.status); return r.json(); })
          .then(help => {
            slot.innerHTML = '';
            const hasText = help && help.explanation && help.explanation.trim();
            const hasExample = help && help.example && help.example.trim();
            if (hasText) slot.appendChild(el('p', 'q-help-text', help.explanation));
            if (hasExample) {
              slot.appendChild(el('h3', 'q-help-sub', 'An example, to show the shape rather than to copy'));
              slot.appendChild(el('blockquote', 'q-help-example', help.example));
            }
            if (!hasText && !hasExample) {
              slot.appendChild(el('p', 'q-help-text',
                'There is no extra guidance for this one. Say it in your own words; there is no wrong answer.'));
            }
          })
          .catch(() => {
            slot.innerHTML = '';
            slot.appendChild(el('p', 'q-help-text', "We couldn't load help just now. Say it in your own words and carry on."));
          });
      }
    });
  };

  const renderStep = () => {
    const step = state.steps[state.stepIndex];
    if (!step) {
      release('Nothing further to answer.');
      return;
    }
    const probe = getParts();
    const cur = partOfStep(probe, state.stepIndex);
    if (cur > state.maxPart) state.maxPart = cur;
    const { main, footer, parts } = buildFrame({ cur, done: Math.max(cur, 0), canJump: true });
    const part = parts[cur];

    if (part && part.intent && stepsOfPart(parts, cur)[0] === state.stepIndex) {
      main.appendChild(el('div', 'q-embed-act-intent', part.intent));
    }

    step.forEach((q, i) => {
      refs[q.id] = {};
      const block = el('div', 'q-embed-question' + (i > 0 ? ' stacked' : ''));

      const meta = el('div', 'q-embed-meta');
      if (i === 0 && part) {
        const mine = stepsOfPart(parts, cur);
        meta.appendChild(el('span', 'q-embed-eyebrow',
          part.title + ' · ' + (mine.indexOf(state.stepIndex) + 1) + ' of about ' + mine.length));
      } else if (i === 0 && !parts.length) {
        meta.appendChild(el('span', 'q-embed-eyebrow', 'Question ' + (state.stepIndex + 1) + ' of ' + state.steps.length));
      }
      if (q.type !== 'SYNTHESIS') {
        meta.appendChild(el('span', 'q-embed-pill' + (q.required ? ' need' : ''), q.required ? 'Needed' : 'Optional'));
      }
      block.appendChild(meta);

      const promptEl = el(i === 0 ? 'h1' : 'h2', 'q-embed-prompt', q.prompt);
      promptEl.id = `${uid}-prompt-${q.id}`;
      block.setAttribute('role', 'group');
      block.setAttribute('aria-labelledby', promptEl.id);
      block.appendChild(promptEl);
      if (q.helpText) block.appendChild(el('div', 'q-embed-help', q.helpText));

      const body = el('div', 'q-embed-body');
      block.appendChild(body);
      (TYPES[q.type] ? TYPES[q.type].render : renderUnsupported)(body, q);

      // The prompt names each field, so a screen reader hears the question, not "edit text".
      body.querySelectorAll('input:not([type=file]):not([type=hidden]), textarea').forEach(ctl => {
        if (!ctl.hasAttribute('aria-label') && !ctl.hasAttribute('aria-labelledby')) {
          ctl.setAttribute('aria-labelledby', promptEl.id);
        }
        if (q.required) ctl.setAttribute('aria-required', 'true');
      });

      refs[q.id].error = el('div', 'q-embed-error');
      refs[q.id].error.setAttribute('role', 'alert');
      block.appendChild(refs[q.id].error);
      if (q.type !== 'SYNTHESIS' && cfgValue('help') !== false && ctx.panel?.open) {
        const hb = button('q-embed-help-btn', 'Need a hand with this one?', () => openHelp(q, hb));
        hb.setAttribute('aria-haspopup', 'dialog');
        block.appendChild(hb);
      }
      main.appendChild(block);
    });

    // Footer
    const last = state.stepIndex === state.steps.length - 1;
    const backBtn = el('button', 'q-embed-nav-btn q-embed-nav-ghost', 'Back');
    backBtn.type = 'button';
    backBtn.disabled = state.stepIndex === 0;
    backBtn.onclick = () => { keepDraft(); state.stepIndex--; renderStep(); };

    const nextBtn = el('button', 'q-embed-nav-btn q-embed-nav-primary', last ? (cfgValue('reviewBeforeSubmit') === true ? 'Review' : 'Submit') : 'Next');
    nextBtn.type = 'button';
    const goNext = async () => {
      nextBtn.disabled = true;
      let ok = false;
      try {
        ok = await persistStep();
      } finally {
        nextBtn.disabled = false;
      }
      if (!ok) return;

      // Answering this step may have brought later questions into play or taken them out,
      // so the next step is whatever follows *this* step in the list the server just gave us.
      const anchor = state.steps[state.stepIndex][0].id;
      const partKey = state.steps[state.stepIndex][0].sectionKey;
      try {
        await refreshActive(anchor);
        state.stepIndex++;
        if (state.stepIndex >= state.steps.length) {
          if (cfgValue('reviewBeforeSubmit') === true) {
            state.stepIndex = state.steps.length - 1;
            renderReview();
          } else {
            await submit();
          }
          return;
        }
      } catch (e) {
        // Saved, but we could not move on (network, or the final submit was refused): say so.
        if (state.stepIndex > 0 && state.stepIndex >= state.steps.length) state.stepIndex = state.steps.length - 1;
        setSave('error');
        return;
      }
      // Crossing into a new part: say back what this one told us before moving on.
      const entering = state.steps[state.stepIndex][0].sectionKey;
      if (entering !== partKey && renderReadBack(getParts().findIndex(p => p.key === partKey))) return;
      renderStep();
    };
    nextBtn.onclick = goNext;
    state.retry = goNext;
    footer.append(backBtn, saveStateNode(), nextBtn);
    settle(main.querySelector('.q-embed-prompt'));
  };

  const jumpToPart = (partIndex) => {
    keepDraft();
    const idx = stepsOfPart(getParts(), partIndex)[0];
    if (idx === undefined) return;
    state.stepIndex = idx;
    renderStep();
  };

  // A type this build has no renderer for. Says so rather than showing an empty step, because
  // the alternative is a client staring at a prompt with nothing to answer it with.
  const renderUnsupported = (body, q) => {
    body.appendChild(el('div', 'q-embed-help',
      'This question needs a newer version of the questionnaire. Please let us know — '
      + 'question type: ' + q.type));
  };

  const toggleRecording = async (q) => {
    const { micBtn, voiceStatus } = refs[q.id];
    if (state.recordingFor) {
      state.mediaRecorder.stop();
      state.recordingFor = null;
      micBtn.classList.remove('recording');
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      state.mediaRecorder = new MediaRecorder(stream);
      const audioChunks = [];
      state.mediaRecorder.ondataavailable = (e) => audioChunks.push(e.data);
      state.mediaRecorder.onstop = async () => {
        stream.getTracks().forEach(t => t.stop());
        const blob = new Blob(audioChunks, { type: 'audio/webm' });
        voiceStatus.textContent = 'Transcribing…';
        const form = new FormData();
        form.append('audio', blob, 'answer.webm');
        try {
          const res = await fetch(`/api/questionnaires/responses/${state.responseId}/answers/${q.id}/voice`, {
            method: 'POST', headers: { 'X-Api-Key': KEY }, body: form
          }).then(r => r.json());
          const transcript = JSON.parse(res.valueJson);
          if (refs[q.id].field) refs[q.id].field.value = transcript;
          state.answers[q.id] = transcript;
          voiceStatus.textContent = 'Transcribed — feel free to edit before continuing.';
        } catch (err) {
          voiceStatus.textContent = 'Transcription failed — you can type your answer instead.';
        }
      };
      state.mediaRecorder.start();
      state.recordingFor = q.id;
      micBtn.classList.add('recording');
      voiceStatus.textContent = 'Recording… click to stop.';
    } catch (err) {
      voiceStatus.textContent = 'Microphone access denied.';
    }
  };

  // ── Start, resume, review and finished screens ────────────────────────────────────────

  const totalMinutes = (parts, from) => parts.slice(from || 0).reduce((n, p) => n + p.minutes, 0);

  const bigHeading = (text) => {
    const h = el('h1', 'q-embed-prompt q-embed-h1', text);
    h.tabIndex = -1;
    return h;
  };

  const button = (cls, text, onclick) => {
    const b = el('button', cls, text);
    b.type = 'button';
    b.onclick = onclick;
    return b;
  };

  /** Create the response only now: a visit that never presses Begin leaves nothing behind. */
  const ensureResponse = async () => {
    if (state.responseId) return;
    const res = await fetch(
      `/api/questionnaires/${state.questionnaireId}/responses${ctx.simulate ? '?simulated=true' : ''}`,
      { method: 'POST', headers: HEADERS });
    if (!res.ok) throw new Error('start ' + res.status);
    state.responseId = (await res.json()).id;
    try {
      await ctx.saveContext?.({ ['__questionnaireResponse:' + widget.id]: state.responseId });
    } catch (e) { /* best effort: the server can still find the response by its id */ }
    await refreshActive();
    if (!state.steps.length) throw new Error('no applicable questions');
  };

  const failNote = (footer, message) => {
    let n = footer.parentNode.querySelector('.q-embed-error.screen');
    if (!n) {
      n = el('div', 'q-embed-error screen');
      n.setAttribute('role', 'alert');
      footer.parentNode.insertBefore(n, footer);
    }
    n.textContent = message;
  };

  const renderStart = () => {
    const intro = cfgObject('intro');
    const probe = getParts();
    const { main, footer, parts } = buildFrame({ cur: -1, done: 0, canJump: false,
      label: probe.length ? 'About ' + totalMinutes(probe) + ' minutes' : '' });
    const eyebrow = el('div', 'q-embed-meta');
    eyebrow.appendChild(el('span', 'q-embed-eyebrow', intro.eyebrow || 'Before you begin'));
    main.appendChild(eyebrow);
    const h = bigHeading(intro.title || state.title || 'Welcome');
    main.appendChild(h);
    const lede = intro.lede || state.description;
    if (lede) main.appendChild(el('p', 'q-embed-lede', lede));
    if (parts.length) {
      main.appendChild(el('p', 'q-embed-intro-meta',
        parts.length + ' parts · about ' + totalMinutes(parts) + ' minutes'));
    }
    const bullets = Array.isArray(intro.bullets) ? intro.bullets
      : ['Your answers save as you go.', 'Questions marked Optional can be skipped.',
         'You can leave and come back on this device.'];
    if (bullets.length) {
      const ul = el('ul', 'q-embed-bullets');
      bullets.forEach(b => ul.appendChild(el('li', null, String(b))));
      main.appendChild(ul);
    }
    const begin = button('q-embed-nav-btn q-embed-nav-primary', intro.begin || 'Begin', async () => {
      begin.disabled = true;
      try {
        await ensureResponse();
        renderStep();
      } catch (e) {
        begin.disabled = false;
        failNote(footer, "We couldn't start just now. Check your connection and try again.");
      }
    });
    footer.append(el('span'), begin);
    settle(h);
  };

  const renderResume = () => {
    const intro = cfgObject('intro');
    const probe = getParts();
    const cur = Math.max(0, partOfStep(probe, state.stepIndex));
    state.maxPart = Math.max(state.maxPart, cur);
    const { main, footer, parts } = buildFrame({ cur, done: cur, canJump: true });
    const eyebrow = el('div', 'q-embed-meta');
    eyebrow.appendChild(el('span', 'q-embed-eyebrow', 'Welcome back'));
    main.appendChild(eyebrow);
    const h = bigHeading(intro.resumeTitle || (parts.length ? 'You are in part ' + (cur + 1) + ' of ' + parts.length + ': ' + parts[cur].title : 'Welcome back'));
    main.appendChild(h);
    const left = totalMinutes(parts, cur);
    const where = parts.length
      ? 'Everything you answered is saved.' + (left ? ' About ' + left + ' minutes of questions to go.' : '')
      : 'Your answers so far are saved.';
    main.appendChild(el('p', 'q-embed-lede', where));
    // Where things stand, part by part (done parts can be reopened, as from the rail).
    const card = el('div', 'q-embed-card');
    parts.slice(0, cur + 1).forEach((p, i) => {
      const mine = stepsOfPart(parts, i);
      const answered = mine.filter(si => state.steps[si].some(q => !isEmpty(state.answers[q.id]))).length;
      const row = el('div', 'q-embed-rev-row');
      const dot = el('span', 'q-embed-dot' + (i === cur ? ' current' : ''), i < cur ? '\u2713' : String(i + 1));
      dot.setAttribute('aria-hidden', 'true');
      const t = el('div', 'q-embed-rev-text');
      t.append(el('b', null, p.title), el('span', null, answered + ' of ' + (i === cur ? 'about ' : '') + mine.length + ' screens'));
      row.append(dot, t);
      if (i < cur) row.appendChild(button('q-embed-link', 'Review', () => jumpToPart(i)));
      card.appendChild(row);
    });
    if (parts.length) main.appendChild(card);
    const review = button('q-embed-link q-embed-link-quiet', 'Review all my answers', () => renderReview());
    const again = button('q-embed-link q-embed-link-quiet', 'Start again from the beginning', async () => {
      if (!again.dataset.sure) {
        again.dataset.sure = '1';
        again.textContent = 'Really start again?';
        return;
      }
      again.disabled = true;
      try {
        state.responseId = null;
        state.answers = {};
        state.maxPart = 0;
        state.stepIndex = 0;
        state.questions = [];
        state.steps = [];
        await ensureResponse();
        renderStep();
      } catch (e) {
        again.disabled = false;
        failNote(footer, "We couldn't start again just now. Check your connection and try again.");
      }
    });
    const links = el('div', 'q-embed-links');
    links.append(review, again);
    main.appendChild(links);
    const go = button('q-embed-nav-btn q-embed-nav-primary', parts.length ? 'Continue with ' + parts[cur].title : 'Continue', () => renderStep());
    footer.append(el('span'), go);
    settle(h);
  };

  /** A short, honest rendering of a saved answer for the review list. */
  const summarise = (value) => {
    if (typeof value === 'string' || typeof value === 'number') {
      const t = String(value).trim();
      return t.length > 140 ? t.slice(0, 140).trimEnd() + '…' : t;
    }
    if (Array.isArray(value) && value.every(v => typeof v === 'string' || typeof v === 'number')) {
      return joinWords(value);
    }
    return 'Answered';
  };

  const renderReview = () => {
    const probe = getParts();
    state.maxPart = Math.max(state.maxPart, probe.length - 1);
    const { main, footer, parts } = buildFrame({ cur: -1, done: probe.length, canJump: true, label: 'Review' });
    const eyebrow = el('div', 'q-embed-meta');
    eyebrow.appendChild(el('span', 'q-embed-eyebrow', 'Last step'));
    main.appendChild(eyebrow);
    const h = bigHeading('Look it over, then send it to us');
    main.appendChild(h);
    main.appendChild(el('p', 'q-embed-lede',
      'Open any part to change an answer. Nothing is final until you press the button.'));
    let missing = 0, skipped = 0;
    const card = el('div', 'q-embed-card');
    parts.forEach((p, pi) => {
      const sec = el('section', 'q-embed-review-part');
      const asked = p.questions.filter(q => q.type !== 'SYNTHESIS');
      const done = asked.filter(q => !isEmpty(state.answers[q.id])).length;
      asked.forEach(q => { if (isEmpty(state.answers[q.id])) { if (q.required) missing++; else skipped++; } });
      const head = el('div', 'q-embed-review-head');
      const dot = el('span', 'q-embed-dot' + (done === asked.length ? ' done' : ''), done === asked.length ? '\u2713' : String(pi + 1));
      dot.setAttribute('aria-hidden', 'true');
      const t = el('div', 'q-embed-rev-text');
      t.append(el('h2', null, p.title), el('span', null, done + ' of ' + asked.length + ' answered'));
      head.append(dot, t, button('q-embed-link', 'Edit', () => jumpToPart(pi)));
      sec.appendChild(head);
      asked.forEach(q => {
        const row = el('div', 'q-embed-review-row');
        row.appendChild(el('div', 'q-embed-review-q', q.prompt));
        const v = state.answers[q.id];
        if (isEmpty(v)) {
          row.appendChild(el('div', 'q-embed-review-a blank', q.required ? 'Needed' : 'Skipped (optional)'));
        } else {
          row.appendChild(el('div', 'q-embed-review-a', summarise(v)));
        }
        sec.appendChild(row);
      });
      card.appendChild(sec);
    });
    main.appendChild(card);
    if (missing || skipped) {
      const banner = el('div', 'q-embed-banner');
      banner.setAttribute('role', 'status');
      banner.append(el('span', null, '\u24D8'),
        el('span', null, (missing ? missing + ' needed question' + (missing === 1 ? ' is' : 's are') + ' still blank. ' : '')
          + (skipped ? skipped + ' optional question' + (skipped === 1 ? ' was' : 's were') + ' left blank. You can still add '
            + (skipped === 1 ? 'it.' : 'them.') : '')));
      banner.firstChild.setAttribute('aria-hidden', 'true');
      main.appendChild(banner);
    }
    const back = button('q-embed-nav-btn q-embed-nav-ghost', 'Back', () => {
      state.stepIndex = Math.max(0, state.steps.length - 1);
      renderStep();
    });
    const send = button('q-embed-nav-btn q-embed-nav-primary', 'Submit', async () => {
      send.disabled = true;
      try {
        await submit();
      } catch (e) {
        send.disabled = false;
        failNote(footer, "We couldn't submit just now. Your answers are saved: try again.");
      }
    });
    footer.append(back, el('span'), send);
    settle(h);
  };

  // ── Part read-back: the client's own words, said back. Templates and quotes only, no model call ──

  /** The part's own `reflect` template when every {signal} in it has an answer; otherwise null. */
  const templatedReadBack = (part) => {
    if (!part.reflect || typeof part.reflect !== 'string') return null;
    const signals = [...part.reflect.matchAll(/\{([^{}]+)\}/g)].map(m => m[1].trim());
    if (signals.some(k => isEmpty(signalValue(k)))) return null;
    return fillTemplate(part.reflect, '');
  };

  /** Up to three short answers from the part, quoted back as given. */
  const quotedReadBack = (part) => {
    const quotes = [];
    part.questions.forEach(q => {
      if (quotes.length >= 3) return;
      const v = state.answers[q.id];
      if (isEmpty(v)) return;
      if (['SHORT_TEXT', 'LONG_TEXT', 'SINGLE_SELECT'].includes(q.type) && typeof v === 'string') {
        quotes.push({ prompt: q.prompt, text: summarise(v) });
      } else if (['CHIP_PICK', 'MULTI_SELECT'].includes(q.type) && Array.isArray(v) && v.length) {
        quotes.push({ prompt: q.prompt, text: summarise(v) });
      }
    });
    return quotes;
  };

  /** Shown after a finished part. Returns false (nothing shown) when there is nothing honest to say. */
  const renderReadBack = (partIndex) => {
    if (cfgValue('readBack') === false) return false;
    const probe = getParts();
    const part = probe[partIndex];
    if (!part) return false;
    const templated = templatedReadBack(part);
    const quotes = templated ? [] : quotedReadBack(part);
    if (!templated && !quotes.length) return false;

    state.maxPart = Math.max(state.maxPart, partIndex + 1);
    const { main, footer, parts } = buildFrame({ cur: partIndex + 1, done: partIndex + 1, canJump: true });
    const eyebrow = el('div', 'q-embed-meta');
    eyebrow.appendChild(el('span', 'q-embed-eyebrow', 'Part ' + (partIndex + 1) + ' of ' + parts.length + ' \u00B7 ' + part.title + ' \u00B7 done'));
    main.appendChild(eyebrow);
    const h = bigHeading('Here is what we heard so far');
    main.appendChild(h);
    if (templated) {
      main.appendChild(el('p', 'q-embed-readback', templated));
    } else {
      quotes.forEach(qt => {
        const fig = el('figure', 'q-embed-quote');
        fig.appendChild(el('blockquote', null, '“' + qt.text + '”'));
        fig.appendChild(el('figcaption', null, qt.prompt));
        main.appendChild(fig);
      });
    }
    const next = parts[partIndex + 1];
    if (next) {
      const box = el('div', 'q-embed-next-part');
      const dot = el('span', 'q-embed-dot', String(partIndex + 2));
      dot.setAttribute('aria-hidden', 'true');
      const text = el('div', 'q-embed-next-text');
      text.appendChild(el('b', null, 'Next: ' + next.title));
      text.appendChild(el('span', null, (next.intent ? next.intent + ' ' : '') + 'About ' + next.minutes + ' minutes.'));
      box.append(dot, text);
      main.appendChild(box);
    }
    const change = button('q-embed-nav-btn q-embed-nav-ghost', 'Change it', () => jumpToPart(partIndex));
    const go = button('q-embed-nav-btn q-embed-nav-primary', 'Continue', () => renderStep());
    footer.append(change, el('span'), go);
    settle(h);
    ctx.bus?.emit('questionnaire.readback', { part: part.key });
    return true;
  };

  const renderFinished = () => {
    const fin = cfgObject('finished');
    ctx.complete?.();
    container.innerHTML = '';
    const box = el('div', 'q-embed-finished');
    box.setAttribute('role', 'status');
    const mark = el('div', 'q-embed-done-mark', '\u2713');
    mark.setAttribute('aria-hidden', 'true');
    box.appendChild(mark);
    const h = bigHeading(fin.title || 'Thank you');
    box.appendChild(h);
    box.appendChild(el('p', 'q-embed-lede', fin.lede || 'That is everything we need from you.'));
    if (Array.isArray(fin.next) && fin.next.length) {
      box.appendChild(el('h2', 'q-embed-next-title', fin.nextTitle || 'What happens next'));
      const ol = el('ol', 'q-embed-next');
      fin.next.forEach(n => ol.appendChild(el('li', null, String(n))));
      box.appendChild(ol);
    }
    box.appendChild(button('q-embed-nav-btn q-embed-nav-primary', fin.button || 'Continue', () => ctx.advance?.('next')));
    container.appendChild(box);
    h.focus({ preventScroll: true });
    if (container.getBoundingClientRect().top < 0) container.scrollIntoView({ block: 'start' });
  };

  // ── Boot ──────────────────────────────────────────────────────────────────

  renderStatus(container, 'Loading…');
  try {
    const detail = await fetch(`/api/questionnaires/${state.questionnaireId}`, { headers: HEADERS })
      .then(r => { if (!r.ok) throw new Error('questionnaire ' + r.status); return r.json(); });

    state.title = (detail.questionnaire || {}).title || '';
    state.description = (detail.questionnaire || {}).description || '';
    state.allQuestions = detail.questions || [];
    state.allQuestions.forEach(q => {
      if (q.signalKey) state.questionIdBySignal[q.signalKey] = q.id;
    });
    try {
      const sections = JSON.parse((detail.questionnaire || {}).sectionsJson || '[]');
      if (Array.isArray(sections)) state.sections = sections;
    } catch (e) { /* a questionnaire without acts falls back to a step count */ }

    if (!state.allQuestions.length) {
      release('This questionnaire has no questions configured.');
      return;
    }

    // A visitor who reloads (or comes back) carries on with the response they started: the id was
    // saved in the flow session, and the server says whether it can still be continued.
    let resumed = null;
    if (!ctx.simulate && ctx.session?.token) {
      try {
        const r = await fetch(
          `/api/public/questionnaire/flow-sessions/${ctx.session.token}/widgets/${widget.id}/resume`
          + `?questionnaireId=${encodeURIComponent(state.questionnaireId)}`, { headers: HEADERS });
        if (r.ok) {
          const body = await r.json();
          if (body && body.responseId) resumed = body;
        }
      } catch (e) { /* no resume available: start a new response below */ }
    }

    const introOn = cfgValue('intro') !== false;
    if (resumed) {
      state.responseId = resumed.responseId;
      (resumed.answers || []).forEach(a => {
        try { state.answers[a.questionId] = JSON.parse(a.valueJson); } catch (e) { /* skip unreadable */ }
      });
      await refreshActive();
      if (!state.steps.length) {
        release('This questionnaire has no questions that apply right now.');
        return;
      }
      // Answers are saved when a part is completed, so any part with an answer was finished: carry on
      // at the part after the last of those (optional questions left blank never pull a visitor back).
      let last = -1;
      state.steps.forEach((step, i) => { if (step.some(q => !isEmpty(state.answers[q.id]))) last = i; });
      state.stepIndex = Math.min(last + 1, state.steps.length - 1);
      if (introOn && last >= 0) renderResume(); else renderStep();
      return;
    }

    // No response exists until the visitor presses Begin (or at once when the intro is switched off).
    if (introOn) {
      renderStart();
    } else {
      await ensureResponse();
      renderStep();
    }
  } catch (e) {
    release('This questionnaire is not available right now.');
  }
}
