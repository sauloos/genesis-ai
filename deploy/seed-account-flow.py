"""Seeds the /live/account page — a single-page flow showing the client's subscription tier
and quota usage (Consultant rounds, improvement runs, social assets).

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
    print('DRY RUN: would create /live/account with an accountStatus widget. Pass --live to apply.')
    sys.exit(0)

flow = call('POST', '/api/admin/page-flows', {'name': 'Account', 'slug': SLUG})
fid = flow['id']

page = call('POST', f'/api/admin/page-flows/{fid}/pages', {'name': 'Account'})
call('PUT', f'/api/admin/pages/{page["id"]}',
     {'name': 'Account', 'requiresAuth': True, 'errorPage': False, 'endPage': True, 'bordered': True})

call('POST', f'/api/admin/pages/{page["id"]}/widgets', {
    'slotKey': 'main', 'widgetType': 'accountStatus', 'label': 'Plan & quota',
    'configJson': json.dumps({'heading': 'Your plan', 'upgradeUrl': '/live/upgrade'})})

print(f'Created /live/account (flow id: {fid})')
