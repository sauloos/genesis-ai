#!/usr/bin/env python3
"""Applies the partner-matched print catalogue (deploy/print-partner-catalogue.json) to an environment.

Each entry is one template, matched to the best Gelato / Cloudprinter / Printify product: its real print
area and decoration (print or embroidery), sizes, stocks and colours, partner SKUs, and every partner
variant mapped onto our colour and size keys. Templates missing by name are created (Dad hat, Trucker hat).
Run seed-print-catalogue.py first so pricing rules and kits exist.

    set -a; . ./.env; set +a
    python3 deploy/seed-partner-catalogue.py https://www.genesisbrands.ai          # dry run
    python3 deploy/seed-partner-catalogue.py https://www.genesisbrands.ai --live   # write

Needs ADMIN_USER, ADMIN_PASS and GENESIS_API_KEY. Safe to re-run: every write replaces the same fields.
"""
import base64
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request

BASE = sys.argv[1].rstrip('/')
LIVE = '--live' in sys.argv[2:]
AUTH = 'Basic ' + base64.b64encode(f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()).decode()
KEY = os.environ['GENESIS_API_KEY']
API = '/api/admin/fulfilment/templates'
DATA = json.loads((pathlib.Path(__file__).parent / 'print-partner-catalogue.json').read_text())


def call(method, path, body=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={'Authorization': AUTH, 'X-Api-Key': KEY, 'Content-Type': 'application/json',
                                          'User-Agent': 'genesis-print-client'})
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            text = r.read().decode()
            return json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        sys.exit(f'{method} {path} -> {e.code}: {e.read().decode()[:400]}')


def main():
    print(('LIVE run against ' if LIVE else 'DRY run against ') + BASE)
    existing = {t['name']: t for t in call('GET', API)}
    for entry in DATA:
        name = entry['name']
        body = {k: entry[k] for k in ('printSpec', 'optionsSchema', 'partnerSkus')}
        have = existing.get(name)
        n = sum(len(v) for v in entry['variants'].values())
        print(f'  {"~" if have else "+"} {name:20} {", ".join(entry["partnerSkus"] or {})} ({n} variants)')
        if not LIVE:
            continue
        if have:
            tid = call('PUT', f'{API}/{have["id"]}', body)['id']
        else:
            tid = call('POST', API, dict(body, name=name, active=True, digitalOnly=False,
                                         **{k: entry[k] for k in ('category', 'assetKind', 'producedBy',
                                                                  'sectorTags', 'baseCost')}))['id']
        schema = entry['optionsSchema']
        for partner, variants in entry['variants'].items():
            call('PUT', f'{API}/{tid}/partner-variants', {'partner': partner, 'variants': variants,
                                                         'colours': schema.get('colours') or [],
                                                         'sizes': schema.get('sizes') or []})
    print('done' if LIVE else 'dry run only, nothing written (add --live to write)')


main()
