"""Seeds the starting print catalogue: print templates, pricing rules, the two package kits and the
subscription print-credit kits.

Everything here is starting data only. Once seeded, admins own it in the admin pages
(/dashboard/print-templates, /dashboard/print-pricing, /dashboard/starter-kits). Nothing in the
application code depends on these values.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-print-catalogue.py https://www.genesisbrands.ai [--live]

Without --live it is a dry run: it reads what exists and prints what it would create, and writes
nothing. With --live it writes.

Idempotent. Templates and kits are matched by name, and kit items by template + kind + sector tags,
so a second run creates nothing new. A --live run DOES reset each seeded kit's print credit and each
seeded item's free quantity to the values below when they differ (it prints every change first; do a
dry run to see them). Pricing rules and settings are only created when missing, so
they never overwrite what an admin changed. Costs are estimates used when no print partner quote is
available; replace them with partner costs in the template admin.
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


def call(method, path, body=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={'Authorization': AUTH, 'X-Api-Key': KEY, 'Content-Type': 'application/json'})
    try:
        with urllib.request.urlopen(req) as r:
            raw = r.read()
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        detail = e.read().decode(errors='replace')
        sys.exit(f'{method} {path} failed: HTTP {e.code} {detail}')


# ---------------------------------------------------------------------------------------------
# Template helpers
# ---------------------------------------------------------------------------------------------

def area(key, w, h, x=0, y=0):
    return {'key': key, 'x': x, 'y': y, 'w': w, 'h': h}


def spec(w, h, unit='mm', bleed=3, dpi=300, mode='CMYK', areas=None):
    return {'trim': {'w': w, 'h': h, 'unit': unit}, 'bleed': bleed, 'dpi': dpi, 'colourMode': mode,
            'printAreas': areas or [area('front', w, h)]}


def two_sided(w, h, **kw):
    return spec(w, h, areas=[area('front', w, h), area('back', w, h)], **kw)


def opts(sizes=None, stocks=None, colours=None, tiers=None):
    o = {}
    if sizes:
        o['sizes'] = [{'key': k, 'label': k} for k in sizes]
    if stocks:
        o['stocks'] = [{'key': k, 'label': k} for k in stocks]
    if colours:
        o['colours'] = [{'key': k, 'label': k} for k in colours]
    if tiers:
        o['quantityTiers'] = tiers
    return o or None


def t(name, category, kind, produced_by, printspec, cost, options=None, tags=None, digital_only=False):
    """cost is the unit cost estimate in USD; GBP is derived at 0.8."""
    return {'name': name, 'category': category, 'assetKind': kind, 'producedBy': produced_by,
            'sectorTags': tags or [], 'digitalOnly': digital_only, 'active': True,
            'printSpec': printspec, 'optionsSchema': options,
            'baseCost': None if digital_only else {'USD': cost, 'GBP': round(cost * 0.8, 2)}}


CLOTHES = ['White', 'Black', 'Navy', 'Heather grey']
Q = [50, 100, 250, 500, 1000]

TEMPLATES = [
    # stationery
    t('Business card', 'stationery', 'BUSINESS_CARD', 'stationery', two_sided(85, 55), 0.22,
      opts(['85x55 mm (EU/UK)', '3.5x2 in (US)'], ['350gsm silk', '400gsm uncoated'], tiers=[100, 250, 500, 1000])),
    t('Premium business card', 'stationery', 'BUSINESS_CARD_PREMIUM', 'stationery', two_sided(85, 55), 0.55,
      opts(['85x55 mm (EU/UK)', '3.5x2 in (US)'], ['600gsm soft touch', 'Duplex with colour edge'], tiers=[100, 250, 500])),
    t('Letterhead', 'stationery', 'LETTERHEAD', 'stationery', spec(210, 297), 0.30,
      opts(['A4', 'US Letter'], ['120gsm uncoated'], tiers=[250, 500, 1000])),
    t('Compliment slip', 'stationery', 'COMPLIMENT_SLIP', 'stationery', spec(210, 99), 0.18,
      opts(['DL (210x99 mm)'], ['120gsm uncoated'], tiers=[250, 500, 1000])),
    t('Notepad', 'stationery', 'NOTEPAD', 'stationery', spec(148, 210), 2.40,
      opts(['A5'], ['50 sheets, 100gsm'], tiers=[25, 50, 100])),
    t('Appointment card', 'stationery', 'APPOINTMENT_CARD', 'stationery', two_sided(90, 50), 0.20,
      opts(['90x50 mm'], ['350gsm silk'], tiers=[100, 250, 500]), tags=['services']),
    t('DL envelope', 'stationery', 'ENVELOPE', 'stationery', spec(220, 110), 0.35,
      opts(['DL (220x110 mm)'], ['100gsm uncoated'], tiers=[250, 500, 1000])),
    # marketing print
    t('Flyer A5', 'marketing-print', 'FLYER', 'marketing-print', two_sided(148, 210), 0.16,
      opts(['A5', '5.5x8.5 in (US)'], ['130gsm gloss', '170gsm silk'], tiers=Q)),
    t('Flyer A4', 'marketing-print', 'FLYER', 'marketing-print', two_sided(210, 297), 0.28,
      opts(['A4', 'US Letter'], ['130gsm gloss', '170gsm silk'], tiers=Q)),
    t('Poster A3', 'marketing-print', 'POSTER', 'marketing-print', spec(297, 420), 2.10,
      opts(['A3', '11x17 in (US)'], ['170gsm silk'], tiers=[10, 25, 50, 100])),
    t('Tri-fold brochure', 'marketing-print', 'BROCHURE', 'marketing-print', two_sided(297, 210), 0.85,
      opts(['A4 tri-fold', 'US Letter tri-fold'], ['170gsm silk'], tiers=[100, 250, 500])),
    t('Postcard', 'marketing-print', 'POSTCARD', 'marketing-print', two_sided(148, 105), 0.20,
      opts(['A6', '4x6 in (US)'], ['350gsm silk'], tiers=Q)),
    t('Die-cut stickers', 'marketing-print', 'STICKER', 'marketing-print', spec(76, 76, bleed=2), 0.30,
      opts(['76x76 mm', '3x3 in (US)'], ['Matt vinyl', 'Gloss vinyl'], tiers=[50, 100, 250, 500])),
    t('Gift voucher', 'marketing-print', 'VOUCHER', 'marketing-print', two_sided(210, 99), 0.40,
      opts(['DL'], ['350gsm silk'], tiers=[50, 100, 250]), tags=['retail', 'cafe', 'services']),
    # signage
    t('Standup banner', 'signage', 'STANDUP_BANNER', 'signage', spec(850, 2000, bleed=10, dpi=150), 38.0,
      opts(['850x2000 mm', '33x80 in (US)'], ['Premium roll-up stand', 'Economy roll-up stand'], tiers=[1, 2, 5])),
    t('Window decal', 'signage', 'WINDOW_DECAL', 'signage', spec(610, 457, bleed=0, dpi=300), 14.0,
      opts(['24x18 in (61x46 cm)'], ['Opaque vinyl film'], tiers=[1, 2, 5]), tags=['cafe', 'retail', 'services']),
    t('A-frame sign insert', 'signage', 'A_FRAME', 'signage', spec(594, 841, bleed=5, dpi=150), 11.0,
      opts(['A1', '24x36 in (US)'], ['Weatherproof poster'], tiers=[1, 2, 5]), tags=['cafe', 'retail']),
    t('PVC banner', 'signage', 'VINYL_BANNER', 'signage', spec(2000, 1000, bleed=10, dpi=100), 24.0,
      opts(['2x1 m', '6x3 ft (US)'], ['440gsm PVC with eyelets'], tiers=[1, 2, 5])),
    t('Reception desk sign', 'signage', 'DESK_SIGN', 'signage', spec(300, 150, bleed=3, dpi=300), 9.0,
      opts(['300x150 mm'], ['3 mm acrylic', '5 mm foamex'], tiers=[1, 2, 5]), tags=['services', 'tech']),
    # events
    t('Tablecloth', 'events', 'TABLECLOTH', 'signage', spec(1800, 1400, bleed=15, dpi=100), 45.0,
      opts(['6 ft fitted', '8 ft fitted'], ['Polyester'], tiers=[1, 2])),
    t('Lanyard', 'events', 'LANYARD', 'merch-graphics', spec(900, 20, bleed=1, dpi=300, mode='RGB'), 0.85,
      opts(['20 mm'], ['Polyester'], colours=['Brand colour'], tiers=[50, 100, 250])),
    t('Name badge', 'events', 'NAME_BADGE', 'stationery', spec(90, 60), 0.40,
      opts(['90x60 mm'], ['Magnetic', 'Pin'], tiers=[25, 50, 100])),
    # apparel
    t('T-shirt', 'apparel', 'TSHIRT', 'merch-graphics', spec(300, 400, bleed=0, mode='RGB',
      areas=[area('chest', 300, 400)]), 7.5,
      opts(['S', 'M', 'L', 'XL', '2XL'], ['Organic cotton 180gsm'], CLOTHES, tiers=[1, 10, 25, 50])),
    t('Hoodie', 'apparel', 'HOODIE', 'merch-graphics', spec(300, 350, bleed=0, mode='RGB',
      areas=[area('chest', 300, 350)]), 18.0,
      opts(['S', 'M', 'L', 'XL', '2XL'], ['Organic cotton blend 300gsm'], CLOTHES, tiers=[1, 10, 25, 50]), tags=['tech']),
    t('Baseball cap', 'apparel', 'CAP', 'merch-graphics', spec(110, 50, bleed=0, mode='RGB',
      areas=[area('front', 110, 50)]), 6.0,
      opts(['One size'], ['Cotton twill'], ['Black', 'Navy', 'Stone'], tiers=[1, 10, 25, 50])),
    t('Tote bag', 'apparel', 'TOTE', 'merch-graphics', spec(280, 320, bleed=0, mode='RGB',
      areas=[area('front', 280, 320)]), 3.2,
      opts(['38x42 cm'], ['Organic cotton 140gsm'], ['Natural', 'Black'], tiers=[1, 25, 50, 100]), tags=['retail']),
    t('Apron', 'apparel', 'APRON', 'merch-graphics', spec(250, 250, bleed=0, mode='RGB',
      areas=[area('chest', 250, 250)]), 9.0,
      opts(['One size'], ['Cotton canvas'], ['Black', 'Natural'], tiers=[1, 10, 25]), tags=['cafe']),
    # drinkware
    t('Ceramic mug', 'drinkware', 'MUG', 'merch-graphics', spec(228, 95, bleed=2, mode='RGB',
      areas=[area('wrap', 228, 95)]), 3.6,
      opts(['11 oz (330 ml)'], ['Gloss white ceramic'], ['White', 'Black'], tiers=[1, 12, 24, 48]), tags=['cafe']),
    t('Water bottle', 'drinkware', 'BOTTLE', 'merch-graphics', spec(190, 70, bleed=2, mode='RGB',
      areas=[area('wrap', 190, 70)]), 8.5,
      opts(['500 ml'], ['Stainless steel'], ['Silver', 'Black'], tiers=[1, 12, 24])),
    t('Travel tumbler', 'drinkware', 'TUMBLER', 'merch-graphics', spec(200, 80, bleed=2, mode='RGB',
      areas=[area('wrap', 200, 80)]), 9.5,
      opts(['350 ml'], ['Double wall steel'], ['Silver', 'Black'], tiers=[1, 12, 24]), tags=['cafe']),
    # packaging
    t('Coffee cup sleeve', 'packaging', 'CUP_SLEEVE', 'packaging', spec(240, 90), 0.12,
      opts(['8-12 oz cups'], ['Kraft', 'White'], tiers=[250, 500, 1000]), tags=['cafe']),
    t('Paper shopping bag', 'packaging', 'SHOPPING_BAG', 'packaging', spec(320, 400, bleed=5), 0.95,
      opts(['Small', 'Medium', 'Large'], ['Kraft', 'White'], tiers=[50, 100, 250]), tags=['retail']),
    t('Product label', 'packaging', 'LABEL', 'packaging', spec(100, 60, bleed=2), 0.10,
      opts(['100x60 mm', '4x2.5 in (US)'], ['Matt paper', 'Gloss paper'], tiers=[100, 250, 500, 1000])),
    t('Tissue paper', 'packaging', 'TISSUE', 'packaging', spec(500, 750, bleed=0), 0.30,
      opts(['500x750 mm'], ['17gsm acid free'], tiers=[100, 250, 500]), tags=['retail']),
    t('Mailer box', 'packaging', 'MAILER_BOX', 'packaging', spec(300, 220, bleed=3), 2.20,
      opts(['Small', 'Medium'], ['E-flute kraft'], tiers=[25, 50, 100]), tags=['retail']),
    # book
    # Prints the client's own brand book PDF (accepts), as a cover file + inside pages (book); the
    # book figures are placeholders to VERIFY with the partner, see deploy/seed-hardcover-book-spec.py.
    t('Hardcover brand book', 'book', 'BRAND_BOOK_PRINTED', 'packaging',
      {**spec(210, 297, bleed=3), 'accepts': ['brand-book'],
       'book': {'minPages': 24, 'maxPages': 200, 'pageStep': 2, 'coverArea': 'cover', 'insideArea': 'inside',
                'spineBaseMm': 6, 'spineMmPerPage': 0.06, 'coverWrapMm': 17, 'boardOverhangMm': 3}}, 28.0,
      opts(['A4 portrait'], ['150gsm silk, cloth hardcover'], tiers=[1, 5, 10])),
    # brand art
    t('Framed brand print', 'brand-art', 'ART_PRINT', 'brand-pattern', spec(297, 420, bleed=3), 18.0,
      opts(['A3', '11x17 in (US)'], ['Giclee 200gsm'], ['Black frame', 'Oak frame', 'No frame'], tiers=[1, 2, 5])),
    t('Canvas print', 'brand-art', 'CANVAS', 'brand-pattern', spec(500, 400, bleed=30, dpi=150, mode='RGB'), 22.0,
      opts(['50x40 cm', '20x16 in (US)'], ['Cotton canvas, 38 mm frame'], tiers=[1, 2, 5])),
    # digital only
    t('Logo pack', 'digital', 'LOGO_PACK', 'logo', None, 0, digital_only=True),
    t('Email signature', 'digital', 'EMAIL_SIGNATURE', 'office-templates', None, 0, digital_only=True),
    t('Social media kit', 'digital', 'SOCIAL_KIT', 'social-kit', None, 0, digital_only=True),
    t('Social post templates (6)', 'digital', 'SOCIAL_POSTS', 'social-kit', None, 0, digital_only=True),
    t('Presentation template', 'digital', 'PRESENTATION', 'office-templates', None, 0, digital_only=True),
    t('Invoice template', 'digital', 'INVOICE', 'office-templates', None, 0, digital_only=True),
    t('Quote template', 'digital', 'QUOTE', 'office-templates', None, 0, digital_only=True),
]

# ---------------------------------------------------------------------------------------------
# Pricing: markup, handling, margin floor, rush, per category. Tier discounts. General settings.
# ---------------------------------------------------------------------------------------------

HANDLING = {'USD': 3, 'GBP': 3}
MIN_MARGIN = {'USD': 8, 'GBP': 6}
CATEGORY_MARKUP = {'stationery': 90, 'marketing-print': 70, 'signage': 45, 'events': 45, 'apparel': 60,
                   'drinkware': 70, 'packaging': 50, 'book': 50, 'brand-art': 60, '*': 60}
TIER_DISCOUNT = {'growth': 10, 'pro': 15}
SETTINGS = {'defaultCurrency': 'USD', 'currencyByCountry': {'GB': 'GBP'}, 'quoteTtlMinutes': 30,
            'estimatedShipping': {'USD': 6, 'GBP': 5}}

# ---------------------------------------------------------------------------------------------
# Kits: (template name, kind, freeQty, sector tags)
# ---------------------------------------------------------------------------------------------

LAUNCH = [
    ('Logo pack', 'DIGITAL', 0, []),
    ('Letterhead', 'DIGITAL', 0, []),
    ('Email signature', 'DIGITAL', 0, []),
    ('Social media kit', 'DIGITAL', 0, []),
    ('Social post templates (6)', 'DIGITAL', 0, []),
    ('Presentation template', 'DIGITAL', 0, []),
    ('Invoice template', 'DIGITAL', 0, []),
    ('Quote template', 'DIGITAL', 0, []),
    ('Business card', 'DRAFT', 100, []),
    ('Die-cut stickers', 'DRAFT', 25, []),
    ('T-shirt', 'DRAFT', 0, []),
    ('Tote bag', 'DRAFT', 0, []),
    ('Ceramic mug', 'DRAFT', 0, []),
    ('Standup banner', 'DRAFT', 0, []),
    ('Coffee cup sleeve', 'DRAFT', 0, ['cafe']),
    ('Paper shopping bag', 'DRAFT', 0, ['retail']),
    ('Appointment card', 'DRAFT', 0, ['services']),
    ('Hoodie', 'DRAFT', 0, ['tech']),
]
# Professional: the Launch kit with the standard card swapped for premium, more stickers, a printed book.
COMPLETE_FREE = {'Business card': 0, 'Die-cut stickers': 50}
COMPLETE_EXTRAS = [
    ('Hardcover brand book', 'DRAFT', 1, []),
    ('Premium business card', 'DRAFT', 100, []),
    ('Flyer A5', 'DRAFT', 0, []),
    ('Poster A3', 'DRAFT', 0, []),
    ('Baseball cap', 'DRAFT', 0, []),
    ('Water bottle', 'DRAFT', 0, []),
    ('Framed brand print', 'DRAFT', 0, []),
    ('Window decal', 'DRAFT', 0, ['cafe', 'retail', 'services']),
]
COMPLETE = [(n, k, COMPLETE_FREE.get(n, f), t) for (n, k, f, t) in LAUNCH] + COMPLETE_EXTRAS
# Premium: every product in the shop pre-designed (no sector filter), larger free quantities, and a
# one-time print credit on top (founder decision 2026-12-01: "both").
# Free to claim: every Professional item, more of each, plus a few pieces for the shop floor or office.
# No clothing (it needs sizes).
PREMIUM_FREE = {'Premium business card': 250, 'Die-cut stickers': 100, 'Hardcover brand book': 2, 'Flyer A5': 100,
                'Framed brand print': 1, 'Ceramic mug': 2, 'Tote bag': 2}
PREMIUM = [(x['name'], 'DIGITAL' if x['digitalOnly'] else 'DRAFT', PREMIUM_FREE.get(x['name'], 0), [])
           for x in TEMPLATES]


def credit(amount, cadence='MONTHLY', months=3):
    return {'amount': amount, 'currency': 'USD', 'cadence': cadence, 'expiresMonths': months}


# Essential and Professional carry no print credit (their gift is the free quantities above), Premium a
# one-time credit; subscriptions get one monthly,
# each month's credit spendable for 3 months. All of it is editable on /dashboard/starter-kits.
KITS = [
    {'name': 'Launch kit', 'description': 'Digital essentials and first print drafts for the Essential package.',
     'packageCodes': ['package.basic'], 'items': LAUNCH, 'printCredit': credit(0, 'ONCE', 0)},
    {'name': 'Complete kit', 'description': 'Everything in the Launch kit plus extra print drafts and a printed brand book.',
     'packageCodes': ['package.medium'], 'items': COMPLETE, 'printCredit': credit(0, 'ONCE', 0)},
    {'name': 'Premium kit', 'description': 'Every product in the shop designed for you, more free items and print credit.',
     'packageCodes': ['package.high'], 'items': PREMIUM, 'printCredit': credit(50, 'ONCE', 12)},
    {'name': 'Starter plan credit', 'description': 'Monthly print credit for Starter subscribers.',
     'packageCodes': ['plan.starter'], 'items': [], 'printCredit': credit(5)},
    {'name': 'Growth plan credit', 'description': 'Monthly print credit for Growth subscribers.',
     'packageCodes': ['plan.growth'], 'items': [], 'printCredit': credit(10)},
    {'name': 'Pro plan credit', 'description': 'Monthly print credit for Pro subscribers.',
     'packageCodes': ['plan.pro'], 'items': [], 'printCredit': credit(20)},
]


def main():
    print(('LIVE run against ' if LIVE else 'DRY run against ') + BASE)
    missing = [n for k in KITS for (n, *_rest) in k['items'] if n not in {x['name'] for x in TEMPLATES}]
    if missing:
        sys.exit(f'Seed data error, kit items without a template: {sorted(set(missing))}')

    existing = {x['name']: x for x in call('GET', f'{API}/templates')}
    ids = {}
    created = 0
    for tpl in TEMPLATES:
        if tpl['name'] in existing:
            ids[tpl['name']] = existing[tpl['name']]['id']
            continue
        created += 1
        print(f'  template + {tpl["category"]:16} {tpl["name"]}')
        if LIVE:
            ids[tpl['name']] = call('POST', f'{API}/templates', tpl)['id']
    print(f'templates: {created} to create, {len(TEMPLATES) - created} already present')

    rules = {(r['scope'], r['scopeKey']) for r in call('GET', f'{API}/pricing/rules')}

    def put_rule(scope, key, body):
        if (scope, key) in rules:
            return
        print(f'  rule     + {scope} {key}')
        if LIVE:
            call('PUT', f'{API}/pricing/rules/{scope}/{key}', {'scope': scope, 'scopeKey': key, 'active': True, **body})

    for cat, markup in CATEGORY_MARKUP.items():
        put_rule('CATEGORY', cat, {'markupPercent': markup, 'handlingFees': HANDLING, 'minMargin': MIN_MARGIN,
                                   'rushPercent': 25})
    for tier, pct in TIER_DISCOUNT.items():
        put_rule('TIER', tier, {'discountPercent': pct})
    put_rule('SETTINGS', 'general', {'settings': SETTINGS})

    kits = {k['name']: k for k in call('GET', f'{API}/kits')}
    for kit in KITS:
        have = kits.get(kit['name'])
        if have is None:
            print(f'  kit      + {kit["name"]} ({", ".join(kit["packageCodes"])})')
            if LIVE:
                have = call('POST', f'{API}/kits', {'name': kit['name'], 'description': kit['description'],
                                                     'packageCodes': kit['packageCodes'], 'active': True,
                                                     'printCredit': kit['printCredit']})
        else:
            pc, want = have.get('printCredit') or {}, kit['printCredit']
            if (float(pc.get('amount') or 0), pc.get('cadence'), pc.get('expiresMonths')) != \
                    (float(want['amount']), want['cadence'], want['expiresMonths']):
                print(f'  kit      ~ {kit["name"]} print credit {want["amount"]} {want["currency"]} {want["cadence"]}')
                if LIVE:
                    call('PUT', f'{API}/kits/{have["id"]}', {'printCredit': want})
        have_items = {(i['templateName'], i['kind'], tuple(sorted(i.get('sectorTags') or []))): i
                      for i in (have or {}).get('items', [])}
        for order, (name, kind, free, tags) in enumerate(kit['items'], start=1):
            item = have_items.get((name, kind, tuple(sorted(tags))))
            if item is not None:
                if kind == 'DRAFT' and (item.get('freeQty') or 0) != free:
                    print(f'  item     ~ {kit["name"]}: {name} free {item.get("freeQty") or 0} -> {free}')
                    if LIVE:
                        call('PUT', f'{API}/kits/{have["id"]}/items/{item["id"]}', {'freeQty': free})
                continue
            print(f'  item     + {kit["name"]}: {kind:7} {name}{" " + str(tags) if tags else ""}')
            if LIVE:
                call('POST', f'{API}/kits/{have["id"]}/items', {
                    'templateId': ids[name], 'kind': kind, 'freeQty': free, 'sectorTags': tags, 'sortOrder': order})
    print('done' if LIVE else 'dry run only, nothing written (add --live to write)')


main()
