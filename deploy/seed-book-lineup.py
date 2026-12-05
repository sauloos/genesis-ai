"""The printed brand book lineup: three books named for the kind of book they are, and each named
for what it holds once a client makes it from their brand book.

  Template (Shop name)                       Client's product          Gelato product
  Premium hardcover photo book               Premium brand book        hardcover 210x280, 170gsm silk (existing)
  Premium hardcover photo book (landscape)   Premium brand book        the same, _hor (existing)
  Softcover photo book                       Softcover brand book      softcover 210x280, 170gsm silk, 250gsm cover
  Thick-paper book                           Thick-paper brand book    glued A4, 170gsm uncoated pages, 250gsm silk cover

The two hardcover templates ("Hardcover brand book" and "... (landscape)") are renamed and get
printSpec.productName. The softcover and thick-paper books are created inactive: activate them in
the admin once their product photos are live (Product photos, kind BRAND_BOOK_PRINTED). Both run
portrait only; Gelato's landscape versions are square or need 10 copies.

Book figures are Gelato's own (cover-dimensions API, 2026-12-05) and only a fallback: the print
files ask Gelato for the cover size of each order. Softcover takes 28 to 200 pages, the A4 book 28
to 250, in steps of 2.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-book-lineup.py https://www.genesisbrands.ai [--live]

Without --live it is a dry run: it validates and prints what it would change and writes nothing.
Idempotent: templates are found by their old or new name.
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

RENAMES = [
    ('Hardcover brand book', 'Premium hardcover photo book'),
    ('Hardcover brand book (landscape)', 'Premium hardcover photo book (landscape)'),
]
PREMIUM = 'Premium {made}'

NEW = [
    {
        'name': 'Softcover photo book',
        'productName': 'Softcover {made}',
        'trim': (210, 280),
        'size': {'key': '210x280-mm', 'label': '210x280 mm'},
        'stock': '170gsm silk pages, matt-laminated 250gsm softcover',
        'book': {'minPages': 28, 'maxPages': 200, 'pageStep': 2, 'spineBaseMm': 0.55, 'spineMmPerPage': 0.0775,
                 'coverWrapMm': 3, 'boardOverhangMm': 0},
        'baseCost': {'USD': 22.0, 'GBP': 17.6},
        'sku': ('photobooks-softcover_pf_210x280-mm-8x11-inch_pt_170-gsm-65lb-coated-silk_cl_4-4_ccl_4-4'
                '_bt_glued-left_ct_matt-lamination_prt_1-0_cpt_250-gsm-100-lb-cover-coated-silk_ver'),
    },
    {
        'name': 'Thick-paper book',
        'productName': 'Thick-paper {made}',
        'trim': (210, 297),
        'size': {'key': 'a4', 'label': 'A4 (210x297 mm)'},
        'stock': '170gsm uncoated opaque pages, matt 250gsm silk cover',
        'book': {'minPages': 28, 'maxPages': 250, 'pageStep': 2, 'spineBaseMm': 0.14, 'spineMmPerPage': 0.0775,
                 'coverWrapMm': 3, 'boardOverhangMm': 0},
        'baseCost': {'USD': 36.0, 'GBP': 28.8},
        'sku': ('glued-multi-page-brochures_pf_a4_pt_170-gsm-uncoated_cl_4-4_bt_glued-left_ct_matt-protection'
                '_cpt_250-gsm-coated-silk_ver'),
    },
]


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


def validate(body):
    errors = (call('POST', f'{API}/validate', body) or {}).get('errors')
    if errors:
        sys.exit(f'"{body.get("name")}" does not validate: ' + '; '.join(errors))


def rename(by_name):
    for old, new in RENAMES:
        t = by_name.get(new) or by_name.get(old)
        if t is None:
            sys.exit(f'Expected a template named "{old}" or "{new}".')
        spec = dict(t.get('printSpec') or {})
        if not spec.get('accepts'):
            sys.exit(f'"{t["name"]}" is not a book yet; run deploy/seed-hardcover-book-spec.py first.')
        if t['name'] == new and spec.get('productName') == PREMIUM:
            print(f'  {new}: already renamed')
            continue
        spec['productName'] = PREMIUM
        body = {'name': new, 'printSpec': spec}
        validate({**{k: t.get(k) for k in ('category', 'digitalOnly', 'optionsSchema', 'baseCost')}, **body})
        print(f'  rename "{t["name"]}" -> "{new}", product name "{PREMIUM}"')
        if LIVE:
            call('PUT', f'{API}/{t["id"]}', body)


def create(by_name, portrait):
    for b in NEW:
        if b['name'] in by_name:
            print(f'  {b["name"]}: already there')
            continue
        w, h = b['trim']
        spec = json.loads(json.dumps(portrait['printSpec']))
        spec['trim'] = {'w': w, 'h': h, 'unit': 'mm'}
        for a in spec.get('printAreas') or []:
            a.update({'x': 0, 'y': 0, 'w': w, 'h': h})
        spec['book'] = {**spec['book'], **b['book']}
        spec['productName'] = b['productName']
        body = {k: portrait.get(k) for k in ('category', 'assetKind', 'digitalOnly', 'producedBy', 'sectorTags')}
        body.update({
            'name': b['name'],
            'active': False,  # activate in the admin once its product photos are live
            'printSpec': spec,
            'optionsSchema': {**(portrait.get('optionsSchema') or {}), 'sizes': [b['size']],
                              'stocks': [{'key': b['stock'], 'label': b['stock']}]},
            'partnerSkus': {'gelato': b['sku']},
            'baseCost': b['baseCost'],
            'mockups': None,
        })
        validate(body)
        print(f'  create "{b["name"]}" (inactive):')
        print(json.dumps(body, indent=2))
        if not LIVE:
            continue
        made = call('POST', API, body)
        call('PUT', f'{API}/{made["id"]}/partner-variants', {
            'partner': 'gelato', 'colours': [], 'sizes': [b['size']],
            'variants': [{'sku': b['sku'], 'colour': None, 'size': b['size']['key'], 'options': {}, 'countries': []}],
        })
        print(f'    created {made["id"]} with its Gelato variant')


def main():
    print(('LIVE run against ' if LIVE else 'DRY run against ') + BASE)
    by_name = {t.get('name'): t for t in call('GET', API)}
    portrait = by_name.get(RENAMES[0][1]) or by_name.get(RENAMES[0][0])
    rename(by_name)
    create(by_name, portrait)


if __name__ == '__main__':
    main()
