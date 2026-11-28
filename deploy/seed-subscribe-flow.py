"""Seeds the /live/subscribe flow — a plan chooser + payment page for recurring subscriptions.

Creates one "Subscriptions" product (if it doesn't exist) with three options:
  - Starter  $59/month  grantKey=plan.starter
  - Growth   $109/month grantKey=plan.growth
  - Pro      $199/month grantKey=plan.pro

Then creates a two-page flow:
  1. Choose plan   — productOptions widget pointing at the Subscriptions product
  2. Payment       — payment widget (end page) → REDIRECT_FLOW to /live/dashboard

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... \\
      python3 deploy/seed-subscribe-flow.py https://www.genesisbrands.ai [--live]

Idempotent: reuses the product by name; does nothing if /live/subscribe already exists.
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
SLUG = 'subscribe'
PRODUCT_NAME = 'Subscriptions'

PLANS = [
    {
        'name': 'Starter',
        'description': '25 Consultant rounds per week, 3 improvement runs and 5 social assets per month.',
        'priceCents': 5900,
        'grantKey': 'plan.starter',
        'features': ['25 Consultant rounds / week', '3 improvement runs / month', '5 social assets / month'],
    },
    {
        'name': 'Growth',
        'description': '60 Consultant rounds per week, 10 improvement runs and 15 social assets per month.',
        'priceCents': 10900,
        'grantKey': 'plan.growth',
        'features': ['60 Consultant rounds / week', '10 improvement runs / month', '15 social assets / month'],
    },
    {
        'name': 'Professional',
        'description': '150 Consultant rounds per week, 30 improvement runs and 40 social assets per month.',
        'priceCents': 19900,
        'grantKey': 'plan.pro',
        'features': ['150 Consultant rounds / week', '30 improvement runs / month', '40 social assets / month'],
    },
]


def call(method, path, body=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={'Authorization': AUTH, 'X-Api-Key': KEY, 'Content-Type': 'application/json'})
    with urllib.request.urlopen(req) as r:
        raw = r.read()
        return json.loads(raw) if raw else None


flows = call('GET', '/api/admin/page-flows')
if any(f['slug'] == SLUG for f in flows):
    print(f'A "{SLUG}" flow already exists — nothing to do.')
    sys.exit(0)

if '--live' not in FLAGS:
    print('DRY RUN: would create Subscriptions product + /live/subscribe flow. Pass --live to apply.')
    sys.exit(0)

# Create or reuse the Subscriptions product
product = next((p for p in call('GET', '/api/products') if p['name'] == PRODUCT_NAME), None)
if product is None:
    product = call('POST', '/api/products', {
        'name': PRODUCT_NAME,
        'description': 'Monthly subscription giving Consultant rounds, improvement runs and social assets.',
        'type': 'RECURRING', 'active': True})
    print(f'Created product "{PRODUCT_NAME}" (id: {product["id"]})')
else:
    print(f'Reusing product "{PRODUCT_NAME}" (id: {product["id"]})')

product_detail = call('GET', f'/api/products/{product["id"]}')
existing_opts = product_detail.get('options', []) if product_detail else []

for plan in PLANS:
    if any(o['name'] == plan['name'] for o in existing_opts):
        print(f'  option "{plan["name"]}" already exists — skipping')
        continue
    call('POST', f'/api/products/{product["id"]}/options', {
        'name': plan['name'],
        'description': plan['description'],
        'priceCents': plan['priceCents'], 'currency': 'usd', 'billingInterval': 'month',
        'featuresJson': json.dumps(plan['features']),
        'active': True, 'grantKey': plan['grantKey']})
    print(f'  created option "{plan["name"]}" at ${plan["priceCents"] / 100:.2f}/mo')

# Create the flow
flow = call('POST', '/api/admin/page-flows', {'name': 'Subscribe', 'slug': SLUG})
fid = flow['id']


def page(name, end=False):
    p = call('POST', f'/api/admin/page-flows/{fid}/pages', {'name': name})
    call('PUT', f'/api/admin/pages/{p["id"]}',
         {'name': name, 'requiresAuth': True, 'errorPage': False, 'endPage': end, 'bordered': True})
    return p


choose = page('Choose your plan')
call('POST', f'/api/admin/pages/{choose["id"]}/widgets', {
    'slotKey': 'main', 'widgetType': 'productOptions', 'label': 'Plan chooser',
    'configJson': json.dumps({
        'productId': product['id'],
        'heading': 'Choose a subscription plan',
        'required': 'true'})})
call('POST', f'/api/admin/pages/{choose["id"]}/widgets', {
    'slotKey': 'main', 'widgetType': 'button', 'label': 'Continue',
    'configJson': json.dumps({'label': 'Continue to payment', 'action': 'next', 'align': 'right'})})

pay = page('Payment', end=True)
call('POST', f'/api/admin/pages/{pay["id"]}/widgets', {
    'slotKey': 'main', 'widgetType': 'payment', 'label': 'Payment',
    'configJson': json.dumps({'heading': '', 'buttonLabel': 'Subscribe'})})

print(f'\nCreated /live/subscribe (flow id: {fid})')
print('After completing payment, clients will be redirected to /live/dashboard.')
print('Remember to set the payment widget\'s success redirect in the flow settings.')
