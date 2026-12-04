#!/usr/bin/env python3
"""UNRUN. Offers the three hats both ways: embroidered (as today, the default) or a printed DTF transfer.

NOT RUN ON ANY ENVIRONMENT. Written 2026-12-03 with the decoration options feature; nobody has run it.

WARNING, UNVERIFIED: whether Printify makes these blueprints (1447 Dad hat / Yupoong 6245CM, 1446 Trucker hat /
Flexfit 6606, 1744 Baseball cap / Flexfit 6277, provider 99) with a DTF position is NOT confirmed. Printify's
public help pages could not be read when this was written, and no partner was called with credentials. The
`front_dtf` positions below are a guess at Printify's naming. Before the live run, check in Printify (catalogue
-> the blueprint -> print provider -> print areas) that each position exists, and correct DTF_SKUS. Then, in
/dashboard/print-templates, use "Fetch for Printed transfer (DTF)" on each hat to save its own variants.

What it writes, per hat, in printSpec.decorations:
  1. embroidery  "Embroidered"            the current method and threads, the template's own SKUs (default)
  2. dtf         "Printed transfer (DTF)" print, made only by Printify at DTF_SKUS, cost estimate DTF_COST
Existing clients keep embroidery: a product with no decoration chosen is the default.

    set -a; . ./.env; set +a
    python3 deploy/add-hat-decorations.py https://www.genesisbrands.ai                         # dry run
    python3 deploy/add-hat-decorations.py https://www.genesisbrands.ai --live --dtf-verified   # write

Needs ADMIN_USER, ADMIN_PASS and GENESIS_API_KEY. Safe to re-run: it replaces printSpec.decorations only.
"""
import base64
import json
import os
import sys
import urllib.error
import urllib.request

BASE = sys.argv[1].rstrip('/') if len(sys.argv) > 1 else sys.exit(__doc__)
LIVE = '--live' in sys.argv[2:]
if LIVE and '--dtf-verified' not in sys.argv[2:]:
    sys.exit('Refusing --live: confirm the Printify DTF positions first, then add --dtf-verified.')
API = '/api/admin/fulfilment/templates'

# Template name -> its Printify DTF SKU (<blueprint>/<provider>/<position>). UNVERIFIED, see above.
DTF_SKUS = {
    'Dad hat': '1447/99/front_dtf',
    'Trucker hat': '1446/99/front_dtf',
    'Baseball cap': '1744/99/front_dtf',
}
# Unit cost estimate used only when no partner quotes (Printify quotes at order). A guess; adjust.
DTF_COST = {'USD': 7, 'GBP': 5.6}


def call(method, path, body=None):
    auth = 'Basic ' + base64.b64encode(f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()).decode()
    req = urllib.request.Request(BASE + path, method=method,
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={'Authorization': auth, 'X-Api-Key': os.environ['GENESIS_API_KEY'],
                                          'Content-Type': 'application/json', 'User-Agent': 'genesis-print-client'})
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            text = r.read().decode()
            return json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        sys.exit(f'{method} {path} -> {e.code}: {e.read().decode()[:400]}')


def decorations(spec, dtf_sku):
    return [
        {'key': 'embroidery', 'label': 'Embroidered', 'method': 'embroidery', 'threads': spec.get('threads') or 6},
        {'key': 'dtf', 'label': 'Printed transfer (DTF)', 'method': 'print',
         'partnerSkus': {'printify': dtf_sku}, 'baseCost': DTF_COST},
    ]


def main():
    print(('LIVE run against ' if LIVE else 'DRY run against ') + BASE)
    existing = {t['name']: t for t in call('GET', API)}
    for name, sku in DTF_SKUS.items():
        t = existing.get(name)
        if not t:
            print(f'  ! {name}: no template with that name, skipped')
            continue
        spec = dict(t.get('printSpec') or {})
        if spec.get('decoration') != 'embroidery':
            print(f'  ! {name}: not embroidered today ({spec.get("decoration")}), skipped')
            continue
        spec['decorations'] = decorations(spec, sku)
        print(f'  ~ {name:14} embroidery (default) + dtf at printify {sku}')
        if LIVE:
            call('PUT', f'{API}/{t["id"]}', {'printSpec': spec})  # the other fields are left as they are
    print('done' if LIVE else 'dry run only, nothing written (add --live --dtf-verified to write)')


if __name__ == '__main__':
    main()
