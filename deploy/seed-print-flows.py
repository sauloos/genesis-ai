"""Seeds the print-ordering pages: /live/orders (orders widget) and a shippingAddresses widget
on the existing /live/account flow.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-print-flows.py https://www.genesisbrands.ai [--live]

Dry run by default; --live writes. Idempotent: skips /live/orders if it exists, and adds
shippingAddresses to /live/account only when that flow exists and does not have one yet.
The resourceStudio widget needs no page: the dashboard mounts it in a drawer.
"""
import base64
import json
import os
import sys
import urllib.request

BASE = sys.argv[1].rstrip('/')
LIVE = '--live' in sys.argv[2:]
AUTH = 'Basic ' + base64.b64encode(f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()).decode()
KEY = os.environ['GENESIS_API_KEY']


def call(method, path, body=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={'Authorization': AUTH, 'X-Api-Key': KEY, 'Content-Type': 'application/json'})
    with urllib.request.urlopen(req) as r:
        raw = r.read()
        return json.loads(raw) if raw else None


def seed_orders(flows):
    if any(f['slug'] == 'orders' for f in flows):
        print('A "orders" flow already exists, nothing to do.')
        return
    if not LIVE:
        print('DRY RUN: would create /live/orders with an orders widget.')
        return
    flow = call('POST', '/api/admin/page-flows', {'name': 'Orders', 'slug': 'orders'})
    page = call('POST', f'/api/admin/page-flows/{flow["id"]}/pages', {'name': 'Orders'})
    call('PUT', f'/api/admin/pages/{page["id"]}',
         {'name': 'Orders', 'requiresAuth': True, 'errorPage': False, 'endPage': False, 'bordered': True})
    call('POST', f'/api/admin/pages/{page["id"]}/widgets', {
        'slotKey': 'main', 'widgetType': 'orders', 'label': 'Orders', 'configJson': json.dumps({})})
    dash = [f for f in flows if f['slug'] == 'dashboard']
    if dash:
        start = call('GET', f'/api/admin/page-flows/{dash[0]["id"]}').get('flow', {}).get('startPageId')
        if start:
            call('POST', f'/api/admin/pages/{page["id"]}/transitions', {'outcomeKey': 'next', 'targetPageId': start})
    call('PUT', f'/api/admin/page-flows/{flow["id"]}/start', {'startPageId': page['id']})
    call('PUT', f'/api/admin/page-flows/{flow["id"]}/live')
    print(f'Created /live/orders (flow id: {flow["id"]})')


def seed_addresses(flows):
    acct = [f for f in flows if f['slug'] == 'account']
    if not acct:
        print('No "account" flow yet, skipping shippingAddresses (run seed-account-flow.py first).')
        return
    detail = call('GET', f'/api/admin/page-flows/{acct[0]["id"]}')
    widgets = detail.get('widgets', [])
    if any(w.get('widgetType') == 'shippingAddresses' for w in widgets):
        print('/live/account already has a shippingAddresses widget, nothing to do.')
        return
    pages = detail.get('pages', [])
    if not pages:
        print('The account flow has no pages, skipping.')
        return
    start = detail.get('flow', {}).get('startPageId')
    page = next((p for p in pages if p['id'] == start), pages[0])
    if not LIVE:
        print('DRY RUN: would add a shippingAddresses widget to /live/account.')
        return
    call('POST', f'/api/admin/pages/{page["id"]}/widgets', {
        'slotKey': 'main', 'widgetType': 'shippingAddresses', 'label': 'Shipping addresses',
        'configJson': json.dumps({})})
    print('Added shippingAddresses to /live/account')


all_flows = call('GET', '/api/admin/page-flows')
seed_orders(all_flows)
seed_addresses(all_flows)
