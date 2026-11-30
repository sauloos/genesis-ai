/*
 * Shared client data access for customer widgets (core, imported as '../client-data.js').
 *
 * Widgets on one page often read the same /api/client/* endpoints. This module de-duplicates
 * in-flight requests, keeps a short page-lifetime cache, gives every failure the same shape
 * and offers one shared polling timer per path. GET only: widgets keep their own POSTs.
 */
const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };
const DEFAULT_MAX_AGE_MS = 10000;

const cache = new Map();     // path -> { at, data }
const inflight = new Map();  // path -> Promise
const pollers = new Map();   // path -> { fns:Set, timer, intervalMs }

function messageFor(status) {
  return status === 401 ? 'Please sign in again.' : 'Something went wrong. Please try again.';
}

function failure(status, cause) {
  const err = new Error(messageFor(status));
  err.status = status;
  if (status === 404) err.notAvailable = true;
  if (cause) err.cause = cause;
  return err;
}

/** GET a JSON path. Resolves parsed JSON (null for an empty body). Rejects with err.status / err.message. */
export function getJson(path, opts = {}) {
  const maxAgeMs = opts.maxAgeMs == null ? DEFAULT_MAX_AGE_MS : opts.maxAgeMs;
  const hit = cache.get(path);
  if (hit && maxAgeMs > 0 && Date.now() - hit.at <= maxAgeMs) return Promise.resolve(hit.data);
  if (inflight.has(path)) return inflight.get(path);
  const request = (async () => {
    let res;
    try {
      res = await fetch(path, { credentials: 'same-origin', headers: HEADERS, cache: 'no-store' });
    } catch (e) {
      throw failure(0, e);
    }
    if (!res.ok) throw failure(res.status);
    let data = null;
    try { const text = await res.text(); data = text ? JSON.parse(text) : null; } catch (e) { throw failure(res.status, e); }
    cache.set(path, { at: Date.now(), data });
    return data;
  })();
  inflight.set(path, request);
  const clear = () => { if (inflight.get(path) === request) inflight.delete(path); };
  request.then(clear, clear);
  return request;
}

/** Drop cached entries whose path starts with prefix (all when prefix is omitted). */
export function invalidate(prefix = '') {
  for (const key of [...cache.keys()]) if (key.startsWith(prefix)) cache.delete(key);
}

function tick(path, state) {
  if (typeof document !== 'undefined' && document.hidden) return;
  // A cache window just under the interval lets subscribers of one path share each fetch.
  getJson(path, { maxAgeMs: Math.max(0, state.intervalMs - 500) }).then(
    data => state.fns.forEach(fn => { try { fn(data, null); } catch (_) { /* subscriber failed */ } }),
    err => state.fns.forEach(fn => { try { fn(null, err); } catch (_) { /* subscriber failed */ } }));
}

/**
 * Poll path every intervalMs (default 60s), calling fn(data, err) after each fetch. One timer per
 * path, paused while the tab is hidden. Does not call fn immediately. Returns unsubscribe.
 */
export function subscribe(path, fn, opts = {}) {
  const intervalMs = opts.intervalMs || 60000;
  let state = pollers.get(path);
  if (!state) {
    state = { fns: new Set(), timer: null, intervalMs };
    state.timer = setInterval(() => tick(path, state), intervalMs);
    pollers.set(path, state);
  } else if (intervalMs < state.intervalMs) {
    state.intervalMs = intervalMs;
    clearInterval(state.timer);
    state.timer = setInterval(() => tick(path, state), intervalMs);
  }
  state.fns.add(fn);
  return () => {
    state.fns.delete(fn);
    if (!state.fns.size) { clearInterval(state.timer); if (pollers.get(path) === state) pollers.delete(path); }
  };
}

/** When a widget emits decisions.changed on the page bus, drop cached decisions/* reads. Returns unsubscribe. */
export function bindBus(bus) {
  if (!bus || typeof bus.on !== 'function') return () => {};
  return bus.on('decisions.changed', () => invalidate('/api/client/decisions')) || (() => {});
}
