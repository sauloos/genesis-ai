"""Seeds the five APP_SHELL client pages: /live/home, /live/deliverables, /live/inbox, /live/team,
/live/settings, and makes /live/dashboard forward to /live/home.

Every page uses layoutKey APP_SHELL. The shell is set once per flow (flow shell widgets, admin API
/api/admin/page-flows/{id}/shell-widgets), not on each page: header = appHeader, consultantDock,
notificationBell, accountMenu; nav = appNav (defaults match os/widgets/appNav). The runtime merges them into
every page of the flow. Each of the five pages is its own flow (own slug), so each flow gets the same shell;
a flow with several pages would need it only once. Main widgets differ per page (see build_plan).

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-app-shell-flows.py https://www.genesisbrands.ai [--live]

Dry run by default: prints the plan, writes nothing. Idempotent: an existing flow keeps its widgets;
only the APP_SHELL layout, shell widgets and page widgets whose (slot, type) is missing are added, the
per-page header/nav copies an earlier version of this script created are removed (same slot and type as a
shell widget), and the flow is finished (start page, live) when that was never done.

Dashboard redirect: a `redirect` widget (targetUrl /live/home) is added to the main slot of the
/live/dashboard start page. Its pages and widgets stay, so removing that one widget restores the
old dashboard. With other widgets on the page the redirect waits about 1.5s (redirect widget rule).
consultantDock answers appHeader's Ask button and opens the chat in a drawer, so askUrl stays empty.
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))

LAYOUT = 'APP_SHELL'
ASK_URL = ''  # the consultantDock widget handles Ask
SHELL_SLOTS = ('header', 'nav', 'aside')
SHELL = [
    ('header', 'appHeader', 'App header', {'showAsk': True, 'askUrl': ASK_URL}),
    ('header', 'consultantDock', 'Consultant dock', {}),
    ('header', 'notificationBell', 'Notifications', {'placement': 'inline', 'inboxUrl': '/live/inbox'}),
    ('header', 'accountMenu', 'Account menu', {'placement': 'inline'}),
    ('nav', 'appNav', 'Navigation', {}),
]
REDIRECT = ('main', 'redirect', 'Moved to Home', {'targetUrl': '/live/home'})
FIELDS = ('slotKey', 'widgetType', 'label', 'config')
MY_PRODUCTS_CFG = {'title': 'My products', 'catalogueUrl': '/live/deliverables', 'ordersUrl': '/live/orders'}
# Config keys forced onto a widget that already exists (merged over its current config), by widget type.
ENSURE = {
    'myProducts': MY_PRODUCTS_CFG,
    'dashboardCatalog': {'myProductsUrl': '/live/home'},
}


def build_plan(dashboard_cfg=None):
    """Pure: returns [{slug, name, widgets: [{slotKey, widgetType, label, config}]}].
    dashboard_cfg maps a widget type to the config dict currently used on /live/dashboard."""
    cfg = dashboard_cfg or {}
    pages = [
        ('home', 'Home', [
            ('main', 'journeyProgress', 'Journey progress', {'hideWhenDelivered': True}),
            # Shown only while a direction is still to be chosen; also opens the chooser drawer.
            ('main', 'variantChooser', 'Pick your brand', {
                'mode': 'inline', 'afterChooseUrl': '/live/deliverables', 'heading': 'Pick your brand',
                'intro': 'Your directions are ready. Compare them, look inside, then choose the one '
                         'that feels like you. Everything we make next follows it.'}),
            ('main', 'nextSteps', 'Next steps', {}),
            ('main', 'brandSnapshot', 'Your brand', {}),
            # The shelf "Make it mine" / "Open yours" land on; the catalogue lives on /live/deliverables.
            ('main', 'myProducts', 'My products', dict(MY_PRODUCTS_CFG)),
        ]),
        ('deliverables', 'Deliverables', [
            ('main', 'dashboardAssets', 'Brand kit', cfg.get('dashboardAssets', {})),
            ('main', 'dashboardCatalog', 'Templates', cfg.get('dashboardCatalog', {})),
        ]),
        ('inbox', 'Inbox', [
            ('main', 'agentInbox', 'Inbox', {}),
        ]),
        ('team', 'Your team', [
            ('main', 'dashboardAgents', 'Agents', cfg.get('dashboardAgents', {})),
            ('main', 'agentSubscriptions', 'My agents', {}),
        ]),
        ('settings', 'Settings', [
            ('main', 'accountSettings', 'Account settings', {}),
            ('main', 'shippingAddresses', 'Shipping addresses', {}),
            ('main', 'channelConnections', 'Social accounts', {}),
        ]),
    ]
    return [{'slug': s, 'name': n, 'widgets': [
                 dict(zip(FIELDS, w), ensure=ENSURE.get(w[1], {})) for w in extra]}
            for s, n, extra in pages]


def shell_plan():
    """Pure: the flow shell widgets, the same for every flow."""
    return [dict(zip(FIELDS, w)) for w in SHELL]


def describe(plan):
    lines = []
    for p in plan:
        lines.append(f"/live/{p['slug']} ({p['name']}, {LAYOUT}, requiresAuth)")
        for w in shell_plan():
            lines.append(f"    shell {w['slotKey']:<7} {w['widgetType']:<20} {json.dumps(w['config'])}")
        for w in p['widgets']:
            lines.append(f"    {w['slotKey']:<7} {w['widgetType']:<20} {json.dumps(w['config'])}")
    lines.append(f"/live/dashboard: add {REDIRECT[1]} {json.dumps(REDIRECT[3])} to main of its start page")
    return '\n'.join(lines)


def main():
    from _flow_seed_common import Admin
    live = '--live' in sys.argv[2:]
    admin = Admin(sys.argv[1])
    call = admin.call
    flows = admin.flows()
    by_slug = {f['slug']: f for f in flows}

    dash = next((f for f in flows if f['slug'] == 'dashboard' and f.get('rootPrefix') is None), None)
    dash_cfg = {}
    if dash and dash.get('startPageId'):
        for w in call('GET', f'/api/admin/pages/{dash["startPageId"]}/widgets'):
            try:
                dash_cfg.setdefault(w['widgetType'], json.loads(w.get('configJson') or '{}'))
            except ValueError:
                pass
    plan = build_plan(dash_cfg)
    print(describe(plan))
    print()

    def do(method, path, body=None):
        print(('  ' if live else '  DRY RUN: would ') + f'{method} {path}')
        return call(method, path, body) if live else {'id': 'dry'}

    def add_widget(page_id, w):
        w = dict(w, config={**w['config'], **w.get('ensure', {})})
        return do('POST', f'/api/admin/pages/{page_id}/widgets', {
            'slotKey': w['slotKey'], 'widgetType': w['widgetType'], 'label': w['label'],
            'configJson': json.dumps(w['config'])})

    def add_shell(flow_id, w):
        return do('POST', f'/api/admin/page-flows/{flow_id}/shell-widgets', {
            'slotKey': w['slotKey'], 'widgetType': w['widgetType'], 'label': w['label'],
            'configJson': json.dumps(w['config'])})

    shell_keys = {(w['slotKey'], w['widgetType']) for w in shell_plan()}

    def reorder(page_id, planned):
        """A widget added to an existing page lands last; put the plan's widgets back in plan order
        (slot by slot), with any widgets an admin added after them in their existing order."""
        if not live:
            print('  DRY RUN: would reorder the page widgets to the plan order')
            return
        current = call('GET', f'/api/admin/pages/{page_id}/widgets')
        for slot in {w['slotKey'] for w in planned}:
            rank = {w['widgetType']: i for i, w in enumerate(x for x in planned if x['slotKey'] == slot)}
            in_slot = sorted((w for w in current if w['slotKey'] == slot), key=lambda w: w.get('orderInSlot', 0))
            ordered = sorted(in_slot, key=lambda w: (rank.get(w['widgetType'], len(rank)), in_slot.index(w)))
            for i, w in enumerate(ordered):
                if w.get('orderInSlot') != i:
                    do('PUT', f"/api/admin/pages/{page_id}/widgets/{w['id']}", {
                        'slotKey': slot, 'orderInSlot': i, 'label': w.get('label'),
                        'configJson': w.get('configJson') or '{}'})

    for p in plan:
        existing = by_slug.get(p['slug'])
        if existing:
            d = admin.detail(existing['id'])
            pages = d.get('pages', [])
            if not pages:
                print(f"/live/{p['slug']} has no pages, fix it in the admin.")
                continue
            page = next((x for x in pages if x['id'] == d['flow'].get('startPageId')), pages[0])
            if page.get('layoutKey') != LAYOUT:
                do('PUT', f"/api/admin/pages/{page['id']}/layout", {'layoutKey': LAYOUT})
            page_widgets = [w for w in d.get('widgets', []) if w.get('pageId', page['id']) == page['id']]
            for w in page_widgets:  # per-page header/nav copies from the old seed: the shell replaces them
                if (w['slotKey'], w['widgetType']) in shell_keys:
                    do('DELETE', f"/api/admin/pages/{page['id']}/widgets/{w['id']}")
            have = {(w['slotKey'], w['widgetType']) for w in page_widgets} - shell_keys
            have_shell = {(w['slotKey'], w['widgetType'])
                          for w in call('GET', f"/api/admin/page-flows/{existing['id']}/shell-widgets")}
            for w in shell_plan():
                if (w['slotKey'], w['widgetType']) not in have_shell:
                    add_shell(existing['id'], w)
            added = False
            for w in p['widgets']:
                if (w['slotKey'], w['widgetType']) not in have:
                    add_widget(page['id'], w)
                    added = True
                elif w.get('ensure'):
                    for cur in page_widgets:
                        if (cur['slotKey'], cur['widgetType']) != (w['slotKey'], w['widgetType']):
                            continue
                        try:
                            conf = json.loads(cur.get('configJson') or '{}')
                        except ValueError:
                            conf = {}
                        if any(conf.get(k) != v for k, v in w['ensure'].items()):
                            do('PUT', f"/api/admin/pages/{page['id']}/widgets/{cur['id']}", {
                                'slotKey': cur['slotKey'], 'orderInSlot': cur.get('orderInSlot', 0),
                                'label': cur.get('label'), 'configJson': json.dumps({**conf, **w['ensure']})})
            if added:
                reorder(page['id'], p['widgets'])
            if live:
                admin.finish(existing['id'], page['id'], flows, True)
            continue
        flow = do('POST', '/api/admin/page-flows', {'name': p['name'], 'slug': p['slug']})
        page = do('POST', f'/api/admin/page-flows/{flow["id"]}/pages', {'name': p['name']})
        do('PUT', f'/api/admin/pages/{page["id"]}', {
            'name': p['name'], 'requiresAuth': True, 'errorPage': False, 'endPage': False, 'bordered': False})
        do('PUT', f'/api/admin/pages/{page["id"]}/layout', {'layoutKey': LAYOUT})
        for w in shell_plan():
            add_shell(flow['id'], w)
        for w in p['widgets']:
            add_widget(page['id'], w)
        if live:
            admin.finish(flow['id'], page['id'], flows, True)
        else:
            print('  DRY RUN: would finish the flow (next ends it, start page, live)')

    if dash is None or not dash.get('startPageId'):
        print('No /live/dashboard flow, no redirect needed.')
    else:
        widgets = call('GET', f'/api/admin/pages/{dash["startPageId"]}/widgets')
        if any(w['widgetType'] == 'redirect' for w in widgets):
            print('/live/dashboard already redirects.')
        else:
            add_widget(dash['startPageId'], dict(zip(FIELDS, REDIRECT)))
    print('Done.' if live else 'Dry run complete. Pass --live to apply.')


if __name__ == '__main__':
    main()
