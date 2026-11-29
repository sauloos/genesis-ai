"""Seeds the /live/account PageFlow — a single-page settings hub for signed-in clients.

The page hosts the accountSettings widget (Profile / Security / Subscription / Support tabs)
and returns to /live/dashboard via a 'next' outcome on completion.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-account-flow.py https://www.genesisbrands.ai [--live]

Idempotent: does nothing if /live/account already exists.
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
SLUG = 'account'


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
    print('DRY RUN: would create /live/account with an accountSettings widget. Pass --live to apply.')
    sys.exit(0)

flow = call('POST', '/api/admin/page-flows', {'name': 'Account', 'slug': SLUG})
fid = flow['id']

page = call('POST', f'/api/admin/page-flows/{fid}/pages', {'name': 'Account'})
call('PUT', f'/api/admin/pages/{page["id"]}',
     {'name': 'Account', 'requiresAuth': True, 'errorPage': False, 'endPage': False, 'bordered': True})

call('POST', f'/api/admin/pages/{page["id"]}/widgets', {
    'slotKey': 'main', 'widgetType': 'accountSettings', 'label': 'Account settings',
    'configJson': json.dumps({})})

# Dashboard page — the destination for the 'next' outcome (must already exist)
dashboard_flows = [f for f in flows if f['slug'] == 'dashboard']
if dashboard_flows:
    dashboard_flow = call('GET', f'/api/admin/page-flows/{dashboard_flows[0]["id"]}')
    start_page_id = dashboard_flow.get('startPageId')
    if start_page_id:
        call('POST', f'/api/admin/pages/{page["id"]}/transitions', {
            'outcomeKey': 'next', 'targetPageId': start_page_id})

call('PUT', f'/api/admin/page-flows/{fid}/start', {'startPageId': page['id']})
call('PUT', f'/api/admin/page-flows/{fid}/live')

print(f'Created /live/account (flow id: {fid})')
