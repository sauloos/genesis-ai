"""Rewrites the package and plan descriptions and bullet points to match the compare tables
(packages/plans revamp, 2026-12-01). It drops the "Brand playbook" bullets (the Playbook is internal)
and the stale "$39/$79/$149 a month" descriptions. Prices, grant keys and active flags are untouched.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/update-package-copy.py https://www.genesisbrands.ai [--live]

Dry run by default: prints each change. Options are matched by grant key across all products.
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
from _flow_seed_common import Admin  # noqa: E402

argv = sys.argv[1:]
if not argv or argv[0].startswith('--'):
    print(__doc__)
    sys.exit(2)
LIVE = '--live' in argv
admin = Admin(argv[0])
call = admin.call

COPY = {
    'package.basic': ('The brand direction you choose, finished and ready to use.',
                      ['The brand direction you choose', 'Logo files, colours and fonts', 'Brand book PDF',
                       'Designs for your business, ready to order']),
    'package.medium': ('All three brand directions, so you can change your mind.',
                       ['All three brand directions', 'Logo files, colours, fonts and a brand book for each',
                        'Switch your main direction up to 2 times', 'More designs ready to order, and a printed brand book']),
    'package.high': ('All three directions, and every product in the shop designed for you.',
                     ['All three brand directions', 'Switch your main direction any time',
                      'Every product in the shop designed for you', 'More free items, and print credit']),
    'plan.starter': ('For a brand that changes now and then.',
                     ['Ask the Consultant about your brand', 'A few improvements and new designs each month',
                      'Monthly print credit']),
    'plan.growth': ('For a brand that posts and prints every month.',
                    ['Everything in Starter', 'More improvements and new designs each month',
                     'A larger monthly print credit']),
    'plan.pro': ('For a busy brand with a steady flow of new work.',
                 ['Everything in Growth', 'The most improvements and new designs',
                  'The largest monthly print credit']),
}

changed = 0
for product in call('GET', '/api/products'):
    detail = call('GET', f'/api/products/{product["id"]}') or {}
    for o in detail.get('options', []):
        want = COPY.get(o.get('grantKey'))
        if want is None or product['name'] == 'Unlock all directions':
            continue
        desc, features = want
        try:
            have_features = json.loads(o.get('featuresJson') or '[]')
        except ValueError:
            have_features = None
        if o.get('description') == desc and have_features == features:
            continue
        changed += 1
        print(f'{"" if LIVE else "DRY RUN: would update "}{product["name"]} / {o["name"]} ({o["grantKey"]})')
        print(f'    description: {o.get("description")!r} -> {desc!r}')
        print(f'    bullets:     {have_features} -> {features}')
        if LIVE:
            call('PUT', f'/api/products/{product["id"]}/options/{o["id"]}', {
                'name': o['name'], 'description': desc, 'priceCents': o['priceCents'], 'currency': o['currency'],
                'billingInterval': o.get('billingInterval'), 'featuresJson': json.dumps(features),
                'active': o['active'], 'grantKey': o.get('grantKey'),
                'honeymoonTierKey': o.get('honeymoonTierKey'), 'honeymoonDays': o.get('honeymoonDays') or 0})
print(f'{changed} option(s) {"updated" if LIVE else "to update"}.')
