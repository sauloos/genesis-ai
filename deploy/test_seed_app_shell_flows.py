"""Checks deploy/seed-app-shell-flows.py without any network: the plan builds, every widget type
has a WidgetDescriptor in the repo and every config key is declared by its descriptor, and a dry run
against a local fake admin API writes nothing. Usage: python3 deploy/test_seed_app_shell_flows.py"""
import importlib.util
import json
import os
import subprocess
import sys
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
PENDING = {'nextSteps'}  # built in parallel (wave 2), descriptor not on every branch yet

spec = importlib.util.spec_from_file_location('seed', os.path.join(HERE, 'seed-app-shell-flows.py'))
seed = importlib.util.module_from_spec(spec)
spec.loader.exec_module(seed)

descriptors = []
for base in ('os', 'brands'):
    for dp, _, files in os.walk(os.path.join(ROOT, base)):
        if '/build/' in dp + '/' or '/src/test' in dp:
            continue
        for f in files:
            if f.endswith('.java'):
                with open(os.path.join(dp, f), encoding='utf-8') as fh:
                    text = fh.read()
                if 'implements WidgetDescriptor' in text:
                    descriptors.append(text)

plan = seed.build_plan()
assert [p['slug'] for p in plan] == ['home', 'deliverables', 'shop', 'orders', 'inbox', 'team', 'settings']
for p in plan:
    assert not [w for w in p['widgets'] if w['slotKey'] in seed.SHELL_SLOTS], 'header/nav belong to the flow shell'
    for w in p['widgets'] + seed.shell_plan():
        if w['widgetType'] in PENDING:
            continue
        srcs = [t for t in descriptors if '"%s"' % w['widgetType'] in t]
        assert srcs, 'no WidgetDescriptor for ' + w['widgetType']
        for key in w['config']:
            assert any('"%s"' % key in t for t in srcs), f"{w['widgetType']} has no config option {key}"

STATE = {'writes': []}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_GET(self):
        if self.path == '/api/admin/page-flows':
            body = [{'id': 'f1', 'slug': 'home'}]
        elif self.path == '/api/admin/page-flows/f1':
            body = {'flow': {'startPageId': 'p1', 'live': True, 'endAction': 'x'},
                    'pages': [{'id': 'p1', 'layoutKey': 'APP_SHELL'}], 'transitions': [{'sourcePageId': 'p1', 'outcomeKey': 'next'}],
                    'widgets': [{'id': 'w1', 'pageId': 'p1', 'slotKey': 'header', 'widgetType': 'appHeader'},
                                {'id': 'w2', 'pageId': 'p1', 'slotKey': 'main', 'widgetType': 'nextSteps'}]}
        elif self.path == '/api/admin/page-flows/f1/shell-widgets':
            body = [{'id': 's1', 'slotKey': 'nav', 'widgetType': 'appNav', 'configJson': '{}'}]
        else:
            body = {}
        raw = json.dumps(body).encode()
        self.send_response(200)
        self.send_header('Content-Length', str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_POST(self):
        STATE['writes'].append(self.path)
        self.send_response(500)
        self.end_headers()

    do_PUT = do_DELETE = do_POST


srv = HTTPServer(('127.0.0.1', 0), H)
threading.Thread(target=srv.serve_forever, daemon=True).start()
env = dict(os.environ, ADMIN_USER='u', ADMIN_PASS='p', GENESIS_API_KEY='k')
out = subprocess.run([sys.executable, os.path.join(HERE, 'seed-app-shell-flows.py'),
                      f'http://127.0.0.1:{srv.server_port}'], env=env, capture_output=True, text=True, check=True).stdout
assert 'Dry run complete' in out and not STATE['writes'], out
# the existing /live/home flow: old per-page header copy is removed, shell widgets are added to the flow
assert 'DRY RUN: would DELETE /api/admin/pages/p1/widgets/w1' in out, out
assert 'DELETE /api/admin/pages/p1/widgets/w2' not in out, out
assert 'POST /api/admin/page-flows/f1/shell-widgets' in out, out
assert out.count('POST /api/admin/pages/p1/widgets') == 4, out  # journeyProgress + variantChooser + dashboardAssets + myProducts; nextSteps exists
home = [w['widgetType'] for p in plan if p['slug'] == 'home' for w in p['widgets']]
assert home == ['journeyProgress', 'variantChooser', 'nextSteps', 'dashboardAssets', 'myProducts'], home
assert any(w['widgetType'] == 'myProducts' and w['ensure']['catalogueUrl'] == '/live/shop' and w['ensure']['limit'] == '0'
           and w['ensure']['seeAllUrl'] == '' for p in plan if p['slug'] == 'home' for w in p['widgets']), 'full shelf on home'
assert any(w['widgetType'] == 'variantChooser' and w['ensure'] == {'afterChooseUrl': '/live/home'}
           for p in plan for w in p['widgets']), 'choosing lands on home'
assert any(w['widgetType'] == 'dashboardCatalog' and w['ensure'].get('myProductsUrl') == '/live/home'
           for p in plan for w in p['widgets']), 'catalogue links to the shelf'
assert any(w['widgetType'] == 'dashboardAssets' and w['ensure'].get('designStatusOnly') is True
           and w['ensure'].get('defaultFilter') == 'designs'
           for p in plan if p['slug'] == 'home' for w in p['widgets']), 'home kit opens on designs'
assert ('main', 'brandSnapshot') in seed.RETIRE['home']
assert [w['widgetType'] for p in plan if p['slug'] == 'deliverables' for w in p['widgets']] == ['redirect']
assert ('main', 'dashboardAssets') in seed.RETIRE['deliverables']
nav = json.loads(next(w for w in seed.shell_plan() if w['widgetType'] == 'appNav')['config']['items'])
assert [i['label'] for i in nav] == ['Home', 'Shop', 'Orders', 'Inbox', 'Your team', 'Settings'], nav
assert '/live/deliverables' not in json.dumps(plan), 'nothing links to the old Brand kit page'
assert any(w['widgetType'] == 'dashboardCatalog' and w['config']['suggested'] is False
           and w['ensure'].get('suggested') is False
           for p in plan if p['slug'] == 'shop' for w in p['widgets']), 'Shop is the catalogue, no suggestions row'
assert 'POST /api/admin/page-flows ' in out or 'POST /api/admin/page-flows\n' in out, out  # /live/shop is created beside the rest
assert 'would reorder the page widgets to the plan order' in out, out
assert out.count('POST /api/admin/page-flows/f1/shell-widgets') == 4, out
assert 'DRY RUN: would PUT /api/admin/page-flows/f1/shell-widgets/s1' in out, out  # the nav drops Brand kit
# genesis-os (platform) has the core widgets only: the tenant ones are left out, the menu links to Settings
core = {w[1] for w in seed.SHELL} | {w['widgetType'] for p in plan for w in p['widgets']}
core -= {'journeyProgress', 'accountSettings'}
cplan = seed.build_plan(installed=core)
assert [w['widgetType'] for p in cplan if p['slug'] == 'home' for w in p['widgets']] == \
    ['variantChooser', 'nextSteps', 'dashboardAssets', 'myProducts']
assert 'accountSettings' not in json.dumps(cplan)
menu = next(w for w in seed.shell_plan(core) if w['widgetType'] == 'accountMenu')
assert json.loads(menu['config']['items'])[0]['href'] == '/live/settings'
assert 'items' not in next(w for w in seed.shell_plan() if w['widgetType'] == 'accountMenu')['config']
print('OK')
