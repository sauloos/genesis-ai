"""Creates the client journey PageFlow in its agreed order (journey revamp, slice 4):

  Account (sign up / sign in)  ->  Questionnaire  ->  Your logo  ->  Your directions (making progress,
  then all three together, choose or "Decide later")  ->  Package  ->  Plan  ->  Payment  ->  Paid  ->  Home

  - Package and Plan are compare tables: packages against what the client owns, plans against the plan the
    package includes for its first days (with the timeline and a "No plan" column). An existing flow is
    split in place by deploy/split-journey-plan-page.py.

  - "Decide later" on the directions page goes to /live/home through a small Later page.
  - Package shows an order summary (chosen direction, package, price); Payment lists the same plus the total.
  - Paid is the flow's end page: a success card, then /live/home?welcome=1 (the brandSnapshot `welcome`
    option shows the first-visit line there).
  - No logout widget on these pages, and Consultant is not part of the journey.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... \\
    python3 deploy/seed-journey-flow.py https://www.genesisbrands.ai [--slug journey] [--live] [--publish]
         [--questionnaire-title "Purpose Playbook discovery"] [--product-name "Brand Package"]

DRY RUN BY DEFAULT: prints what it would do and checks the questionnaire, the product and its two
prices ($229 Essential, $449 Professional) without writing anything. Pass --live to write.

Safe by construction: it only ever CREATES a flow. If a flow with the slug already exists it stops and
changes nothing (there is no --replace). The new flow is not live unless --publish is passed. To roll
it out beside the current /get-started, seed it under another slug (the default, "journey"), walk it
in the admin Simulate preview and on /live/journey, then retire the old flow in the admin.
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


def opt(name, default):
    return argv[argv.index(name) + 1] if name in argv and argv.index(name) + 1 < len(argv) else default


LIVE = '--live' in argv
PUBLISH = '--publish' in argv
SLUG = opt('--slug', 'journey')
Q_TITLE = opt('--questionnaire-title', 'Purpose Playbook discovery')
PRODUCT_NAME = opt('--product-name', 'Brand Package')
SUPPORT_NAME = opt('--support-product-name', 'Subscription')
PRICES = {'package.basic': 22900, 'package.medium': 44900}  # Essential, Professional (cents)

admin = Admin(argv[0])
call = admin.call


def say(msg):
    print(('' if LIVE else 'DRY RUN: would ') + msg)


if any(f['slug'] == SLUG for f in admin.flows()):
    print(f'A "{SLUG}" flow already exists, nothing to do (this script never replaces a flow).')
    sys.exit(0)

questionnaires = [q for q in call('GET', '/api/questionnaires') if q['title'] == Q_TITLE]
if len(questionnaires) != 1:
    sys.exit(f'Expected exactly one questionnaire titled "{Q_TITLE}", found {len(questionnaires)}. '
             f'Pass --questionnaire-title.')
questionnaire = questionnaires[0]

products = [p for p in call('GET', '/api/products') if p['name'] == PRODUCT_NAME]
if len(products) != 1:
    sys.exit(f'Expected exactly one product named "{PRODUCT_NAME}", found {len(products)}. Pass --product-name.')
product = products[0]
options = (call('GET', f'/api/products/{product["id"]}') or {}).get('options', [])
for key, cents in PRICES.items():
    o = next((o for o in options if o.get('grantKey') == key and o.get('active')), None)
    if o is None:
        print(f'WARNING: no active option with grant key {key} on "{PRODUCT_NAME}".')
    elif o['priceCents'] != cents:
        print(f'WARNING: {o["name"]} ({key}) costs {o["priceCents"] / 100:.2f}, the journey assumes {cents / 100:.2f}. '
              f'Fix it with deploy/update-prices.py or the products admin; this script does not change prices.')

PAGES = [
    ('Account', False, 'login', 'Sign up or sign in',
     {'initialTab': 'signup', 'redirectToNextParam': False, 'googleEnabled': True}),
    ('Questionnaire', True, 'questionnaire', 'Questionnaire',
     {'questionnaireId': questionnaire['id'], 'readBack': True, 'help': True, 'reviewBeforeSubmit': False,
      'railLogo': True, 'railLogoAlt': 'Genesis', 'railTitle': 'Tell us about your brand',
      'railNoteTitle': 'What happens next',
      'railNote': 'Genesis turns your answers into three brand directions for you to compare. It takes about '
                  '30 minutes, and we email you when they are ready.'}),
    ('Your logo', True, 'logoAssessment', 'Logo assessment',
     {'eyebrow': 'Brand journey', 'heading': 'Your logo'}),
    ('Your directions', True, 'brandResults', 'Brand results', {}),
    ('Package', True, 'productOptions', 'Packages',
     {'productId': product['id'], 'heading': 'Choose your package', 'required': 'true', 'layout': 'compare',
      'compareAgainst': 'owned', 'recommendedKey': 'package.medium', 'showSummary': 'true'}),
    ('Payment', True, 'payment', 'Payment',
     {'heading': 'Review and pay', 'buttonLabel': 'Pay now', 'showChosen': 'true', 'successSeconds': '2'}),
    ('Paid', True, 'redirect', 'Paid',
     {'targetUrl': '/live/home?welcome=1', 'heading': 'Payment complete',
      'message': 'Your brand is yours. We are taking you to your home page.', 'buttonLabel': 'Go to my brand',
      'delaySeconds': '5'}),
    ('Later', True, 'redirect', 'Decide later', {'targetUrl': '/live/home'}),
]
SUPPORT = next((p for p in call('GET', '/api/products')
                if p['name'] == SUPPORT_NAME and p.get('active') and p.get('type') == 'RECURRING'), None)
if SUPPORT is None:
    print(f'WARNING: no active recurring product named "{SUPPORT_NAME}"; there will be no Plan page.')
else:
    # Plan page: compared against the plan the package includes for its first days, with "No plan".
    PAGES.insert(5, ('Plan', True, 'productOptions', 'Support plans',
                     {'productId': SUPPORT['id'], 'heading': 'Add ongoing support', 'layout': 'compare',
                      'compareAgainst': 'honeymoon', 'timeline': 'true', 'noneLabel': 'No plan',
                      'noneDescription': 'Just the package', 'recommendedKey': 'plan.growth'}))
# The Questionnaire and Your logo pages have no heading: each widget's own panel carries its eyebrow and title.
HEADINGS = {'Account': 'Create your account',
            'Your directions': 'Your brand directions', 'Package': 'Choose your package',
            'Plan': 'Keep your brand growing', 'Payment': 'Complete your purchase'}
# The page after Package: the Plan page when there is one.
AFTER_PACKAGE = 'Plan' if SUPPORT else 'Payment'


def header(heading):
    return {'contentMode': 'header', 'heading': heading, 'body': '', 'label': 'Brand Journey', 'html': '',
            'imageUrl': '', 'imageAlt': '', 'htmlFileUrl': '', 'widthMode': 'auto', 'width': '',
            'heightMode': 'auto', 'height': ''}


for name, _, wtype, _, cfg in PAGES:
    say(f'add page "{name}"{" with a heading" if name in HEADINGS else ""} and a {wtype} widget {json.dumps(cfg)}')
say('add an accountMenu (email notice) to the Questionnaire page')
say(f'add continue buttons, wire Package -> {AFTER_PACKAGE}{" -> Payment" if SUPPORT else ""}, '
    f'set Paid as the end page, set the start page')
say(f'{"publish" if PUBLISH else "leave not live"} /live/{SLUG}')
if not LIVE:
    print('Dry run complete. Pass --live to apply.')
    sys.exit(0)

flow = call('POST', '/api/admin/page-flows', {'name': 'Client journey', 'slug': SLUG})
fid = flow['id']
pages = {}
for name, auth, wtype, label, cfg in PAGES:
    p = call('POST', f'/api/admin/page-flows/{fid}/pages', {'name': name})
    call('PUT', f'/api/admin/pages/{p["id"]}',
         {'name': name, 'requiresAuth': auth, 'errorPage': False, 'endPage': name == 'Paid', 'bordered': True})
    # Wide pages: the three directions side by side (a narrow page swipes), and the questionnaire's
    # parts rail and the logo page's panel, which only show at 760px or more.
    if name in ('Your directions', 'Questionnaire', 'Your logo'):
        call('PUT', f'/api/admin/pages/{p["id"]}/layout', {'layoutKey': 'WIDE_SINGLE_COLUMN'})
    if name in HEADINGS:
        call('POST', f'/api/admin/pages/{p["id"]}/widgets',
             {'slotKey': 'main', 'widgetType': 'content', 'label': 'Heading',
              'configJson': json.dumps(header(HEADINGS[name]))})
    call('POST', f'/api/admin/pages/{p["id"]}/widgets',
         {'slotKey': 'main', 'widgetType': wtype, 'label': label, 'configJson': json.dumps(cfg)})
    pages[name] = p
call('POST', f'/api/admin/pages/{pages["Questionnaire"]["id"]}/widgets',
     {'slotKey': 'main', 'widgetType': 'accountMenu', 'label': 'Account',
      'configJson': json.dumps({'showEmailNotice': True})})
for src, label in [('Package', 'Continue' if SUPPORT else 'Continue to payment')] + \
        ([('Plan', 'Continue to payment')] if SUPPORT else []):
    call('POST', f'/api/admin/pages/{pages[src]["id"]}/widgets',
         {'slotKey': 'main', 'widgetType': 'button', 'label': 'Continue',
          'configJson': json.dumps({'label': label, 'action': 'next', 'align': 'right'})})


def to(src, key, dst):
    body = ({'outcomeKey': key, 'targetKind': 'FLOW_END', 'targetPageId': None} if dst is None
            else {'outcomeKey': key, 'targetKind': 'PAGE', 'targetPageId': pages[dst]['id']})
    call('PUT', f'/api/admin/pages/{pages[src]["id"]}/transitions', body)


to('Account', 'next', 'Questionnaire')
to('Questionnaire', 'next', 'Your logo')
to('Your logo', 'next', 'Your directions')
to('Your directions', 'next', 'Package')
to('Your directions', 'later', 'Later')
to('Package', 'next', AFTER_PACKAGE)
if SUPPORT:
    to('Plan', 'next', 'Payment')
to('Payment', 'next', None)
call('PUT', f'/api/admin/page-flows/{fid}/start', {'startPageId': pages['Account']['id']})
call('PUT', f'/api/admin/page-flows/{fid}/end', {'endAction': 'END_PAGE', 'endPageId': pages['Paid']['id']})
if PUBLISH:
    call('PUT', f'/api/admin/page-flows/{fid}/live')
print(f'Created {admin.base}/live/{SLUG} ({fid}){" live" if PUBLISH else " (not live yet)"}')
