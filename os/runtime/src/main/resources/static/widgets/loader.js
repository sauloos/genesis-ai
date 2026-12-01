/**
 * Generic client-side widget loader. A widget's UI+logic lives at
 * /widgets/<widgetType>/widget.js (+ optional widget.css), resolved purely by
 * widgetType convention — no registry to edit here to add a new widget, on the
 * core team's part or a tenant's: drop the two files at that path and it's usable.
 *
 * Extend, don't copy: another module changes a widget by registering a WidgetExtension
 * bean (listed at /widgets/extensions.json), never by shipping a file at the widget's
 * path. Each extension module exports mount(container, widget, ctx, base) and calls
 * base(container, widget, ctx) to mount the layer beneath it; extensions chain innermost
 * first.
 *
 * Host services: besides mountWidget, this module exports createPageServices(), which gives a
 * host the page-scoped ctx members every widget may rely on (ctx.panel, ctx.bus and
 * ctx.mountWidget). A host creates one set per rendered page and passes it on every widget's
 * ctx; mountWidget fills in any member a host left out, so every host supplies them.
 */
const modulePromises = new Map();
const cssLoaded = new Set();
let extensionsPromise = null;

// Token defaults (status colours, artwork surface) every widget stylesheet may rely on, and
// host.css, which styles the chrome widgets borrow from the host (the ctx.panel drawer).
function loadTokens() {
  if (document.querySelector('link[data-widget-tokens]')) return;
  const link = document.createElement('link');
  link.rel = 'stylesheet';
  link.href = '/widgets/tokens.css';
  link.dataset.widgetTokens = '';
  document.head.appendChild(link);
  const host = document.createElement('link');
  host.rel = 'stylesheet';
  host.href = '/widgets/host.css';
  host.dataset.widgetHost = '';
  document.head.appendChild(host);
}

function loadCss(href) {
  loadTokens();
  if (cssLoaded.has(href)) return;
  cssLoaded.add(href);
  const link = document.createElement('link');
  link.rel = 'stylesheet';
  link.href = href;
  link.onerror = () => link.remove(); // stylesheets are optional
  document.head.appendChild(link);
}

function loadModule(url) {
  let promise = modulePromises.get(url);
  if (!promise) {
    promise = import(url);
    modulePromises.set(url, promise);
  }
  return promise;
}

function loadExtensions() {
  if (!extensionsPromise) {
    extensionsPromise = fetch('/widgets/extensions.json')
      .then(r => (r.ok ? r.json() : {}))
      .catch(() => ({}));
  }
  return extensionsPromise;
}

/**
 * @param {string} widgetType
 * @param {HTMLElement} container
 * @param {{id?: string, slotKey?: string, orderInSlot?: number, widgetType?: string, config: object}} widget
 * @param {{
 *   simulate?: boolean,
 *   outcomes?: {key: string, label: string}[],
 *   page?: {ended: boolean, widgetCount: number},
 *   requireCompletion?: () => void,
 *   complete?: () => void,
 *   onOutcome?: (key?: string) => void,
 *   advance?: (key: string) => void,
 *   session?: {token: string, fetch: (path: string, init?: RequestInit) => Promise<Response>},
 *   saveContext?: (patch: object) => Promise<Response>,
 *   panel?: {open: (opts: {title?: string, mount: (body: HTMLElement) => any, onClose?: () => void}) => {close: () => void, body: HTMLElement}, close: () => void, isOpen: () => boolean},
 *   bus?: {emit: (topic: string, payload?: any) => void, on: (topic: string, fn: (payload: any) => void) => () => void},
 *   mountWidget?: (type: string, container: HTMLElement, config?: object, overrides?: object) => Promise<any>
 * }} ctx  host services; flow-runtime.html supplies all of them (see the CLAUDE.md mount-contract
 *   table), other hosts any subset. panel, bus and mountWidget are always present: a member a
 *   host leaves out comes from a document-wide createPageServices() set.
 */
export async function mountWidget(widgetType, container, widget, ctx) {
  loadCss(`/widgets/${widgetType}/widget.css`);
  const fullCtx = withPageServices(ctx || {}, widget);
  const [baseModule, extensions] = await Promise.all([
    loadModule(`/widgets/${widgetType}/widget.js`),
    loadExtensions(),
  ]);
  let mount = (c, w, x) => baseModule.mount(c, w, x || {});
  for (const url of extensions[widgetType] || []) {
    loadCss(url.replace(/\.js$/, '.css'));
    const ext = await loadModule(url);
    const inner = mount;
    mount = (c, w, x) => ext.mount(c, w, x || {}, inner);
  }
  return mount(container, widget, fullCtx);
}

// ── Page services: ctx.bus, ctx.panel, ctx.mountWidget ──────────────────────────────────

let fallbackServices = null;

function withPageServices(ctx, widget) {
  if (!ctx.bus || !ctx.panel) {
    if (!fallbackServices) fallbackServices = createPageServices();
    if (!ctx.bus) ctx.bus = fallbackServices.bus;
    if (!ctx.panel) ctx.panel = fallbackServices.panel;
  }
  if (!ctx.mountWidget) ctx.mountWidget = childMounter(ctx, widget);
  return ctx;
}

function kebab(type) {
  return type.replace(/[A-Z]/g, c => '-' + c.toLowerCase());
}

/**
 * ctx.mountWidget(type, container, config, overrides?) mounts another widget (by type, through
 * this loader, so extensions apply) into a container the calling widget owns, e.g. a panel body.
 * The child shares the parent's simulate flag, page, session, saveContext, bus and panel. It never
 * blocks or advances the page: requireCompletion/complete are no-ops and onOutcome/advance emit
 * 'widget.outcome' { type, key } on the bus, unless the caller passes its own in overrides.
 */
function childMounter(parent, parentWidget) {
  let seq = 0;
  return (type, container, config, overrides) => {
    container.classList.add('widget-' + kebab(type));
    const child = {
      id: `${(parentWidget && parentWidget.id) || 'widget'}:${type}:${++seq}`,
      slotKey: 'panel',
      orderInSlot: seq,
      widgetType: type,
      config: config || {},
    };
    const outcome = (key) => parent.bus.emit('widget.outcome', { type, key: key || 'next' });
    const childCtx = {
      simulate: !!parent.simulate,
      outcomes: [],
      page: parent.page,
      session: parent.session,
      saveContext: parent.saveContext,
      bus: parent.bus,
      panel: parent.panel,
      requireCompletion() {},
      complete() {},
      onOutcome: outcome,
      advance: outcome,
      ...(overrides || {}),
    };
    return mountWidget(type, container, child, childCtx);
  };
}

/**
 * Creates one page's host services. A host calls it once per rendered page, passes the result's
 * bus and panel on every widget's ctx, and calls dispose() when the page changes, which closes
 * the panel and drops every bus listener. Topics are free strings; there is no registry.
 *
 * @returns {{bus: {emit: Function, on: Function}, panel: {open: Function, close: Function, isOpen: Function}, dispose: () => void}}
 */
export function createPageServices() {
  const listeners = new Map();
  const bus = {
    emit(topic, payload) {
      for (const fn of [...(listeners.get(topic) || [])]) {
        try { fn(payload); } catch (e) { console.warn(`bus listener for "${topic}" failed`, e); }
      }
    },
    /** Subscribes fn to topic; returns an unsubscribe function. */
    on(topic, fn) {
      if (!listeners.has(topic)) listeners.set(topic, new Set());
      listeners.get(topic).add(fn);
      return () => listeners.get(topic)?.delete(fn);
    },
  };
  const panel = createPanel();
  return {
    bus,
    panel,
    dispose() {
      panel.close();
      listeners.clear();
    },
  };
}

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), '
  + 'textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

let panelSeq = 0;
// Only one drawer is open in a document at a time, whichever page services opened it.
let closeOpenPanel = null;
// True while open() closes the drawer it replaces: the new drawer takes over its history entry
// instead of going back (an async popstate would otherwise close the new drawer at once).
let handingOver = false;

/**
 * The host drawer behind ctx.panel: a side sheet on desktop, full screen under 640px (host.css).
 * open({ title, mount(body), onClose? }) closes any open drawer, then calls mount with the
 * drawer's empty body; mount may return a cleanup function (or a promise of one), run on close.
 * The drawer traps focus, closes on Esc, the backdrop, its close button and the browser back
 * gesture, and gives focus back to the element that had it.
 */
function createPanel() {
  let current = null;
  const nav = window.history;

  function close() {
    if (!current) return;
    const c = current;
    current = null;
    if (closeOpenPanel === close) closeOpenPanel = null;
    document.removeEventListener('keydown', c.onKey, true);
    window.removeEventListener('popstate', c.onPop);
    Promise.resolve(c.cleanup).then(fn => { if (typeof fn === 'function') fn(); }).catch(() => {});
    c.root.remove();
    document.documentElement.classList.remove('gw-panel-locked');
    if (c.pushed && !handingOver && nav.state && nav.state.gwPanel === c.id) nav.back();
    try { if (c.onClose) c.onClose(); } catch (_) { /* a widget's onClose never breaks the host */ }
    if (c.returnFocus && document.contains(c.returnFocus) && c.returnFocus.focus) c.returnFocus.focus();
  }

  function open({ title, mount, onClose } = {}) {
    let replace = false;
    if (closeOpenPanel) {
      replace = !!(nav.state && nav.state.gwPanel);
      handingOver = true;
      try { closeOpenPanel(); } finally { handingOver = false; }
    }
    loadTokens();
    const id = 'gw-panel-' + (++panelSeq);
    const root = document.createElement('div');
    root.className = 'gw-panel-root';
    const backdrop = document.createElement('div');
    backdrop.className = 'gw-panel-backdrop';
    const sheet = document.createElement('div');
    sheet.className = 'gw-panel';
    sheet.setAttribute('role', 'dialog');
    sheet.setAttribute('aria-modal', 'true');
    sheet.tabIndex = -1;
    const head = document.createElement('div');
    head.className = 'gw-panel-head';
    const heading = document.createElement('h2');
    heading.className = 'gw-panel-title';
    heading.id = id + '-title';
    heading.textContent = title || '';
    sheet.setAttribute('aria-labelledby', heading.id);
    const closeBtn = document.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'gw-panel-close';
    closeBtn.setAttribute('aria-label', 'Close');
    closeBtn.textContent = '×';
    head.append(heading, closeBtn);
    const body = document.createElement('div');
    body.className = 'gw-panel-body';
    sheet.append(head, body);
    root.append(backdrop, sheet);

    const onKey = (e) => {
      if (!current || current.id !== id) return;
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        close();
      } else if (e.key === 'Tab') {
        const items = [...sheet.querySelectorAll(FOCUSABLE)].filter(n => n.getClientRects().length > 0);
        if (!items.length) { e.preventDefault(); sheet.focus(); return; }
        const first = items[0];
        const last = items[items.length - 1];
        const inside = sheet.contains(document.activeElement);
        if (e.shiftKey && (!inside || document.activeElement === first || document.activeElement === sheet)) {
          e.preventDefault(); last.focus();
        } else if (!e.shiftKey && (!inside || document.activeElement === last)) {
          e.preventDefault(); first.focus();
        }
      }
    };
    const onPop = () => {
      if (!current || current.id !== id) return;
      current.pushed = false; // the browser already went back
      close();
    };

    current = { id, root, onKey, onPop, onClose, returnFocus: document.activeElement, pushed: false, cleanup: null };
    closeOpenPanel = close;
    backdrop.addEventListener('click', close);
    closeBtn.addEventListener('click', close);
    document.addEventListener('keydown', onKey, true);
    try {
      if (replace) nav.replaceState({ ...(nav.state || {}), gwPanel: id }, '');
      else nav.pushState({ ...(nav.state || {}), gwPanel: id }, '');
      current.pushed = true;
      window.addEventListener('popstate', onPop);
    } catch (_) { /* a sandboxed frame may refuse; Esc and the close button still work */ }
    document.body.appendChild(root);
    document.documentElement.classList.add('gw-panel-locked');
    try {
      current.cleanup = typeof mount === 'function' ? mount(body) : null;
    } catch (e) {
      console.warn('panel mount failed', e);
    }
    (body.querySelector(FOCUSABLE) || closeBtn).focus();
    return { close, body };
  }

  return { open, close, isOpen: () => !!current };
}
