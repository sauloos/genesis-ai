"""Splits an existing client journey's Package page into Package and Plan pages (packages/plans revamp,
2026-12-01). New flows get both pages from deploy/seed-journey-flow.py; this changes one that is
already live, in place:

  - Package keeps the Brand Package compare table (adds `compareAgainst: owned`), loses the support
    plans widget, and its button becomes "Continue".
  - A new Plan page holds the support plans as a compare table against the plan the package includes
    for its first days, with the timeline and a "No plan" column, then "Continue to payment".
  - Package -> Plan -> (whatever Package led to before, normally Payment).

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/split-journey-plan-page.py https://www.genesisbrands.ai \\
      [--slug journey] [--live] [--support-product-name "Subscription"]

Dry run by default. Stops without changes if the flow already has a Plan page.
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
SLUG = opt('--slug', 'journey')
SUPPORT_NAME = opt('--support-product-name', 'Subscription')
admin = Admin(argv[0])
call = admin.call


def say(msg):
    print(('' if LIVE else 'DRY RUN: would ') + msg)


flow = next((f for f in admin.flows() if f['slug'] == SLUG), None)
if flow is None:
    sys.exit(f'No flow with slug "{SLUG}".')
fid = flow['id']
detail = admin.detail(fid)
pages = {p['name']: p for p in detail['pages']}
if 'Plan' in pages:
    print('The flow already has a Plan page, nothing to do.')
    sys.exit(0)
package_page = pages.get('Package')
if package_page is None:
    sys.exit('The flow has no page named "Package".')
support = next((p for p in call('GET', '/api/products')
                if p['name'] == SUPPORT_NAME and p.get('active') and p.get('type') == 'RECURRING'), None)
if support is None:
    sys.exit(f'No active recurring product named "{SUPPORT_NAME}". Pass --support-product-name.')

on_package = sorted((w for w in detail['widgets'] if w['pageId'] == package_page['id']),
                    key=lambda w: (w['slotKey'], w.get('orderInSlot', 0)))


def cfg_of(w):
    try:
        return json.loads(w.get('configJson') or '{}')
    except ValueError:
        return {}


package_w = next((w for w in on_package if w['widgetType'] == 'productOptions'
                  and cfg_of(w).get('productId') != support['id']), None)
support_w = next((w for w in on_package if w['widgetType'] == 'productOptions'
                  and cfg_of(w).get('productId') == support['id']), None)
button_w = next((w for w in on_package if w['widgetType'] == 'button'), None)
next_t = next((t for t in detail['transitions']
               if t['sourcePageId'] == package_page['id'] and t['outcomeKey'] == 'next'), None)
if next_t is None or next_t.get('targetKind') != 'PAGE':
    sys.exit('The Package page has no "next" transition to a page; fix it in the admin first.')
after = next(p for p in detail['pages'] if p['id'] == next_t['targetPageId'])

PLAN_CFG = {'productId': support['id'], 'heading': 'Add ongoing support', 'layout': 'compare',
            'compareAgainst': 'honeymoon', 'timeline': 'true', 'noneLabel': 'No plan',
            'noneDescription': 'Just the package', 'recommendedKey': 'plan.growth'}
HEADER = {'contentMode': 'header', 'heading': 'Keep your brand growing', 'body': '', 'label': 'Brand Journey',
          'html': '', 'imageUrl': '', 'imageAlt': '', 'htmlFileUrl': '', 'widthMode': 'auto', 'width': '',
          'heightMode': 'auto', 'height': ''}

if package_w and cfg_of(package_w).get('compareAgainst') != 'owned':
    say(f'set compareAgainst=owned on the Package page\'s "{package_w.get("label")}" widget')
if support_w:
    say(f'remove the support plans widget "{support_w.get("label")}" from the Package page')
if button_w:
    say(f'relabel the Package page button "{cfg_of(button_w).get("label")}" as "Continue"')
say(f'add a Plan page (heading, support plans compare {json.dumps(PLAN_CFG)}, "Continue to payment")')
say(f'wire Package -> Plan -> {after["name"]}')
if not LIVE:
    print('Dry run complete. Pass --live to apply.')
    sys.exit(0)


def put_widget(w, cfg):
    call('PUT', f'/api/admin/pages/{w["pageId"]}/widgets/{w["id"]}',
         {'slotKey': w['slotKey'], 'orderInSlot': w.get('orderInSlot', 0), 'label': w.get('label'),
          'configJson': json.dumps(cfg)})


plan = call('POST', f'/api/admin/page-flows/{fid}/pages', {'name': 'Plan'})
call('PUT', f'/api/admin/pages/{plan["id"]}',
     {'name': 'Plan', 'requiresAuth': True, 'errorPage': False, 'endPage': False,
      'bordered': package_page.get('bordered', True)})
if package_page.get('layoutKey') and package_page['layoutKey'] != 'SINGLE_COLUMN':
    call('PUT', f'/api/admin/pages/{plan["id"]}/layout', {'layoutKey': package_page['layoutKey']})
# Sit it on the canvas between Package and the page after it.
call('PUT', f'/api/admin/pages/{plan["id"]}/position',
     {'x': (package_page.get('canvasX', 0) + after.get('canvasX', 0)) / 2,
      'y': (package_page.get('canvasY', 0) + after.get('canvasY', 0)) / 2 + 120})
for wtype, label, cfg in [('content', 'Heading', HEADER), ('productOptions', 'Support plans', PLAN_CFG),
                          ('button', 'Continue', {'label': 'Continue to payment', 'action': 'next',
                                                  'align': 'right'})]:
    call('POST', f'/api/admin/pages/{plan["id"]}/widgets',
         {'slotKey': 'main', 'widgetType': wtype, 'label': label, 'configJson': json.dumps(cfg)})
call('PUT', f'/api/admin/pages/{plan["id"]}/transitions',
     {'outcomeKey': 'next', 'targetKind': 'PAGE', 'targetPageId': after['id']})
call('PUT', f'/api/admin/pages/{package_page["id"]}/transitions',
     {'outcomeKey': 'next', 'targetKind': 'PAGE', 'targetPageId': plan['id']})

if package_w and cfg_of(package_w).get('compareAgainst') != 'owned':
    put_widget(package_w, {**cfg_of(package_w), 'compareAgainst': 'owned'})
if button_w:
    put_widget(button_w, {**cfg_of(button_w), 'label': 'Continue'})
if support_w:
    call('DELETE', f'/api/admin/pages/{package_page["id"]}/widgets/{support_w["id"]}')
print(f'Split {admin.base}/live/{SLUG}: Package -> Plan ({plan["id"]}) -> {after["name"]}')
