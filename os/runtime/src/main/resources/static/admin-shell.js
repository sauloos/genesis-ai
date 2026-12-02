/* Genesis admin shell. CLASSIC script (not an ES module): include with a plain
 * <script src="/admin-shell.js"></script> and call mountAdminShell(...) from an inline
 * script at the end of <body>. It defines two globals: mountAdminShell and adminToast.
 * Contract: docs/admin-shell.md.
 *
 * mountAdminShell({ title, active, subtitle?, width?, sidebar? }) -> { sidebar, main, actions, toast }
 *   title    badge text in the sidebar and the page <h1>
 *   active   nav key ("agents") or full path ("/dashboard/agents") to highlight
 *   subtitle optional line under the <h1>
 *   width    'wide' (default, 1100px) | 'narrow' (760px) | 'full'
 *   sidebar  (el) => void, fills the contextual area under the header (list, filters, actions)
 */
(function () {
  'use strict';

  // The ONE canonical admin link list. Module pages (usage, standing, gardener, print, ...) are
  // NOT listed here: they register an AdminNavExtension bean and arrive via /api/admin/nav-extensions.
  var NAV = [
    ['Dashboard', '/dashboard'],
    ['Consultant', '/dashboard/console'],
    ['Training', '/dashboard/training'],
    ['Playground', '/dashboard/playground'],
    ['Agents', '/dashboard/agents'],
    ['Questionnaires', '/dashboard/questionnaires'],
    ['Products', '/dashboard/products'],
    ['Knowledge', '/dashboard/knowledge'],
    ['Page Flows', '/dashboard/page-flows'],
    ['Themes', '/dashboard/themes'],
    ['Clients', '/dashboard/clients'],
    ['Activity', '/dashboard/activity'],
    ['Subscription tiers', '/dashboard/subscription-tiers'],
    ['RSS feeds', '/dashboard/rss-feeds'],
    ['Quotas', '/dashboard/quotas'],
    ['Team contacts', '/dashboard/team-contacts'],
    ['Onboarding', '/dashboard/onboarding']
  ];

  var ICON_MENU = '<svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true"><line x1="2" y1="4" x2="14" y2="4"/><line x1="2" y1="8" x2="14" y2="8"/><line x1="2" y1="12" x2="14" y2="12"/></svg>';
  var ICON_LIST = '<svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true"><circle cx="3" cy="4" r=".6"/><circle cx="3" cy="8" r=".6"/><circle cx="3" cy="12" r=".6"/><line x1="6" y1="4" x2="14" y2="4"/><line x1="6" y1="8" x2="14" y2="8"/><line x1="6" y1="12" x2="14" y2="12"/></svg>';

  var toastTimer = null;
  function toast(msg, ok) {
    var el = document.getElementById('toast');
    if (!el) return;
    el.textContent = msg;
    el.className = 'show ' + (ok === false ? 'err' : 'ok');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { el.classList.remove('show'); }, 3000);
  }

  function el(tag, attrs, html) {
    var e = document.createElement(tag);
    for (var k in (attrs || {})) e.setAttribute(k, attrs[k]);
    if (html != null) e.innerHTML = html;
    return e;
  }
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }

  function isActive(path, active) {
    if (!active) return false;
    return path === active || path.replace(/^\/dashboard\/?/, '') === active;
  }

  function mountAdminShell(opts) {
    opts = opts || {};
    var title = opts.title || 'Admin';
    var body = document.body;
    body.classList.add('admin-shell');

    // Collect the page's own content before building the shell.
    var keep = { SCRIPT: 1, STYLE: 1, LINK: 1, TEMPLATE: 1, NOSCRIPT: 1 };
    var content = [];
    Array.prototype.slice.call(body.childNodes).forEach(function (n) {
      if (n.nodeType === 1 && (keep[n.tagName] || n.id === 'toast' || n.id === 'sidebar' || n.id === 'main')) return;
      if (n.nodeType === 3 && !n.textContent.trim()) return;
      content.push(n);
    });

    // Sidebar
    var sidebar = el('aside', { id: 'sidebar' });
    var header = el('div', { id: 'sidebar-header' });
    header.innerHTML =
      '<a href="/dashboard" aria-label="Genesis dashboard"><div class="sidebar-logo" role="img" aria-label="Genesis"></div></a>' +
      '<div class="mode-badge">' + esc(title) + '</div>';
    var sideToggle = el('button', { id: 'side-toggle', type: 'button', 'aria-label': title + ' list', 'aria-expanded': 'false', 'aria-controls': 'sidebar-body' }, ICON_LIST);
    var navToggle = el('button', { id: 'nav-toggle', type: 'button', 'aria-label': 'Menu', 'aria-expanded': 'false', 'aria-controls': 'nav-menu', 'aria-haspopup': 'true' }, ICON_MENU);
    var nav = el('nav', { id: 'nav-menu', 'aria-label': 'Admin' });
    header.appendChild(sideToggle);
    header.appendChild(navToggle);
    header.appendChild(nav);
    sidebar.appendChild(header);

    var seen = {};
    function addLink(label, path, parent) {
      if (seen[path]) return;
      seen[path] = 1;
      var a = el('a', { href: path, class: 'nav-item' }, esc(label));
      if (isActive(path, opts.active)) { a.classList.add('active'); a.setAttribute('aria-current', 'page'); }
      (parent || nav).appendChild(a);
    }
    NAV.forEach(function (n) { addLink(n[0], n[1]); });

    function setMenu(open) {
      nav.classList.toggle('open', open);
      navToggle.setAttribute('aria-expanded', String(open));
    }
    function setSide(open) {
      sidebar.classList.toggle('side-open', open);
      sideToggle.setAttribute('aria-expanded', String(open));
    }
    navToggle.addEventListener('click', function (e) { e.stopPropagation(); setSide(false); setMenu(!nav.classList.contains('open')); });
    sideToggle.addEventListener('click', function (e) { e.stopPropagation(); setMenu(false); setSide(!sidebar.classList.contains('side-open')); });
    document.addEventListener('click', function (e) {
      if (!nav.contains(e.target) && e.target !== navToggle) setMenu(false);
    });
    document.addEventListener('keydown', function (e) {
      if (e.key !== 'Escape') return;
      if (nav.classList.contains('open')) { setMenu(false); navToggle.focus(); }
      else if (sidebar.classList.contains('side-open')) { setSide(false); sideToggle.focus(); }
    });

    var sideBody = el('div', { id: 'sidebar-body' });
    sidebar.appendChild(sideBody);
    // On the phone top bar, picking a list item or pressing a sidebar button reveals the editor.
    sideBody.addEventListener('click', function (e) {
      if (sidebar.classList.contains('side-open') && e.target.closest && e.target.closest('.side-item, .side-btn')) setSide(false);
    });
    var foot = el('div', { id: 'sidebar-foot' });
    sidebar.appendChild(foot);

    // Main
    var main = el('main', { id: 'main' });
    var page = el('div', { class: 'as-page as-' + (opts.width || 'wide'), id: 'admin-content' });
    var head = el('div', { class: 'as-page-head' });
    head.appendChild(el('h1', {}, esc(opts.title || '')));
    var actions = el('div', { class: 'as-actions', id: 'page-actions' });
    head.appendChild(actions);
    page.appendChild(head);
    if (opts.subtitle) page.appendChild(el('p', { class: 'as-subtitle' }, esc(opts.subtitle)));
    content.forEach(function (n) { page.appendChild(n); });
    main.appendChild(page);

    var toastEl = document.getElementById('toast');
    if (!toastEl) { toastEl = el('div', { id: 'toast', role: 'status', 'aria-live': 'polite' }); }
    body.insertBefore(sidebar, body.firstChild);
    body.insertBefore(main, sidebar.nextSibling);
    body.appendChild(toastEl);

    if (typeof opts.sidebar === 'function') {
      opts.sidebar(sideBody);
      if (sideBody.childNodes.length) sidebar.classList.add('has-side');
    }

    // Module pages registered through AdminNavExtension beans.
    fetch('/api/admin/nav-extensions', { credentials: 'include' })
      .then(function (r) { return r.ok ? r.json() : []; })
      .then(function (items) {
        var added = false;
        (items || []).forEach(function (item) {
          if (seen[item.path]) return;
          if (!added) { nav.appendChild(el('div', { class: 'nav-sep', role: 'separator' })); added = true; }
          addLink(item.label, item.path);
        });
      })
      .catch(function () {});

    // Environment badge
    fetch('/api/admin/env', { credentials: 'include' })
      .then(function (r) { return r.ok ? r.json() : null; })
      .then(function (d) {
        if (!d || !d.env) return;
        var col = { PRODUCTION: '#ef4444', QA: '#f59e0b', DEV: '#9ca3af' }[d.env] || '#9ca3af';
        foot.innerHTML = '<span id="env-badge" style="color:' + col + '"><i></i>' + esc(d.env) + '</span>';
      })
      .catch(function () {});

    return { sidebar: sideBody, main: page, actions: actions, toast: toast, closeSide: function () { setSide(false); } };
  }

  window.mountAdminShell = mountAdminShell;
  window.adminToast = toast;
})();
