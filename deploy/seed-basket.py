"""Seeds the basket: the `basket` widget in the header of the client app shell, and a /live/checkout
PageFlow with one page holding `basketCheckout`.

The basket button joins the shell widgets (header slot, right after the notification bell) of every
APP_SHELL flow seed-app-shell-flows.py owns: home, shop, orders, inbox, team and settings, so the count
badge shows on every page. /live/checkout is its own APP_SHELL flow with the same shell (the shell
comes from seed-app-shell-flows.py's shell_plan, so the two never drift) plus the basket button.

Usage:
  ADMIN_USER=... ADMIN_PASS=... GENESIS_API_KEY=... python3 deploy/seed-basket.py https://www.genesisbrands.ai [--live]

Dry run by default: prints the plan, writes nothing. Idempotent: a flow that already has the basket
shell widget is left alone (its checkoutUrl is set if it differs), an existing /live/checkout keeps its
widgets and only gets the ones that are missing. Installed widgets only: an app without the `basket` /
`basketCheckout` widget types (the seed reads /api/admin/widget-types) is skipped with a note.
"""
import importlib.util
import json
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))

CHECKOUT_URL = '/live/checkout'
SHELL_FLOWS = ('home', 'shop', 'orders', 'inbox', 'team', 'settings')
BASKET_SHELL = ('header', 'basket', 'Basket', {'checkoutUrl': CHECKOUT_URL, 'productsUrl': '/live/home'})
CHECKOUT_WIDGET = ('main', 'basketCheckout', 'Checkout',
                   {'ordersUrl': '/live/orders', 'productsUrl': '/live/home', 'basketUrl': '/live/home'})
FIELDS = ('slotKey', 'widgetType', 'label', 'config')


def _shell_module():
    path = os.path.join(os.path.dirname(__file__), 'seed-app-shell-flows.py')
    spec = importlib.util.spec_from_file_location('seed_app_shell_flows', path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def header_order(current, basket_row):
    """Pure: the header shell widgets (dicts with widgetType) in the order wanted, the basket right
    after the notification bell (before the account menu), else last. Returns the list of widgetTypes."""
    kinds = [w['widgetType'] for w in sorted(current, key=lambda w: w.get('orderInSlot', 0)) if w['widgetType'] != 'basket']
    at = kinds.index('notificationBell') + 1 if 'notificationBell' in kinds else len(kinds)
    return kinds[:at] + ['basket'] + kinds[at:]


def main():
    from _flow_seed_common import Admin
    live = '--live' in sys.argv[2:]
    admin = Admin(sys.argv[1])
    call = admin.call
    shell = _shell_module()
    flows = admin.flows()
    by_slug = {f['slug']: f for f in flows}
    types = call('GET', '/api/admin/widget-types')
    installed = {t['widgetType'] for t in types} if isinstance(types, list) and types else None
    if installed is not None and 'basket' not in installed:
        print('This app does not have the basket widget; nothing to seed.')
        return

    def do(method, path, body=None):
        print(('  ' if live else '  DRY RUN: would ') + f'{method} {path}')
        return call(method, path, body) if live else {'id': 'dry'}

    def shell_body(w, order=None):
        body = {'slotKey': w['slotKey'], 'widgetType': w['widgetType'], 'label': w['label'],
                'configJson': json.dumps(w['config'])}
        if order is not None:
            body['orderInSlot'] = order
        return body

    basket_row = dict(zip(FIELDS, BASKET_SHELL))

    def ensure_basket_shell(flow_id, name):
        """Adds the basket to the flow's shell (or fixes its checkoutUrl) and puts it after the bell."""
        current = call('GET', f'/api/admin/page-flows/{flow_id}/shell-widgets') if flow_id != 'dry' else []
        have = next((w for w in current if (w['slotKey'], w['widgetType']) == ('header', 'basket')), None)
        if have:
            try:
                conf = json.loads(have.get('configJson') or '{}')
            except ValueError:
                conf = {}
            if conf.get('checkoutUrl') != CHECKOUT_URL:
                do('PUT', f"/api/admin/page-flows/{flow_id}/shell-widgets/{have['id']}", {
                    'slotKey': 'header', 'orderInSlot': have.get('orderInSlot', 0), 'label': have.get('label'),
                    'configJson': json.dumps({**conf, 'checkoutUrl': CHECKOUT_URL})})
            else:
                print(f'  /live/{name}: basket is already in the shell.')
        else:
            do('POST', f'/api/admin/page-flows/{flow_id}/shell-widgets', shell_body(basket_row))
        if not live:
            return
        header = [w for w in call('GET', f'/api/admin/page-flows/{flow_id}/shell-widgets') if w['slotKey'] == 'header']
        want = header_order(header, basket_row)
        by_type = {w['widgetType']: w for w in header}
        for i, kind in enumerate(want):
            cur = by_type.get(kind)
            if cur and cur.get('orderInSlot') != i:
                do('PUT', f"/api/admin/page-flows/{flow_id}/shell-widgets/{cur['id']}", {
                    'slotKey': 'header', 'orderInSlot': i, 'label': cur.get('label'),
                    'configJson': cur.get('configJson') or '{}'})

    print('Basket in the app shell header:')
    for slug in SHELL_FLOWS:
        flow = by_slug.get(slug)
        if not flow:
            print(f'  /live/{slug} does not exist here, skipped.')
            continue
        ensure_basket_shell(flow['id'], slug)

    print('\n/live/checkout:')
    if installed is not None and 'basketCheckout' not in installed:
        print('  This app does not have the basketCheckout widget, skipped.')
    else:
        existing = by_slug.get('checkout')
        w = dict(zip(FIELDS, CHECKOUT_WIDGET))
        if existing:
            d = admin.detail(existing['id'])
            pages = d.get('pages', [])
            page = next((x for x in pages if x['id'] == d['flow'].get('startPageId')), pages[0]) if pages else None
            if page is None:
                print('  /live/checkout has no pages, fix it in the admin.')
            else:
                if page.get('layoutKey') != shell.LAYOUT:
                    do('PUT', f"/api/admin/pages/{page['id']}/layout", {'layoutKey': shell.LAYOUT})
                if not any(x['widgetType'] == w['widgetType'] for x in d.get('widgets', [])):
                    do('POST', f"/api/admin/pages/{page['id']}/widgets", {
                        'slotKey': w['slotKey'], 'widgetType': w['widgetType'], 'label': w['label'],
                        'configJson': json.dumps(w['config'])})
                ensure_basket_shell(existing['id'], 'checkout')
                if live:
                    admin.finish(existing['id'], page['id'], flows, True)
        else:
            flow = do('POST', '/api/admin/page-flows', {'name': 'Checkout', 'slug': 'checkout'})
            page = do('POST', f'/api/admin/page-flows/{flow["id"]}/pages', {'name': 'Checkout'})
            do('PUT', f'/api/admin/pages/{page["id"]}', {
                'name': 'Checkout', 'requiresAuth': True, 'errorPage': False, 'endPage': False, 'bordered': False})
            do('PUT', f'/api/admin/pages/{page["id"]}/layout', {'layoutKey': shell.LAYOUT})
            for row in shell.shell_plan(installed):
                do('POST', f'/api/admin/page-flows/{flow["id"]}/shell-widgets', shell_body(row))
            ensure_basket_shell(flow['id'], 'checkout')
            do('POST', f'/api/admin/pages/{page["id"]}/widgets', {
                'slotKey': w['slotKey'], 'widgetType': w['widgetType'], 'label': w['label'],
                'configJson': json.dumps(w['config'])})
            if live:
                admin.finish(flow['id'], page['id'], flows, True)
            else:
                print('  DRY RUN: would finish the flow (next ends it, start page, live)')
    print('Done.' if live else 'Dry run complete. Pass --live to apply.')


if __name__ == '__main__':
    main()
