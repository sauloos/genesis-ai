"""Makes the "Hardcover brand book" print template print the client's own brand book PDF as a book.

NOT RUN. Written 2026-12-03 for review; nobody has run it against any environment.

It adds two keys to the template's printSpec, leaving every other key as it is:
  accepts  ["brand-book"]  the template takes only the brand book (the brand kit's "Use it on…"
                           shows it only from the brand book, and the catalogue hides it otherwise)
  book     page limits and fallback cover figures (os/fulfilment BookSpec): the brand book's first
           page becomes the front cover, its last the back cover, the rest the inside pages

The book figures below are placeholders to check against the partner before going live (VERIFY):
the page limits and step for the Gelato hardcover SKU, and the fallback spine and wrap (used only
when the partner's cover-dimensions endpoint gives nothing). The template's partnerSkus must also
map Gelato to a hardcover book product uid, and its trim (today 210 x 297 mm, portrait) must match
that product; a landscape brand book style (meridian) is refused on a portrait book.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-hardcover-book-spec.py https://www.genesisbrands.ai [--live]

Without --live it is a dry run: it reads the template and prints the printSpec it would save, and
writes nothing. With --live it saves it (PUT /api/admin/fulfilment/templates/{id} with only
printSpec). Idempotent: a second run finds nothing to change.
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
API = '/api/admin/fulfilment'
NAME = 'Hardcover brand book'

ACCEPTS = ['brand-book']
BOOK = {
    'minPages': 28,          # Gelato hardcover minimum inside pages (checked 2026-12-05)
    'maxPages': 200,         # VERIFY: Gelato hardcover maximum inside pages
    'pageStep': 2,           # VERIFY: Gelato page count step
    'coverArea': 'cover',    # Gelato file type for the wraparound cover
    'insideArea': 'inside',  # Gelato file type for the inside pages
    'spineBaseMm': 6,        # VERIFY: fallback only, when cover-dimensions gives nothing
    'spineMmPerPage': 0.06,  # VERIFY: fallback only
    'coverWrapMm': 17,       # VERIFY: fallback only
    'boardOverhangMm': 3,    # VERIFY: fallback only
}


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


def main():
    print(('LIVE run against ' if LIVE else 'DRY run against ') + BASE)
    found = [t for t in call('GET', f'{API}/templates') if t.get('name') == NAME]
    if not found:
        sys.exit(f'No template named "{NAME}"; run deploy/seed-print-catalogue.py first.')
    if len(found) > 1:
        sys.exit(f'{len(found)} templates are named "{NAME}"; fix that in the admin first.')
    t = found[0]
    spec = dict(t.get('printSpec') or {})
    want = {**spec, 'accepts': ACCEPTS, 'book': {**BOOK, **(spec.get('book') or {})}}
    if want == spec:
        print(f'  {NAME}: already a book, nothing to change')
        return
    print(f'  {NAME} ({t["id"]}) printSpec becomes:')
    print(json.dumps(want, indent=2))
    if not (t.get('partnerSkus') or {}).get('gelato'):
        print('  NOTE: no Gelato SKU on this template yet; orders cannot be sent until one is mapped.')
    errors = (call('POST', f'{API}/templates/validate', {'printSpec': want, 'digitalOnly': False}) or {}).get('errors')
    if errors:
        sys.exit('The new printSpec does not validate: ' + '; '.join(errors))
    if LIVE:
        call('PUT', f'{API}/templates/{t["id"]}', {'printSpec': want})
        print('  saved')


if __name__ == '__main__':
    main()
