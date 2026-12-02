/*
 * The visitor's chosen item (for example a brand direction) as a display label, kept for the
 * browser tab so later pages of the same flow can show an order summary. Display only: the
 * server never trusts it, and nothing is charged or granted from it.
 * Core, imported as '../journey-choice.js'.
 */
const KEY = 'gb.journey.choice';

export function saveChoice(choice) {
  try { sessionStorage.setItem(KEY, JSON.stringify({ label: String(choice?.label || '').slice(0, 80) })); } catch (_) { /* no storage */ }
}

/** The saved label, or '' when there is none (or storage is unavailable). */
export function chosenLabel() {
  try { return String(JSON.parse(sessionStorage.getItem(KEY) || '{}').label || ''); } catch (_) { return ''; }
}
