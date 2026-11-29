"""Places the accountMenu widget on existing client-facing flows.

Targets:
  - /live/dashboard  — added as the last widget in the 'main' slot (after the brand-results,
                       dashboardAgents, dashboardAssets, agentInbox, etc. that are already there)
  - /live/get-started — added as the last widget in the 'main' slot if that flow exists

Idempotent: checks whether accountMenu is already present on each page before adding it.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... \\
    python3 deploy/seed-account-menu-placement.py --base https://www.genesisbrands.ai [--live]

  --live   Actually apply the changes. Without it, the script prints what it would do and exits.
"""
import base64
import json
import os
import sys
import urllib.error
import urllib.request

FLAGS = {a for a in sys.argv[1:] if a.startswith('--') and '=' not in a}

# Support --base=URL, --base URL, or a bare positional URL
base_arg = None
argv = sys.argv[1:]
i = 0
while i < len(argv):
    if argv[i].startswith('--base='):
        base_arg = argv[i].split('=', 1)[1]
    elif argv[i] == '--base' and i + 1 < len(argv):
        base_arg = argv[i + 1]
        i += 1
    elif not argv[i].startswith('--') and base_arg is None:
        base_arg = argv[i]
    i += 1

if not base_arg:
    print(__doc__)
    sys.exit(2)

BASE = base_arg.rstrip('/')
AUTH = 'Basic ' + base64.b64encode(
    f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()
).decode()
KEY = os.environ['GENESIS_API_KEY']
LIVE = '--live' in FLAGS


def call(method, path, body=None):
    req = urllib.request.Request(
        BASE + path, method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={'Authorization': AUTH, 'X-Api-Key': KEY, 'Content-Type': 'application/json'})
    try:
        with urllib.request.urlopen(req) as r:
            raw = r.read()
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        body_text = e.read().decode('utf-8', errors='replace')
        raise SystemExit(f'HTTP {e.code} {e.reason} on {method} {path}: {body_text}')


flows = call('GET', '/api/admin/page-flows')
flow_by_slug = {f['slug']: f for f in flows}

# Slugs to target, in order.
# Note: the Brand Journey flow's slug may be stored with a leading slash ("/get-started").
TARGETS = ['dashboard', 'get-started', '/get-started']

any_change = False

for slug in TARGETS:
    flow = flow_by_slug.get(slug)
    if flow is None:
        print(f'  Flow "{slug}" not found — skipped.')
        continue

    page_id = flow.get('startPageId')
    if not page_id:
        print(f'  Flow "{slug}" has no startPageId — skipped.')
        continue

    widgets = call('GET', f'/api/admin/pages/{page_id}/widgets')
    existing_types = {w['widgetType'] for w in widgets}

    # Friendly display path: a slug with a leading slash is already the full path
    display_path = slug if slug.startswith('/') else f'/live/{slug}'

    if 'accountMenu' in existing_types:
        print(f'  {display_path}: accountMenu already present — skipped.')
        continue

    # Place accountMenu after the highest existing orderInSlot in 'main'
    main_orders = [w.get('orderInSlot', 0) for w in widgets if w.get('slotKey') == 'main']
    next_order = (max(main_orders) + 1) if main_orders else 1

    if not LIVE:
        print(f'  DRY RUN: would add accountMenu to {display_path} (main, order {next_order})')
        any_change = True
        continue

    call('POST', f'/api/admin/pages/{page_id}/widgets', {
        'slotKey': 'main',
        'orderInSlot': next_order,
        'widgetType': 'accountMenu',
        'label': 'Account menu',
        'configJson': json.dumps({})
    })
    print(f'  Added accountMenu to {display_path} (main, order {next_order})')
    any_change = True

if not any_change and LIVE:
    print('All target flows already have accountMenu — nothing to do.')
elif not LIVE:
    print('\nDry run complete. Pass --live to apply.')
