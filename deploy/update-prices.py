"""Apply agreed pricing changes to prod (or any base URL).

Changes:
  Brand Package / Professional: $349 -> $449
  Brand Package / Premium:      active -> False (deactivated, not deleted)
  Subscription / Starter:        $39  -> $59
  Subscription / Growth:         $79  -> $109
  Subscription / Pro:            $149 -> $199

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/update-prices.py [BASE_URL]

BASE_URL defaults to https://www.genesisbrands.ai
"""
import base64, json, os, sys, urllib.request

BASE = (sys.argv[1].rstrip('/') if len(sys.argv) > 1
        else 'https://www.genesisbrands.ai')
AUTH = ('Basic ' +
        base64.b64encode(
            f"{os.environ['ADMIN_USER']}:{os.environ['ADMIN_PASS']}".encode()
        ).decode())
KEY = os.environ['GENESIS_API_KEY']

BRAND_PACKAGE_ID  = 'ead81000-a1c0-4a56-a5d9-02b43ed70d9f'
SUBSCRIPTION_ID   = '73c85326-5403-483e-8c5a-f0a9f5622085'


def call(method, path, body=None):
    req = urllib.request.Request(
        BASE + path, method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={'Authorization': AUTH, 'X-Api-Key': KEY,
                 'Content-Type': 'application/json'})
    with urllib.request.urlopen(req) as r:
        raw = r.read()
        return json.loads(raw) if raw else None


def update_option(product_id, option, patch):
    merged = {**option, **patch}
    call('PUT', f'/api/products/{product_id}/options/{option["id"]}', merged)


# ── Brand Package ──────────────────────────────────────────────────────────────
bp = call('GET', f'/api/products/{BRAND_PACKAGE_ID}')
for o in bp['options']:
    if o['name'] == 'Professional':
        update_option(BRAND_PACKAGE_ID, o, {'priceCents': 44900})
        print(f"  Professional  ${o['priceCents']/100:.0f} -> $449")
    elif o['name'] == 'Premium':
        if o['active']:
            update_option(BRAND_PACKAGE_ID, o, {'active': False})
            print(f"  Premium       deactivated")
        else:
            print(f"  Premium       already inactive — skipped")
    else:
        print(f"  {o['name']:<14} unchanged (${o['priceCents']/100:.0f})")

# ── Subscription ───────────────────────────────────────────────────────────────
NEW = {'Starter': 5900, 'Growth': 10900, 'Pro': 19900}
sub = call('GET', f'/api/products/{SUBSCRIPTION_ID}')
for o in sub['options']:
    target = NEW.get(o['name'])
    if target and o['priceCents'] != target:
        update_option(SUBSCRIPTION_ID, o, {'priceCents': target})
        print(f"  {o['name']:<14} ${o['priceCents']/100:.0f} -> ${target/100:.0f}")
    elif target:
        print(f"  {o['name']:<14} already ${target/100:.0f} — skipped")
    else:
        print(f"  {o['name']:<14} unchanged")

print('\nAll done.')
