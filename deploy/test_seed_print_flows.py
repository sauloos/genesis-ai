"""Runs deploy/seed-print-flows.py against a local fake admin API. Never touches a real server.
Usage: python3 deploy/test_seed_print_flows.py"""
import json
import os
import subprocess
import sys
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
STATE = {'flows': [{'id': 'f-acct', 'slug': 'account'}], 'writes': [], 'widgets': []}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _send(self, obj):
        raw = json.dumps(obj).encode()
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        if self.path == '/api/admin/page-flows':
            return self._send(STATE['flows'])
        if self.path.startswith('/api/admin/page-flows/'):
            return self._send({'flow': {'startPageId': 'p-acct'}, 'pages': [{'id': 'p-acct'}], 'widgets': STATE['widgets'], 'transitions': []})
        self._send({})

    def _write(self):
        n = int(self.headers.get('Content-Length') or 0)
        body = json.loads(self.rfile.read(n) or b'null')
        STATE['writes'].append((self.command, self.path, body))
        if self.path == '/api/admin/page-flows' and self.command == 'POST':
            STATE['flows'].append({'id': 'f-new', 'slug': body['slug']})
            return self._send({'id': 'f-new'})
        if self.path.endswith('/pages'):
            return self._send({'id': 'p-new'})
        if self.path.endswith('/widgets'):
            STATE['widgets'].append({'widgetType': body['widgetType']})
        self._send({})

    do_POST = do_PUT = _write


def run(*flags):
    env = dict(os.environ, ADMIN_USER='u', ADMIN_PASS='p', GENESIS_API_KEY='k')
    out = subprocess.run([sys.executable, os.path.join(HERE, 'seed-print-flows.py'), f'http://127.0.0.1:{PORT}', *flags],
                         env=env, capture_output=True, text=True, check=True)
    return out.stdout


srv = HTTPServer(('127.0.0.1', 0), H)
PORT = srv.server_port
threading.Thread(target=srv.serve_forever, daemon=True).start()

assert 'DRY RUN' in run()
assert STATE['writes'] == [], 'dry run must not write'
run('--live')
types = [w[2].get('widgetType') for w in STATE['writes'] if isinstance(w[2], dict) and w[2].get('widgetType')]
assert sorted(types) == ['orders', 'shippingAddresses'], types
n = len(STATE['writes'])
second = run('--live')
assert len(STATE['writes']) == n, 'second run must be idempotent: ' + second
print('OK')
