"""Shared helpers for the PageFlow seed scripts (deploy/seed-*-flow*.py)."""
import base64
import json
import os
import urllib.request


class Admin:
    def __init__(self, base):
        self.base = base.rstrip('/')
        self.auth = 'Basic ' + base64.b64encode(
            f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()).decode()
        self.key = os.environ['GENESIS_API_KEY']

    def call(self, method, path, body=None):
        req = urllib.request.Request(self.base + path, method=method,
                                     data=json.dumps(body).encode() if body is not None else None,
                                     headers={'Authorization': self.auth, 'X-Api-Key': self.key,
                                              'Content-Type': 'application/json'})
        with urllib.request.urlopen(req) as r:
            raw = r.read()
            return json.loads(raw) if raw else None

    def flows(self):
        return self.call('GET', '/api/admin/page-flows')

    def detail(self, flow_id):
        return self.call('GET', f'/api/admin/page-flows/{flow_id}')

    def finish(self, flow_id, page_id, flows, live):
        """Make a single-page flow usable: 'next' ends the flow, the end returns to /live/dashboard,
        the page is the start page and the flow is live. Transitions only point inside a flow, so the
        way back to the dashboard is the flow's REDIRECT_FLOW end action."""
        d = self.detail(flow_id)
        f = d['flow']
        todo = []
        if not any(t['sourcePageId'] == page_id and t['outcomeKey'] == 'next' for t in d['transitions']):
            todo.append(('PUT', f'/api/admin/pages/{page_id}/transitions',
                         {'outcomeKey': 'next', 'targetKind': 'FLOW_END', 'targetPageId': None}))
        dash = [x for x in flows if x['slug'] == 'dashboard']
        if dash and not f.get('endAction'):
            todo.append(('PUT', f'/api/admin/page-flows/{flow_id}/end',
                         {'endAction': 'REDIRECT_FLOW', 'endPageId': None, 'endTargetFlowId': dash[0]['id']}))
        if f.get('startPageId') != page_id:
            todo.append(('PUT', f'/api/admin/page-flows/{flow_id}/start', {'startPageId': page_id}))
        if not f.get('live'):
            todo.append(('PUT', f'/api/admin/page-flows/{flow_id}/live', None))
        for method, path, body in todo:
            if live:
                self.call(method, path, body)
            print(('  ' if live else '  DRY RUN: would ') + f'{method} {path}')
        return bool(todo)
