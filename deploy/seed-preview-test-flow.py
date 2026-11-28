"""Creates a one-page test flow, /live/preview-test, holding only the documentPreview widget, so the
document previews can be tried without going through the brand journey.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-preview-test-flow.py https://www.genesisbrands.ai

The page requires a signed-in client (previews are per client), so sign in first with an account
that owns a finished engagement. Idempotent: does nothing if the flow already exists. Remove it
afterwards by deleting the flow in the page-flows admin.
"""
import base64
import json
import os
import sys
import urllib.request

BASE = sys.argv[1].rstrip('/')
AUTH = 'Basic ' + base64.b64encode(f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()).decode()
KEY = os.environ['GENESIS_API_KEY']
SLUG = 'preview-test'


def call(method, path, body=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={'Authorization': AUTH, 'X-Api-Key': KEY, 'Content-Type': 'application/json'})
    with urllib.request.urlopen(req) as r:
        raw = r.read()
        return json.loads(raw) if raw else None


if any(f['slug'] == SLUG for f in call('GET', '/api/admin/page-flows')):
    print(f'A "{SLUG}" flow already exists — nothing to do.')
    sys.exit(0)

flow = call('POST', '/api/admin/page-flows', {'name': 'Preview test', 'slug': SLUG})
page = call('POST', f'/api/admin/page-flows/{flow["id"]}/pages', {'name': 'Preview test'})
call('PUT', f'/api/admin/pages/{page["id"]}',
     {'name': 'Preview test', 'requiresAuth': True, 'errorPage': False, 'endPage': False, 'bordered': True})
call('POST', f'/api/admin/pages/{page["id"]}/widgets',
     {'slotKey': 'main', 'widgetType': 'documentPreview', 'label': 'documentPreview',
      'configJson': json.dumps({'heading': 'Preview test', 'intro': 'Every document you can preview, opened in the viewer.'})})
call('PUT', f'/api/admin/page-flows/{flow["id"]}/start', {'startPageId': page['id']})
call('PUT', f'/api/admin/page-flows/{flow["id"]}/live')
print(f'Created {BASE}/live/{SLUG} ({flow["id"]})')
