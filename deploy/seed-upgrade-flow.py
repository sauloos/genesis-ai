"""Sets up /live/upgrade: the client's packages and plans side by side, each priced at the difference
from what they already own, then payment, then back to the dashboard.

  - Packages: the Brand Package compared against the one the client owns ("You have this"); a higher
    package costs its list price less what they paid. Premium shows once its option is active.
  - Plans: the support plans compared against the plan the package includes for its first days (or
    the one they have), with the first-days timeline.
  - Neither is required: a client may upgrade only the package or only the plan.

The old "Unlock all directions" product is retired: an upgrade is always the difference to the next
package (founder decision 2026-12-01). Pass --retire-unlock to deactivate it (never deleted).

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-upgrade-flow.py https://www.genesisbrands.ai \\
      [--live] [--publish] [--retire-unlock] [--product-name "Brand Package"] [--support-product-name "Subscription"]

Dry run by default: it prints what it would do. Pass --live to write.
Idempotent: if the flow exists it rewrites its upgrade page's productOptions widgets in place (same
page, same transitions); otherwise it creates the flow (not live unless --publish).
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
from _flow_seed_common import Admin  # noqa: E402

argv = sys.argv[1:]
if not argv or argv[0].startswith('--'):
    print(__doc__)
    sys.exit(2)


def opt(name, default):
    return argv[argv.index(name) + 1] if name in argv and argv.index(name) + 1 < len(argv) else default


LIVE = '--live' in argv
SLUG = 'upgrade'
PRODUCT_NAME = opt('--product-name', 'Brand Package')
SUPPORT_NAME = opt('--support-product-name', 'Subscription')
UNLOCK_NAME = 'Unlock all directions'

admin = Admin(argv[0])
call = admin.call


def say(msg):
    print(('' if LIVE else 'DRY RUN: would ') + msg)


def product_named(name, recurring=None):
    for p in call('GET', '/api/products'):
        if p['name'] != name or not p.get('active'):
            continue
        if recurring is not None and (p.get('type') == 'RECURRING') != recurring:
            continue
        return p
    return None


package = product_named(PRODUCT_NAME, recurring=False)
if package is None:
    sys.exit(f'No active one-time product named "{PRODUCT_NAME}". Pass --product-name.')
support = product_named(SUPPORT_NAME, recurring=True)
if support is None:
    print(f'WARNING: no active recurring product named "{SUPPORT_NAME}"; the page will offer packages only.')

WIDGETS = [('Packages', {'productId': package['id'], 'heading': 'Your package', 'layout': 'compare',
                         'compareAgainst': 'owned', 'recommendedKey': 'package.medium', 'showSummary': 'true'})]
if support:
    WIDGETS.append(('Support plans', {'productId': support['id'], 'heading': 'Your plan', 'layout': 'compare',
                                      'compareAgainst': 'honeymoon', 'timeline': 'true',
                                      'recommendedKey': 'plan.growth'}))

flows = admin.flows()
existing = next((f for f in flows if f['slug'] == SLUG), None)
if existing:
    detail = call('GET', f'/api/admin/page-flows/{existing["id"]}')
    current = sorted((w for w in detail.get('widgets', []) if w['widgetType'] == 'productOptions'),
                     key=lambda w: w.get('orderInSlot', 0))
    if not current:
        sys.exit(f'The "{SLUG}" flow has no productOptions widget; fix it in the admin.')
    page_id, slot = current[0]['pageId'], current[0]['slotKey']
    for i, (label, cfg) in enumerate(WIDGETS):
        if i < len(current):
            w = current[i]
            say(f'rewrite widget "{w.get("label")}" as "{label}" {json.dumps(cfg)}')
            if LIVE:
                call('PUT', f'/api/admin/pages/{w["pageId"]}/widgets/{w["id"]}',
                     {'slotKey': w['slotKey'], 'orderInSlot': w.get('orderInSlot', 0), 'label': label,
                      'configJson': json.dumps(cfg)})
        else:
            say(f'add widget "{label}" after the packages {json.dumps(cfg)}')
            if LIVE:
                added = call('POST', f'/api/admin/pages/{page_id}/widgets',
                             {'slotKey': slot, 'widgetType': 'productOptions', 'label': label,
                              'configJson': json.dumps(cfg)})
                # New widgets go to the end of the slot: move this one up to just after the
                # packages, ahead of the Continue button, and renumber the slot.
                same_slot = sorted((w for w in call('GET', f'/api/admin/page-flows/{existing["id"]}')
                                    .get('widgets', []) if w['pageId'] == page_id and w['slotKey'] == slot
                                    and w['id'] != added['id']), key=lambda w: w.get('orderInSlot', 0))
                at = max(j for j, w in enumerate(same_slot) if w['widgetType'] == 'productOptions') + 1
                same_slot.insert(at, added)
                for n, w in enumerate(same_slot):
                    if w.get('orderInSlot') != n:
                        call('PUT', f'/api/admin/pages/{page_id}/widgets/{w["id"]}',
                             {'slotKey': slot, 'orderInSlot': n, 'label': w.get('label'),
                              'configJson': w.get('configJson')})
    if len(current) > len(WIDGETS):
        print(f'NOTE: {len(current) - len(WIDGETS)} extra productOptions widget(s) left as they are.')
else:
    say(f'create /live/{SLUG} (upgrade page with {", ".join(l for l, _ in WIDGETS)}, then payment, '
        f'then the dashboard){" and publish it" if "--publish" in argv else ""}')
    if LIVE:
        flow = call('POST', '/api/admin/page-flows', {'name': 'Upgrade', 'slug': SLUG})
        fid = flow['id']

        def page(name, end=False):
            p = call('POST', f'/api/admin/page-flows/{fid}/pages', {'name': name})
            call('PUT', f'/api/admin/pages/{p["id"]}',
                 {'name': name, 'requiresAuth': True, 'errorPage': False, 'endPage': end, 'bordered': True})
            return p

        def widget(p, wtype, label, config):
            call('POST', f'/api/admin/pages/{p["id"]}/widgets',
                 {'slotKey': 'main', 'widgetType': wtype, 'label': label, 'configJson': json.dumps(config)})

        choose = page('Upgrade')
        for label, cfg in WIDGETS:
            widget(choose, 'productOptions', label, cfg)
        widget(choose, 'button', 'Continue', {'label': 'Continue to payment', 'action': 'next', 'align': 'right'})
        pay = page('Payment', end=True)
        widget(pay, 'payment', 'Payment', {'heading': '', 'buttonLabel': 'Pay now', 'showChosen': 'true'})
        call('PUT', f'/api/admin/pages/{choose["id"]}/transitions',
             {'outcomeKey': 'next', 'targetKind': 'PAGE', 'targetPageId': pay['id']})
        dash = next(f for f in flows if f['slug'] == 'dashboard')
        call('PUT', f'/api/admin/page-flows/{fid}/start', {'startPageId': choose['id']})
        call('PUT', f'/api/admin/page-flows/{fid}/end',
             {'endAction': 'REDIRECT_FLOW', 'endPageId': None, 'endTargetFlowId': dash['id']})
        if '--publish' in argv:
            call('PUT', f'/api/admin/page-flows/{fid}/live')
        print(f'Created {admin.base}/live/{SLUG} ({fid})')

if '--retire-unlock' in argv:
    unlock = product_named(UNLOCK_NAME)
    if unlock is None:
        print(f'"{UNLOCK_NAME}" is not active, nothing to retire.')
    else:
        say(f'deactivate the "{UNLOCK_NAME}" product ({unlock["id"]}); it is kept, not deleted')
        if LIVE:
            call('PUT', f'/api/products/{unlock["id"]}',
                 {'name': unlock['name'], 'description': unlock.get('description'),
                  'type': unlock.get('type'), 'active': False})
if not LIVE:
    print('Dry run complete. Pass --live to apply.')
