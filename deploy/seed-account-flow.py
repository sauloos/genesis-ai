"""Seeds the /live/account PageFlow — a single-page settings hub for signed-in clients.

The page hosts the accountSettings widget (Profile / Security / Subscription / Support tabs);
its 'next' outcome ends the flow, which redirects back to /live/dashboard.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-account-flow.py https://www.genesisbrands.ai [--live]

Idempotent: if /live/account exists it only adds a missing accountSettings widget (first in the
main slot) and finishes the flow (start page, end redirect, live) when that was never done.
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
from _flow_seed_common import Admin  # noqa: E402

LIVE = '--live' in sys.argv[2:]
SLUG = 'account'
admin = Admin(sys.argv[1])
call = admin.call

flows = admin.flows()
existing = [f for f in flows if f['slug'] == SLUG]

if existing:
    fid = existing[0]['id']
    d = admin.detail(fid)
    pages = d.get('pages', [])
    if not pages:
        print('The account flow has no pages, fix it in the admin.')
        sys.exit(1)
    start = d['flow'].get('startPageId')
    page = next((p for p in pages if p['id'] == start), pages[0])
    if not any(w['widgetType'] == 'accountSettings' for w in d.get('widgets', [])):
        if LIVE:
            call('POST', f'/api/admin/pages/{page["id"]}/widgets', {
                'slotKey': 'main', 'widgetType': 'accountSettings', 'label': 'Account settings',
                'orderInSlot': 0, 'configJson': json.dumps({})})
        print(('  ' if LIVE else '  DRY RUN: would ') + 'add accountSettings to /live/account')
    admin.finish(fid, page['id'], flows, LIVE)
    print('Done.' if LIVE else 'Dry run complete. Pass --live to apply.')
    sys.exit(0)

if not LIVE:
    print('DRY RUN: would create /live/account with an accountSettings widget. Pass --live to apply.')
    sys.exit(0)

flow = call('POST', '/api/admin/page-flows', {'name': 'Account', 'slug': SLUG})
page = call('POST', f'/api/admin/page-flows/{flow["id"]}/pages', {'name': 'Account'})
call('PUT', f'/api/admin/pages/{page["id"]}',
     {'name': 'Account', 'requiresAuth': True, 'errorPage': False, 'endPage': False, 'bordered': True})
call('POST', f'/api/admin/pages/{page["id"]}/widgets', {
    'slotKey': 'main', 'widgetType': 'accountSettings', 'label': 'Account settings',
    'configJson': json.dumps({})})
admin.finish(flow['id'], page['id'], flows, True)
print(f'Created /live/account (flow id: {flow["id"]})')
