# Admin shell

One visual standard for every `/dashboard/*` admin page, modelled on the left panel of
`page-flows.html`. Pilot pages on it: `agents.html`, `clients.html`, `usage.html` (os/runtime).

Files (os/runtime `static/`, public static assets, no auth needed; the pages they style are
protected by `BasicAuthFilter`):

- `/admin-shell.css`: shell layout, tokens, primitives.
- `/admin-shell.js`: a classic script (not an ES module), so it can be included with a plain
  `<script src>` and called from an inline script. Defines the globals `mountAdminShell` and `adminToast`.

Do not edit these two files to migrate a page. Page-specific CSS stays in the page's own `<style>`.

## Page skeleton

```html
<head>
  <link rel="stylesheet" href="/admin-shell.css">
  <style>/* page-specific rules only, --theme-* tokens, no colour literals */</style>
  <link rel="stylesheet" href="/api/themes/active/styles.css">   <!-- last: theme overrides tokens -->
</head>
<body class="admin-shell">
  ...the page content, as plain top-level elements (cards, tables)...
  <div id="toast"></div>
  <script src="/admin-shell.js"></script>
  <script>
    const shell = mountAdminShell({ title: 'Clients', active: 'clients', subtitle: '...', sidebar: el => { ... } });
    // page script: keep every existing element id
  </script>
</body>
```

`mountAdminShell` must be called before any code that looks up elements created in `sidebar`.
It moves every top-level body node (except script/style/link/`#toast`) into the main area.

## `mountAdminShell({ title, active, subtitle?, width?, sidebar? })`

| Option | Meaning |
|---|---|
| `title` | badge text in the sidebar and the page `<h1>` |
| `active` | nav key (`'agents'`) or full path (`'/dashboard/agents'`) to highlight |
| `subtitle` | optional line under the title |
| `width` | `'wide'` (default, max 1100px), `'narrow'` (760px, forms) or `'full'` |
| `sidebar` | `(el) => void`; fill the contextual area under the header |

Returns `{ sidebar, main, actions, toast, closeSide }`: the sidebar body element, the content wrapper, the
page-title action row (append buttons there) and `toast(msg, ok = true)`. `adminToast` is the same function.

The shell builds the sidebar (logo mask of `/api/themes/active/logo` linking to `/dashboard`, mode
badge, hamburger `#nav-toggle` with `aria-expanded`, closing on outside click and Esc, `#nav-menu`),
an environment badge in the sidebar footer (from `/api/admin/env`; pages must not add their own),
the main area and `#toast`.

## Navigation

The one canonical list is the `NAV` array in `admin-shell.js` (Dashboard, Consultant, Training,
Playground, Agents, Questionnaires, Products, Knowledge, Page Flows, Themes, Clients, Activity,
Subscription tiers, RSS feeds, Quotas, Onboarding). Module pages (usage, standing, gardener, print
pages, starter kits, brands' templates and client quota) are NOT listed there: they register an
`AdminNavExtension` bean and arrive from `GET /api/admin/nav-extensions`, appended after a separator,
de-duplicated by path. A new module admin page needs no shell change. Adding a core os/runtime page
means adding one line to `NAV`.

## Sidebar building blocks (classes for the `sidebar(el)` callback)

`.side-section` (padded group), `.side-title`, `.side-btn` (primary sidebar button, like New page flow),
`.side-list` + `.side-item[.active]` (+ `.side-name`, `.side-sub`), `.side-field` (label + input/select),
`.side-group` (stacked toggle buttons, `aria-pressed` for the selected one).

## Main-area primitives (all prefixed `as-`)

`.as-card` / `.as-card-title`, `.as-grid`, `.as-stats` / `.as-stat` (+ `-label`, `-value`),
`.as-toolbar`, `.as-table-wrap` + `table.as-table` (cells `.num`, `.name`), `.as-field`
(label above control; also wraps a label directly), `.as-input`, `.as-select`, `.as-check`,
buttons `.as-btn` + `-primary` / `-secondary` / `-danger` / `-sm`, pills `.as-pill` + `-ok` / `-info` /
`-warn` / `-err` / `-accent`, `.as-empty`, `.as-error`, `.as-pagination`, `.as-muted`, `.as-mono`.

## Tokens

`admin-shell.css` defines defaults on `:root` with the page-flows names and values
(`--theme-body-bg`, `--theme-text-primary`, `--theme-card-bg`, `--theme-card-border`, `--theme-divider`, ...),
so the active theme CSS still wins. Differences: `--theme-text-muted` defaults to 0.6 alpha (AA on card
backgrounds; page-flows used 0.5), and `--theme-btn-border-hover` now has a default. Shell-only additions:
`--theme-accent`, `--theme-accent-ink`, `--theme-sidebar-bg`, `--theme-sidebar-border`, `--theme-menu-bg`,
`--theme-menu-border`, `--theme-toast-bg`, `--theme-danger`, `--theme-warning`, `--theme-success`,
`--theme-info`, `--theme-violet`, `--theme-focus`. Use small text in `--theme-text-muted`, not
`--theme-text-label` (labels fail AA).

## Responsive

Under 760px the sidebar becomes a sticky top bar with the hamburger. If `sidebar()` added content, a
list button appears in the bar and opens that content as a dropdown panel. The body scrolls normally;
no horizontal page scroll (wrap wide tables in `.as-table-wrap`).

## Migration checklist for a page

1. Add `<link href="/admin-shell.css">` before the page `<style>`; keep the theme link last.
2. `<body class="admin-shell">`; delete `<header>`, hero/back button/logo, the page's own nav menu and
   nav-extensions fetch, env badge markup + script, and the duplicated base CSS (reset, `:root` tokens,
   body background, `#toast`).
3. Keep `<div id="toast"></div>`; replace the page's own `toast()` with `shell.toast` (or `adminToast`).
4. Add `<script src="/admin-shell.js">` and call `mountAdminShell` first thing in the page script.
5. Natural list or filters/page actions go in the `sidebar` callback; summary content stays in main.
6. Swap page classes for the primitives (cards, tables, buttons, pills), keep every element id the
   script uses, and replace colour literals with tokens.
7. Verify at 1280 and 390 wide: no console errors, `scrollWidth <= innerWidth`, nav menu opens/Esc closes,
   keyboard focus visible.
8. Do not touch `admin-shell.*`. If a primitive is missing, put the rule in the page and flag it.

## Coverage

Every `/dashboard/*` admin page is on the shell (2026-11-30): all os/runtime admin pages, page-flows,
standing, gardener, the five fulfilment pages, and brands' templates and client quota
(`client-quota.html`, renamed so it no longer collides with os/runtime's `quota.html`). Not admin
chrome, deliberately: `widget-preview.html`, `flow-runtime.html`, brands' public `index.html`.

Two rules learned in the migration:
- A page must not have its own top-level `id="main"`: the shell creates `<main id="main">` and skips
  an existing one. Rename it (`#pf-root`, `#eng-main`).
- On the phone top bar the shell closes the list panel when a `.side-item` or `.side-btn` is clicked;
  `shell.closeSide()` closes it from code.

## Known gaps (page-local CSS covers them today)

An app/full-bleed mode for canvas and chat pages (page-flows, console, training each make `#main` a
flex column in page CSS), `sidebar: false` for pages with nothing in the sidebar, a progress bar,
a toggle switch, a segmented control, a modal/confirm primitive, a list row with a hover-revealed
action, form-field grids with help lines, and a collapsible `.side-section`.
