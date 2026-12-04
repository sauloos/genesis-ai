"""Adds "Hardcover brand book (landscape)": the hardcover brand book for brand books whose pages run
landscape (the meridian style), next to the portrait "Hardcover brand book".

It copies the portrait template and turns it round: trim 280 x 210 mm, print areas swapped, size
option 280x210-mm, Gelato's landscape hardcover (the `_hor` product of the same 8x11 inch book,
which ships to 238 countries) as its SKU and stored partner variant. Accepts, book figures, stock,
quantity tiers and base cost stay the portrait book's. Product photos are made separately in the
admin (Product photos, kind BRAND_BOOK_PRINTED, template "Hardcover brand book (landscape)").

The Shop and Home show a client only the book whose pages run their brand book's way; a client
whose brand book shape is unknown sees the portrait book first.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-landscape-brand-book.py https://www.genesisbrands.ai [--live]

Without --live it is a dry run: it prints what it would create and writes nothing. Idempotent: a
second run finds the template by name and changes nothing.
"""
import base64
import json
import os
import sys
import urllib.error
import urllib.request

BASE = sys.argv[1].rstrip('/')
LIVE = '--live' in sys.argv[2:]
AUTH = 'Basic ' + base64.b64encode(f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()).decode()
KEY = os.environ['GENESIS_API_KEY']
API = '/api/admin/fulfilment/templates'
PORTRAIT = 'Hardcover brand book'
NAME = 'Hardcover brand book (landscape)'
SIZE = {'key': '280x210-mm', 'label': '280x210 mm'}
GELATO_SKU = ('photobooks-hardcover_pf_210x280-mm-8x11-inch_pt_170-gsm-65lb-coated-silk_cl_4-4_ccl_4-4'
              '_bt_glued-left_ct_matt-lamination_prt_1-0_cpt_130-gsm-65-lb-cover-coated-silk_hor')


def call(method, path, body=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={'Authorization': AUTH, 'X-Api-Key': KEY, 'Content-Type': 'application/json'})
    try:
        with urllib.request.urlopen(req) as r:
            raw = r.read()
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        sys.exit(f'{method} {path} failed: HTTP {e.code} {e.read().decode(errors="replace")}')


def turned(spec):
    s = json.loads(json.dumps(spec))
    t = s['trim']
    t['w'], t['h'] = t['h'], t['w']
    for a in s.get('printAreas') or []:
        a['x'], a['y'], a['w'], a['h'] = a['y'], a['x'], a['h'], a['w']
    return s


def main():
    print(('LIVE run against ' if LIVE else 'DRY run against ') + BASE)
    all_templates = call('GET', API)
    if [t for t in all_templates if t.get('name') == NAME]:
        print(f'  {NAME}: already there, nothing to change')
        return
    src = [t for t in all_templates if t.get('name') == PORTRAIT]
    if len(src) != 1:
        sys.exit(f'Expected one template named "{PORTRAIT}", found {len(src)}.')
    p = src[0]
    if not (p.get('printSpec') or {}).get('accepts'):
        sys.exit(f'"{PORTRAIT}" is not a book yet; run deploy/seed-hardcover-book-spec.py first.')
    body = {k: p.get(k) for k in ('category', 'assetKind', 'digitalOnly', 'producedBy', 'sectorTags', 'baseCost')}
    body.update({
        'name': NAME,
        'active': False,  # activate in the admin once its product photos are live
        'printSpec': turned(p['printSpec']),
        'optionsSchema': {**(p.get('optionsSchema') or {}), 'sizes': [SIZE]},
        'partnerSkus': {'gelato': GELATO_SKU},
        'mockups': None,
    })
    print(json.dumps(body, indent=2))
    errors = (call('POST', f'{API}/validate', body) or {}).get('errors')
    if errors:
        sys.exit('The template does not validate: ' + '; '.join(errors))
    if not LIVE:
        return
    made = call('POST', API, body)
    call('PUT', f'{API}/{made["id"]}/partner-variants', {
        'partner': 'gelato', 'colours': [], 'sizes': [SIZE],
        'variants': [{'sku': GELATO_SKU, 'colour': None, 'size': SIZE['key'], 'options': {}, 'countries': []}],
    })
    print(f'  created {made["id"]} with its Gelato variant')


if __name__ == '__main__':
    main()
