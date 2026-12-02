"""Creates the page for a client whose package leaves a direction locked to buy it:
/live/upgrade (an "Unlock all directions" product, then payment, then back to the dashboard).

The product option carries the grant key `package.medium`, so a successful payment is recorded as
a grant and the server then treats all three directions as owned (see DirectionEntitlements).
The price is a business decision: it defaults to the Professional minus the Essential package
(Professional $449 - Essential $229 = $220; keep it equal to that difference). Change it in the products admin at any time, or pass UPGRADE_PRICE_CENTS.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-upgrade-flow.py https://www.genesisbrands.ai [--live] [--publish]

The upgrade page uses the productOptions compare layout with the client's current plan
(`currentGrantKey` package.basic), so the page shows "Upgrade" and, for a client who already owns
package.medium, "Your current plan".

Dry run by default: it prints what it would do. Pass --live to write and --publish to also make a
newly created flow live.
Idempotent: reuses the product by name; if the flow already exists it only adds the compare-layout
config keys to the page's productOptions widget.
"""
import base64
import json
import os
import sys
import urllib.request

BASE = sys.argv[1].rstrip('/')
FLAGS = sys.argv[2:]
AUTH = 'Basic ' + base64.b64encode(f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()).decode()
KEY = os.environ['GENESIS_API_KEY']
SLUG = 'upgrade'
PRODUCT_NAME = 'Unlock all directions'
PRICE_CENTS = int(os.environ.get('UPGRADE_PRICE_CENTS', '22000'))


DRY = '--live' not in FLAGS
COMPARE = {'layout': 'compare', 'recommendedKey': 'package.medium', 'currentGrantKey': 'package.basic'}


def call(method, path, body=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={'Authorization': AUTH, 'X-Api-Key': KEY, 'Content-Type': 'application/json'})
    with urllib.request.urlopen(req) as r:
        raw = r.read()
        return json.loads(raw) if raw else None


flows = call('GET', '/api/admin/page-flows')
existing = next((f for f in flows if f['slug'] == SLUG), None)
if existing:
    detail = call('GET', f'/api/admin/page-flows/{existing["id"]}')
    w = next((w for w in detail.get('widgets', []) if w['widgetType'] == 'productOptions'), None)
    if w is None:
        print(f'The "{SLUG}" flow has no productOptions widget; fix it in the admin.')
        sys.exit(1)
    cfg = json.loads(w.get('configJson') or '{}')
    missing = {k: v for k, v in COMPARE.items() if k not in cfg}
    if not missing:
        print(f'The "{SLUG}" flow already uses the compare layout, nothing to do.')
    elif DRY:
        print(f'DRY RUN: would add {missing} to the productOptions widget. Pass --live to apply.')
    else:
        cfg.update(missing)
        call('PUT', f'/api/admin/pages/{w["pageId"]}/widgets/{w["id"]}', {
            'slotKey': w['slotKey'], 'orderInSlot': w.get('orderInSlot', 0),
            'label': w.get('label'), 'configJson': json.dumps(cfg)})
        print(f'Updated the productOptions widget with {missing}')
    sys.exit(0)

if DRY:
    print(f'DRY RUN: would create the "{PRODUCT_NAME}" product if missing and the /live/{SLUG} flow '
          f'with a compare-layout productOptions widget. Pass --live to apply.')
    sys.exit(0)

product = next((p for p in call('GET', '/api/products') if p['name'] == PRODUCT_NAME), None)
if product is None:
    product = call('POST', '/api/products', {
        'name': PRODUCT_NAME,
        'description': 'Your other two brand directions, complete with brand books and logo files.',
        'type': 'ONE_TIME', 'active': True})
    call('POST', f'/api/products/{product["id"]}/options', {
        'name': 'All three directions',
        'description': 'Keep the direction you chose and unlock the other two.',
        'priceCents': PRICE_CENTS, 'currency': 'usd', 'billingInterval': None,
        'featuresJson': json.dumps(['All three brand directions',
                                    'A brand book and logo files for each',
                                    'Switch your chosen direction any time']),
        'active': True, 'grantKey': 'package.medium'})

flow = call('POST', '/api/admin/page-flows', {'name': 'Unlock directions', 'slug': SLUG})
fid = flow['id']


def page(name, end=False):
    p = call('POST', f'/api/admin/page-flows/{fid}/pages', {'name': name})
    call('PUT', f'/api/admin/pages/{p["id"]}',
         {'name': name, 'requiresAuth': True, 'errorPage': False, 'endPage': end, 'bordered': True})
    return p


def widget(p, slot, wtype, label, config):
    call('POST', f'/api/admin/pages/{p["id"]}/widgets',
         {'slotKey': slot, 'widgetType': wtype, 'label': label, 'configJson': json.dumps(config)})


choose = page('Unlock')
widget(choose, 'main', 'productOptions', 'Unlock options',
       {'productId': product['id'], 'heading': 'Unlock your other directions', 'required': 'true', **COMPARE})
widget(choose, 'main', 'button', 'Continue', {'label': 'Continue to payment', 'action': 'next', 'align': 'right'})

pay = page('Payment', end=True)
widget(pay, 'main', 'payment', 'Payment', {'heading': '', 'buttonLabel': 'Pay now'})

call('PUT', f'/api/admin/pages/{choose["id"]}/transitions',
     {'outcomeKey': 'next', 'targetKind': 'PAGE', 'targetPageId': pay['id']})
dash = next(f for f in flows if f['slug'] == 'dashboard')
call('PUT', f'/api/admin/page-flows/{fid}/start', {'startPageId': choose['id']})
call('PUT', f'/api/admin/page-flows/{fid}/end',
     {'endAction': 'REDIRECT_FLOW', 'endPageId': None, 'endTargetFlowId': dash['id']})
if '--publish' in FLAGS:
    call('PUT', f'/api/admin/page-flows/{fid}/live')
print(f'Created {BASE}/live/{SLUG} ({fid}){" live" if "--publish" in FLAGS else " (not live yet)"}')
