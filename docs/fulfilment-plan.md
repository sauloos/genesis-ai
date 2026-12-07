# Brand kit → print & merch → orders: build plan

Status: approved by the founder on 2026-11-29, build starting the same day. The UX and the
decisions are in the UX review artifact, section "From asset to order". This file is the
**contract** every build stream works from. When a stream needs to change a contract, it
records the change here.

## Principles (non-negotiable)

1. **Upgrade the existing pattern, never build an alien one.** If the widget, agent, theme or
   channel mechanism cannot express something, extend that mechanism in os/ (new ctx member, new
   CoreAgent default method, new Theme column) and document it in CLAUDE.md. Never write a
   one-off page, a hardcoded type list or a parallel registry.
2. **Every customer UI element is a widget**, mounted through `loader.js`. Customer pages are
   PageFlows seeded by `deploy/seed-*.py`. Admin pages follow the existing dashboard pages.
3. **Nothing hardcoded; all management through admin.** Templates, starter kits, markups, partner
   routing and agent settings live in the database and have admin pages. Each admin page is
   automatically a Platform-connector capability. Seed scripts provide starting data only.
4. **Core never imports tenant models.** The mechanism lives in os/, and tenant content comes in
   through SPIs or ports.
5. **Theme tokens only.** Widget CSS uses `--theme-*`, and agent views use `--av-*`.
6. **Inert until configured.** Partner credentials, Stripe Tax and ordering are off until
   explicitly enabled. Every feature flag defaults off in prod.
7. **Clients never see print partners.** They see our names, our prices and white-label
   shipping.

## Architecture upgrades (extend, don't replace)

### U1 — Theme variants (os/runtime `Theme`) — BUILT (stream T)
- New `Theme` columns: `kind` (`BASE` default / `CLIENT`; null reads as BASE), `baseThemeId`,
  `ownerRef` (opaque client reference, never a tenant model), `generatedAt`. For a CLIENT row,
  `version` holds a fingerprint of base theme + brand, used for staleness.
- Core SPI **`ClientBrandProvider.brandFor(clientUserId)`** returns `Optional<ClientBrand>`:
  `ClientBrand(name, tagline, List<Swatch(hex, role)> palette, headingFont, bodyFont, logoSvg,
  logoUrl, version)`. brands/app implements it as `EngagementClientBrandProvider` (the client's
  latest DONE engagement, chosen direction).
- `ThemeService.variantFor(clientRef)` creates the variant or refreshes it when stale;
  `ThemeService.regenerate(id)` forces it. `ThemeVariantBuilder` derives tokens (`--theme-accent`,
  `-link-color`, `-accent-muted`, `-accent-border`, `-input-border-focus`, `-text-primary`,
  `--theme-font-heading`, `--theme-font-body`) and falls back to the base token when WCAG AA fails
  (4.5:1 text, 3:1 focus ring, against the base `--theme-body-bg`). Fonts are imported only when
  listed in `themes-google-fonts.txt`.
- `GET /api/client/brand-theme.css` serves the variant for the signed-in client (empty 200 with no
  session or brand). Registered by `ClientBrandThemeConfiguration` when a provider exists and
  `genesis.themes.client-variants.enabled` is true (dev default true). `flow-runtime.html` links it
  after the theme CSS for flows on the active theme when a client session cookie exists.
- Admin: `GET /api/themes` lists BASE only; `?includeClient=true` (admin only) adds CLIENT rows.
  `POST /api/themes/{id}/regenerate` (admin only) and DELETE act on them. `activate()` rejects them.
  The themes page has a "Show client variants" toggle with read-only owner/base cards.
- The renderer and mockups (U4) take their brand tokens from the same variant, so customer pages
  and printed goods match. Not yet wired: the renderer reading `ClientBrand`/the variant.

### U2 — Widget host upgrades (loader.js / flow-runtime, additive ctx members)
- `ctx.panel.open({ title, mount(container) })` / `ctx.panel.close()`: a host-provided drawer
  (Variant C). It is a side sheet on desktop and full-screen on a phone. The host owns focus trap,
  Esc and the back gesture. A widget mounts *another widget* into it with
  `ctx.mountWidget(type, container, config)`, so the library opens the studio without importing
  it.
- `ctx.bus.emit(topic, payload)` / `ctx.bus.on(topic, fn)`: page-scoped events between widgets on
  the same page. Example: `asset.derived`, which makes `resource.updated` and `order.placed`
  refresh the library. Topics are strings, with no registry.
- Every host (flow-runtime, widget-preview) supplies both members. Simulate mode works through
  them unchanged.
- Document both in the CLAUDE.md mount-contract table.

### U3 — Agent SDK upgrades (os/agent-sdk `CoreAgent`)
- `default OutputMode outputMode()`: `SLOT | CREATE`, defaulting to SLOT for the existing
  agents. Today this exists only as prose. It becomes a declared method.
- `default List<String> producesAssetKinds()`: the asset kinds the agent makes (for example
  `business-card`, `letterhead`). The template gallery and the Consultant use it to find "which
  agent makes this". No list is kept anywhere else.
- `AgentCatalogConfig` gains a per-surface flag **`availableForConsultant`** (default off):
  - The agent is reachable by customers only through Consultant tools. Its card stays hidden
    because `availableForLiveView` is off.
  - It joins the existing gates. The new gate `requireAvailableForCustomerTools(agentId)` passes
    on liveView OR consultant.
  - Asset agents ship with playground on, consultant on and live view off.
  - Every agent stays individually configurable on the agents admin page: model, tokens, prompt,
    RAG and evaluator.

### U4 — Asset library and production (new `os/fulfilment`, java-library like os/publishing)
- **ClientAsset** (a table, not a record): id, clientRef, kind, label, formats[] (key, mime,
  storage key), previewKey, `derivedFrom` (asset id), `templateId`, `producedBy` (agentId), stage,
  createdAt.
- **ClientAssetStore** stores bytes through the existing Azure Blob/local storage service.
- `ClientWorkspaceProvider` items keep working. The library merges the provider's items with
  stored ClientAssets. `ClientWorkItem.Asset` gains optional `id`, `formats` and `derivedFrom`.
- **Layout engine** (`LayoutRenderer`): turns template spec + brand tokens + content JSON into
  HTML/SVG, then into a print PDF (with bleed, from the spec) and a PNG preview. It uses the
  Playwright already used by brand-book. Placement on merch is a transform of the design into the
  print area. Mockups composite the design onto the template's base image.
- **PrintTemplate** (admin-managed):
  - Identity and grouping: id, name, category, sectorTags[], active, digitalOnly.
  - Print spec: printSpec JSON (trim size, bleed, dpi, print areas, colour mode).
  - Options and art: optionsSchema JSON (sizes, stock, colours, quantity tiers), mockup images.
  - Production: producedBy agentId; partner SKU mapping per partner id.
- **ClientResource**: id, clientRef, assetId (the derived asset), templateId, options JSON,
  status `DRAFT → PROOF_READY → APPROVED → ORDERED`, proofApprovedAt.
- **Pricing engine** (admin-managed data):
  - Per category: markup %, handling fee, minimum gross margin, rush %, volume tiers.
  - Per subscription tier: discount %.
  - `quote(resource, qty, country)` returns a `Quote { id, expiresAt (30 min), lines, shipping,
    tax, total, currency }`.
  - Partner cost is never part of the client DTO.
- **Starter kits** (admin-managed): `StarterKit { id, name, description, active, packageCodes[],
  items[] }`. Each item is `{ templateId, agentId?, kind: DIGITAL|DRAFT, perk: { freeQty } ,
  sectorTags[] }`.
  - The core port `StarterKitTrigger` signals that a client got a package. brands/app fires it
    when an engagement is delivered.
  - The core port `StarterKitSelector` filters items by sector. brands/app implements it from
    the playbook. The fallback is all items.
  - Applying a kit runs the asset agents for each DIGITAL item. For each DRAFT item it creates a
    DRAFT resource with a mockup.

### U5 — Print partners (new `os/print-sdk` + `os/print-partners/<id>`, exactly like channels)
- SPI `PrintPartner`:
  - Identity: `partnerId()`, `displayName()` (admin-only).
  - Capability: `supports(templateSku, country)`.
  - Orders: `quote(...)` (cost), `submit(order)`, `status(ref)`, `cancel(ref)`.
  - Updates: `parseWebhook(headers, body)`.
- **PrintRouter** (os/fulfilment) picks a partner for each line by admin routing rules (category →
  ordered partner list, per country). It falls back by capability and cost.
- **PrintOrder** + lines, ship-to address (**ShippingAddress** per client), status
  `ORDERED → SENT_TO_PARTNER → IN_PRODUCTION → SHIPPED → DELIVERED | CANCELLED`, and tracking.
- Ordering rules:
  - A one-hour hold before submission. This is the cancel window, and a confirmation email goes
    out.
  - Idempotency key per order.
  - Payment through the existing `PaymentService`, as a one-time Stripe charge, or off-session
    with a saved card.
- Partner modules, each inert until `genesis.print-partners.<id>.*` credentials are set:
  - Launch: `gelato`, `cloudprinter`.
  - Later: `printful`, `lulu`, `wttb`.
  - Each has a sandbox mode.
- Admin page `/dashboard/print-partners` shows the adopted modules, credential status, routing
  rules and recent partner calls.

**U5 as built (stream R, 2026-11-29)** — branch `feat/fulfilment-partners`:
- **Routing** (`os/fulfilment`, `...fulfilment.routing`): `DefaultPrintRouter` (the `PrintRouter` bean), `PartnerRouteResolver` (pure rule
  resolution: most specific tier wins, category+country, category, country, catch-all; lower `priority` first inside a tier),
  `PartnerSkus` (reads `partnerSkusJson`). With no rule, any configured partner whose `supports(sku, country)` passes is used, ranked by
  quoted cost then lead time. `PrintRouter.candidates(template, country, sample)` is the ranked variant.
- **Orders** (`...fulfilment.orders`):
  - `PrintOrderService`: `place(clientRef, quoteId, proofApproved, idempotencyKey, shippingAddressId)`; client and admin cancel; held-order
    submission, one partner order per line (key `<orderKey>:<lineId>`), retry with backoff (`2^n` minutes, cap 60, `max-attempts`);
    status poll and webhook apply. `submittedAt` is the claim that stops two replicas, or a cancel and a submit, both winning
    (`PrintOrderRepository.claimForSubmit`).
  - `PrintOrderScheduler`, `OrderStatusRollup`, `OrderNotifier` (Spring Mail, inert without `spring.mail.host` and
    `genesis.fulfilment.notify.from`).
  - Ports: `PaymentGateway` (default `PaymentServiceGateway`), `SavedCardCharger` (**deferred**), `PrintFileLinks` (stream E implements).
  - `PricingService.findQuote(quoteId)` was added as a default method (empty); stream P must override it.
- **APIs**:
  - Client: `/api/client/orders` (GET list, POST place), `/api/client/orders/{id}` (GET), `/{id}/cancel`, `/{id}/reorder`
    (fresh quotes), and `/api/client/shipping-addresses` CRUD. No partner name, SKU or cost is ever returned.
  - Webhook: `POST /api/public/print-partners/{partnerId}/webhook` (exempt from the X-Api-Key; the module's `parseWebhook` verifies).
  - Admin: `/api/admin/fulfilment/partners`, `/settings`, `/routes` (CRUD), `/orders` (`?status=`), `/orders/{id}`,
    `/orders/{id}/cancel`, `/orders/{id}/retry`. Pages `/dashboard/print-partners` and `/dashboard/print-orders`.
- **Partner modules** `os/print-partners/gelato` and `cloudprinter` (`genesis.print-partners.<id>.{api-key,sandbox,base-url,webhook-secret}`),
  over the shared `PartnerHttp` seam in `os/print-sdk`. Every field mapping is marked `VERIFY against API docs`.
- **Config**: `genesis.fulfilment.order-hold` (default `PT1H`), `genesis.fulfilment.orders.{poll-ms,status-poll-ms,max-attempts}`,
  `genesis.fulfilment.notify.{from,orders-url}`.
- **Deferred**: off-session saved-card charging and refunds in TEST/LIVE (only MOCK mode orders today), translation of client option keys
  to each partner's attribute keys, a client activity-log entry (no log service exists), `PartnerQuote`-based partner cost on lines.

### Foundation as built (stream F, 2026-11-29): the contracts later streams build on

**U2 widget host** (`os/runtime/src/main/resources/static/widgets/`):
- `loader.js` exports `mountWidget(type, container, widget, ctx)` (unchanged signature) and
  `createPageServices()` → `{ bus: { emit(topic, payload), on(topic, fn) → unsubscribe },
  panel: { open({ title, mount(body) → cleanup?, onClose? }) → { close, body }, close(), isOpen() },
  dispose() }`.
- A host creates one page-services set per page: `flow-runtime.html` creates it per render
  generation and disposes it on page change; `widget-preview.html` creates one per preview.
  `mountWidget` fills in `ctx.bus` and `ctx.panel` from a document-wide fallback when a host
  leaves them out, and always adds `ctx.mountWidget(type, container, config)`.
- Child widgets mounted through `ctx.mountWidget` get the id `<parentId>:<type>:<n>` and slotKey
  `panel`. They share the parent's `simulate`, `page`, `session`, `saveContext`, `bus` and `panel`.
  Their `requireCompletion`/`complete` are no-ops, and their `onOutcome(key)`/`advance(key)` emit
  the bus topic **`widget.outcome`** with `{ type, key }` instead of moving the flow.
- The drawer DOM is `.gw-panel-root > .gw-panel-backdrop + .gw-panel[role=dialog][aria-modal]
  > .gw-panel-head (h2.gw-panel-title, button.gw-panel-close) + .gw-panel-body`. One drawer is open
  at a time. It traps focus, closes on Esc, the backdrop, the close button and the back gesture
  (it pushes a `{gwPanel}` history state), locks page scroll (`html.gw-panel-locked`) and returns
  focus on close. Styles are in **`/widgets/host.css`** (tokens only, loaded by `loadTokens()`):
  a side sheet `min(480px, 100%)` wide, full screen under 640px.

**U3 agent SDK** (`os/agent-sdk`, package `ai.genesisbrands.platform`):
- `enum OutputMode { SLOT, CREATE }`; `CoreAgent.outputMode()` defaults to SLOT;
  `CoreAgent.producesAssetKinds()` defaults to `List.of()`. Writer, Summarizer, RFP response and
  Research synthesis return CREATE (each run appends a generated document).
- `AgentCatalogConfig.availableForConsultant` (column `available_for_consultant`, default false),
  on `UpdateAgentConfigRequest`, `AgentCatalogEntry` (which also carries `outputMode` and
  `producesAssetKinds`) and the agents admin page ("Available to Consultant tools").
- `AgentCatalogService.isAvailableForCustomerTools(agentId)` /
  `requireAvailableForCustomerTools(agentId)` (404): live view OR consultant.
- Consultant paths use the new gate: `ConsultantRegenerationToolProvider`'s roster and tool calls,
  and `ConsultantThreadController` dispatch, through the new
  `AgentRegenerationService.Origin { LIVE, CONSULTANT }` argument. Live Dashboard regenerate and
  connector jobs keep `Origin.LIVE`, so the live-view gate.

**U4 `os/fulfilment`** (java-library, `compileOnly` on os/runtime, package
`ai.genesisbrands.fulfilment`, `api` on os/print-sdk):
- Entities (JSON columns TEXT, String ids, String status constants on the class), each with a
  `<Entity>Repository`: `ClientAsset` (`client_assets`, stages DRAFT/READY/ARCHIVED),
  `PrintTemplate` (`print_templates`, with `assetKind` matching `producesAssetKinds()`),
  `ClientResource` (`client_resources`), `PrintOrder` (`print_orders`, unique `idempotency_key`,
  `holdUntil`, `shipToJson` snapshot, `paymentRef`), `PrintOrderLine` (`print_order_lines`,
  admin-only partner fields), `ShippingAddress` (`shipping_addresses`), `StarterKit`
  (`starter_kits`) + `StarterKitItem` (`starter_kit_items`, kind DIGITAL/DRAFT, `freeQty`),
  `PricingRule` (`pricing_rules`, scope CATEGORY/TIER + `scopeKey`), `PartnerRoute`
  (`partner_routes`, category/country with `*` wildcards, ordered `partnerIdsJson`).
  Clients are an opaque `clientRef` (today the client user id).
- `ClientAssetStore` (@Service over `BlobStorageService`): keys
  `fulfilment/assets/<clientRef>/<assetId>/<formatKey>`; `put`, `get(clientRef, key)`,
  `delete(clientRef, key)` refuse a key outside the client's prefix. `ClientAssetStore.StoredFormat
  (key, mime, storageKey)` is the shape of `ClientAsset.formatsJson`.
- Interfaces, no implementations yet: `LayoutRenderer.render(RenderRequest(template, brandTokens,
  options, Format{HTML,PDF,PNG}, proof)) → Rendered(mime, bytes)`;
  `PricingService.quote(resource, qty, country) → Quote(id, expiresAt, lines: QuoteLine, shipping,
  tax, total, currency)`; `PrintRouter.candidates(template, country)` / `route(...)`;
  `StarterKitService.kitsFor(packageCode)` / `apply(clientRef, kitId)`; core port
  `StarterKitTrigger.packageGranted(clientRef, packageCode)` (tenant injects it as Optional);
  tenant SPI `StarterKitSelector.select(clientRef, kit, items)` with fallback
  `StarterKitSelector.ALL`.
- `ClientWorkItem.Asset` (os/runtime) gained optional `id`, `formats`
  (`List<ClientWorkItem.AssetFormat(key, mime, url)>`) and `derivedFrom`; the old 6-argument
  constructor still works.

### Commerce as built (stream P, 2026-11-29): templates, pricing, starter kits

All in `os/fulfilment`, packages `.templates`, `.pricing`, `.kits`, `.admin`. Every admin
endpoint requires admin credentials (`CommerceAdminGuard`: admin key or admin session, else 401)
and sits under `/api/admin/fulfilment/**`, so it is collected as a Platform operation unchanged.

**Additive entity columns** (schema `update`, nothing dropped): `PrintTemplate.baseCostJson`
(`base_cost_json`, per-currency unit cost estimate, admin only); `PricingRule` gained scope
`SETTINGS`, `handlingFeesJson`, `minMarginJson`, `settingsJson`. The older single `handlingFee`
and `currency` fields stay as a fallback when no per-currency map is set. New tables:
`print_quotes` (`PrintQuote`, holds partner id, unit cost and cost source, admin only) and
`starter_kit_applications` (`StarterKitApplication`, unique client + kit + item, status
`PENDING/DONE/FAILED`).

**Admin APIs**
- Templates `/api/admin/fulfilment/templates`: list (`category`, `includeInactive`), get, `POST`,
  `PUT /{id}` (partial), `DELETE`, `POST /{id}/active`, `POST /validate` (body as a template;
  returns `{errors[]}`), mockups `POST /{id}/mockups` (multipart `key`, `file`, optional
  `printArea`, `transform`; blob at `fulfilment/templates/<id>/mockups/<key>.<ext>`),
  `DELETE /{id}/mockups/{key}`, `GET /{id}/mockups/{key}/image`. JSON fields travel as real JSON.
  Failures are 400 `{message, errors[]}`. The `printSpec` / `optionsSchema` schemas are in the
  javadoc of `TemplateSpecValidator` (printSpec needs `trim {w,h,unit mm|in|px}`; `bleed`,
  `dpi` 72-1200, `colourMode` CMYK|RGB, `printAreas` with unique keys).
- Pricing `/api/admin/fulfilment/pricing`: `GET /rules`, `PUT|DELETE /rules/{scope}/{scopeKey}`
  with scope `CATEGORY` (markupPercent, handlingFees, minMargin, minGrossMarginPercent,
  rushPercent, volumeTiers; key `*` is the fallback), `TIER` (discountPercent) or `SETTINGS`
  (key `general`: `defaultCurrency`, `currencyByCountry`, `quoteTtlMinutes`, `estimatedShipping`);
  `POST /preview` (admin only: shows cost and margin).
- Kits `/api/admin/fulfilment/kits`: kit CRUD, `POST /{id}/active`, items under `/{id}/items`
  (`POST`, `PUT /{itemId}`, `DELETE /{itemId}`), `GET /{id}/preview?sector=`.

**PricingService** (`PricingServiceImpl`, maths in `PricingMath`):
unit = cost × (1 + category markup) × (1 - volume tier %) × (1 - client tier %) (× (1 + rush %)
when the resource options carry `"rush": true`). The line total is floored at cost + max(min
margin, min gross margin % of cost) minus handling, then rounded up to the next .00 or .50. The
quote shows one `shipping` figure, shipping at cost rounded up plus handling. Currency is
`currencyByCountry`, else GBP for GB, else USD. Cost comes from `PrintRouter` candidates and
`PrintPartner.quote` (injected as optional; partner SKU from the template's `partnerSkus`),
falling back to `baseCostJson` and `estimatedShipping`. Quotes are persisted with a 30 minute
expiry and never expose partner cost or identity. `fromPrice(template, currency)` gives the
"from" price for the gallery. Tax is the `TaxCalculator` bean (no-op default). The client's tier
comes from the optional `ClientTierResolver` port (no implementation yet, so no tier discount
applies until the tenant provides one).

**StarterKitService** (`StarterKitServiceImpl`): `kitsFor(packageCode)`; `apply(clientRef, kitId)`
and `applyForPackage(clientRef, packageCode)` run the `StarterKitSelector` (fallback `ALL`, it
can only narrow). DRAFT items create DRAFT `ClientResource`s. DIGITAL items are recorded as
`PENDING` applications and completed by the optional `KitAssetGenerator` port (stream E/K
adapts its asset generation to it; failures are retried on the next apply). Idempotent per client
+ kit + item. `StarterKitTriggerImpl` is the core listener: `packageGranted` runs
`applyForPackage` asynchronously and never throws. Nothing fires the trigger yet (stream K).

**Seed**: `deploy/seed-print-catalogue.py <base> [--live]` (dry run without `--live`) creates
about 45 templates, the category and tier rules, the settings, and the Launch kit
(`package.basic`) and Complete kit (`package.medium`). Idempotent, never overwrites existing
rules, values are starting data only.

**U5 `os/print-sdk`** (java-library, package `ai.genesisbrands.platform.print`):
- `PrintPartner`: `partnerId()`, `displayName()`, `configured()`, `sandbox()`,
  `supports(templateSku, country)`, `quote(PartnerOrder) → PartnerQuote`,
  `submit(PartnerOrder) → PartnerStatus` (idempotent on the key), `status(partnerRef)`,
  `cancel(partnerRef) → boolean`, `parseWebhook(headers, body) → Optional<PartnerStatus>`.
- Records `PartnerOrder(orderId, idempotencyKey, lines, shipTo, currency, shippingMethod)`,
  `PartnerOrderLine(lineId, sku, quantity, options, printFiles)`, `ShipTo(...)`,
  `PartnerQuote(..., LineCost)`, `PartnerStatus(partnerRef, State, tracking..., updatedAt)` with
  `State { RECEIVED, IN_PRODUCTION, SHIPPED, DELIVERED, CANCELLED, FAILED }`, and
  `PrintPartnerException(message, retryable)`.
- `settings.gradle` auto-includes every `os/print-partners/<id>` with a build.gradle (none yet).
  Both apps adopt `os:print-sdk` and `os:fulfilment`.

### Studio as built (stream S, 2026-11-29): resources, studio widgets, saved-card charge

- **`ResourceService` + `/api/client/resources`** (`os/fulfilment`, package `resources`). Every call
  is scoped to the signed-in client; another client's id is a 404. Status DRAFT, PROOF_READY,
  APPROVED, ORDERED.
  - `GET /`, `POST /` `{assetId, templateId}` (asset must be the client's, template active and not
    digital-only), `GET /{id}`, `PATCH /{id}` (options validated against the template's
    optionsSchema: size/stock/colour keys, quantity 1..100000, rush boolean, unknown keys 400;
    a change withdraws approval and drops stored proofs; 409 once ORDERED).
  - `GET /{id}/proof?format=png|pdf` renders once through the optional `LayoutRenderer` with brand
    tokens resolved server-side (`ResourceBrandTokens` over `ClientBrandProvider`, same keys as
    stream E's `BrandTokens`; swap to E's `BrandTokenResolver` when E merges). No renderer: 503
    "Rendering is not available right now."; render failure: 502.
  - `POST /{id}/quote` `{quantity?, country?}` (one total, no partner or cost),
    `POST /{id}/approve-proof`, `POST /{id}/order` `{quoteId, shippingAddressId, idempotencyKey}`
    (quote must contain this resource, status APPROVED or ORDERED).
- **Reorder fix in stream R's `PrintOrderService.requireApproved`**: it now accepts ORDERED
  resources whose `proofApprovedAt` is set, otherwise Reorder always returned 409.
- **Widgets** (modules under `os/widgets/`, adopted by both apps):
  - `resourceStudio`: keys `assetId`, `templateId`, `resourceId`, `title`, `listenForPick`,
    `ordersUrl`. Opens from config, from bus `template.picked`, or via `ctx.mountWidget` from
    dashboardCatalog/dashboardAssets. Emits bus `resource.updated` and `order.placed`.
  - `orders`: keys `title`, `emptyText`, `showReorder`. Tracking, cancel in the hold, Reorder.
    Refreshes on `order.placed`.
  - `shippingAddresses`: keys `title`, `selectable`, `defaultCountry`. With `selectable` it emits
    bus `address.picked {id, country}`, which the studio uses for its address step.
  - All three have a simulate mode that makes no API calls.
- **Payment**: `PaymentService.chargeSavedCard` (os/runtime) creates an off-session confirmed Stripe
  PaymentIntent (idempotency key `print-<key>`) for the client's saved card and records a `Payment`;
  `PaymentServiceGateway` calls it, and an app `SavedCardCharger` bean still wins. MOCK mode records
  a payment without Stripe. Failures are a 402. **Unverified against a Stripe test account.**
- **Deferred**: only clients with an existing Stripe customer and saved card (earlier subscription or
  payment) can be charged; a SetupIntent card-capture UI is not built.
- **Seed**: `deploy/seed-print-flows.py` (dry run by default, `--live` writes, idempotent) creates
  `/live/orders` and adds `shippingAddresses` to `/live/account`; tested against a fake server by
  `deploy/test_seed_print_flows.py`.

### Printed books as built (2026-12-03): templates that print a client file as it is

- **`printSpec.accepts`** (list of asset kinds, lower-cased, optional). `AcceptedKinds`
  (`templates`) is the one rule: a template that lists kinds takes only those, and a template that
  lists none takes any kind that no template lists (and assets with no kind). A template with
  `accepts` "prints as is": the catalogue without an asset kind hides it, `ProductIdeas` and
  starter kits never design it, and `createFromTemplate` refuses it. `create`/`replaceArtwork`
  check the asset's kind, and the proof is the asset's own file.
- **`printSpec.book`** (`render/BookSpec`): `minPages`, `maxPages`, `pageStep`, `coverArea`
  (default `cover`), `insideArea` (default `inside`) and fallback cover figures (`spineBaseMm`,
  `spineMmPerPage`, `coverWrapMm`, `boardOverhangMm`) used only when the partner gives no cover
  dimensions. `TemplateSpecValidator` checks both keys.
- **SPI `PrintReadyPreparer`** (os/print-sdk): turns a client file into a partner's print areas
  for one asset kind. `PrintPartner.coverDimensions(sku, pageCount)` (default empty) supplies the
  partner's own wraparound cover size; `PartnerOrderLine.pageCount` carries the inside page count.
  `BookPrintFiles` (`render`, a `PreparedPrintFiles`) picks the preparer for the asset's kind at
  order time, stores the prepared files and signs links for each print area.
- **Brand book (tenant):** `BrandBookPrintReadyPreparer` lives in `brands/agents/brand-book`
  (kind `brand-book`). Page 1 is the front cover, the last page the back cover, pages between are
  the inside pages, fill-scaled to trim + bleed and padded with blank pages to the minimum and step.
  The spine takes the front cover's edge colour. A landscape book on a portrait product is refused.
- **Deliverables become printable assets:** `ClientWorkItem.Asset.printKind` (the current brand
  book carries `brand-book`) shows on `LibraryEntry.printKind`. `POST
  /api/client/library/deliverables/{entryId}/print-file` asks the tenant SPI `DeliverableFiles`
  (`EngagementDeliverableFiles` in brands/app: the client's own paid engagement, an owned
  direction) for the PDF and stores it once as a READY asset of that kind (deterministic id,
  `producedBy=print-copy`, hidden from the library list). dashboardAssets' "Use it on…" opens the
  catalogue with `assetKind` (new dashboardCatalog config key), so the brand book sees only the
  hardcover book, and opens the studio with the print copy.
- **Seed (NOT RUN):** `deploy/seed-hardcover-book-spec.py` adds `accepts` + `book` to the
  "Hardcover brand book" template (dry run by default, `--live` writes). `seed-print-catalogue.py`
  carries the same keys for new installs.
- **To verify with Gelato before going live:** the order item's `pageCount` field (not in the public
  orders OpenAPI) and whether it counts the covers; the hardcover SKU's page limits and step; the
  meaning of the `cover-dimensions` fields (mapped: `wraparoundInsideSize` = whole cover,
  `spineSize.width` = spine, `wraparoundEdgeSize.left` = wrap); whether quotes need the page count;
  the trim (template says 210 × 297 mm). **Follow-up:** a starter kit's hardcover book
  is created with no file (never designed); attaching the brand book to that kit resource, so its
  free quantity applies, is not built. "Use it on…" makes a separate resource.

## Asset agents (CREATE, OS modules `os/agents/<id>`, adopted by both apps)

All of them are thin modules over the shared layout engine. Each one has:
- a `<Id>CoreAgent` with `outputMode()=CREATE` and `producesAssetKinds()`
- `agents/<id>/agent.yml` + `system.md`
- an evaluator config key `<id>-evaluator`
- a Playground view

The 5 SLOT agents share one playground. These agents likewise share
`static/agent-views/_shared/assetPlayground.js`, which lives in os/fulfilment. It provides a
template picker, a brand-token source (sample brand or client), content fields from the template
schema, Generate, and preview/proof/download. Each agent supplies only its own field hints.

The agents have no live view: customers reach them only through the Consultant
(`availableForConsultant`). Genesis Brands overrides prompts in `application.yml`, and
adds its Layer 1 design rubric as the evaluator prompt.

| Agent id | Makes (asset kinds) | Resources it feeds |
|---|---|---|
| `stationery` | business-card, letterhead, envelope, compliment-slip, notebook-cover, folder | Business cards, letterhead, envelopes, compliment slips, notebooks, presentation folders |
| `marketing-print` | flyer, postcard, poster, brochure-trifold, rack-card, voucher, menu, table-tent | Flyers, postcards, posters, brochures, menus, vouchers |
| `signage` | rollup-banner, vinyl-banner, a-frame, window-vinyl, foam-board, backdrop, tablecloth, flag | Standup and vinyl banners, A-frames, window vinyl, event kit |
| `merch-graphics` | apparel-front, apparel-back, cap-embroidery, mug-wrap, tote-print, sticker | Tees, hoodies, polos, aprons, caps, beanies, mugs, tumblers, totes, stickers |
| `packaging` | product-label, roll-label, mailer-box-dieline, tissue-pattern, tape, thank-you-card, hang-tag | Labels, mailer boxes, tissue, tape, thank-you cards, hang tags |
| `brand-pattern` | pattern-tile, graphic-elements, icon-set | Feeds the other agents; tissue, tape, backgrounds |
| `social-kit` | profile-avatar, profile-cover (per network), post-template, story-template | Digital only |
| `office-templates` | presentation-template, invoice-template, quote-template, doc-template, email-signature, video-background | Digital only (DOCX/PPTX/PDF/HTML) |

Printed brand book: the existing brand-book agent gains a print spec (Lulu sizes), with no new
agent.

### As built (stream E, 2026-11-29)

**Modules.** The 8 agents live in `os/agents/<id>`: `StationeryCoreAgent`, `MarketingPrintCoreAgent`,
`SignageCoreAgent`, `MerchGraphicsCoreAgent`, `PackagingCoreAgent`, `BrandPatternCoreAgent`,
`SocialKitCoreAgent` and `OfficeTemplatesCoreAgent`. Both apps adopt them.
- Each is CREATE, with `hasLiveView()` false and `hasPlaygroundView()` true.
- Their catalog defaults are `defaultAvailableForLiveView()` false and
  `defaultAvailableForConsultant()` true.
- `agent.yml` sets `claude-opus-5-5`, RAG off and `max-iterations: 2`. The evaluator is a
  separate config key, `<id>-evaluator`, with its own `agent.yml` and `system.md`.

**Asset kinds.** Each agent ships `agents/<id>/asset-kinds.yml`. It lists every kind the agent
claims, each with:
- a label and its layout family (`LayoutFamily`: CARD, POSTER, DOCUMENT, BANNER, MARK, WRAP,
  PATTERN, SOCIAL);
- a default print spec (trim, bleed, safe, dpi, colour mode, raster or vector, print areas);
- content field hints.

`AssetKindCatalog` reads every such file on the classpath. A kind with no active
`PrintTemplate` falls back to its default spec there. `AssetAgentKindsTest` (brands/app) checks
three things: every claimed kind has exactly one default layout, no kind is claimed twice, and
every kind composes with the sample brand.

**Layout engine** (`ai.genesisbrands.fulfilment.render`). It does not depend on brand-book.
- **Geometry.** `PrintSpec` → `PageGeometry` gives the trim, bleed, safe area, crop marks and
  PDF boxes in mm and pt.
- **Composition.** `LayoutComposer` turns `LayoutContent` into self-contained HTML. Brand
  tokens come from `BrandTokens`, which `BrandTokenResolver` fills from `ClientBrandProvider`
  (or `BrandTokens.sampleBrand()`). SVG logos go through `SvgSanitizer`. The HTML has no
  scripts and makes no network calls except Google Fonts.
- **Rendering.** `HtmlPageRasterizer` is the SPI; `PlaywrightPageRasterizer` is registered only
  when Playwright is on the classpath (genesis-brands). `PrintPdfFinisher` then trims the PDF
  to one page and sets the MediaBox, BleedBox, TrimBox and ArtBox. It also adds a CMYK
  `ColourIntent` note, a `TargetDpi` note and info metadata.
- **Outputs.** `DefaultLayoutRenderer` produces HTML, the print PDF, a preview PNG (about 1600 px
  on the longest side) and, for raster specs, a print PNG at spec dpi. With proof on, the
  render shows the trim, bleed and safe guides.
- **Mockups.** `MockupService` / `MockupCompositor` make product mockups.
- **Contract change.** `LayoutRenderer.RenderRequest` gained a `content` map, which holds the
  agent's structured content (headline, contact, variant, motif, ...).

**Generation.** `AssetGenerationService` (`ai.genesisbrands.fulfilment.generation`) runs one
request through these steps:
1. Resolve the kind and template.
2. Build the brief from brand tokens, hints and feedback.
3. Call the agent through `GenericSingleShotAgentService`. Its JSON is parsed leniently
   (trailing commas allowed).
4. Run the evaluator loop up to `max-iterations`. A REVISE verdict feeds its issues into the
   next round. The rubric is the Layer 1 module named by
   `genesis.fulfilment.generation.rubric-module`, when that is set.
5. Render the asset.
6. Optionally store it as a `ClientAsset` through `ClientAssetStore`.

**Playground.** `static/agent-views/_shared/assetPlayground.js` + `.css` (os/fulfilment, `--av-*`
tokens only) provide:
- a kind picker;
- a choice of sample or client brand, with client search;
- hints with example chips;
- proof mode;
- a preview, a PDF download and the design review;
- feedback and Regenerate.

Each agent's `playground.js` only passes its hints. The backend is `AssetPlaygroundController`,
`/api/playground/assets/**`, which is admin-only through the `/api/playground` filter. Its
endpoints are:
- `GET /{agentId}/kinds`
- `GET /clients?q=`
- `GET /sample-brand`
- `POST /{agentId}/generate`

**Print file links.** `SignedPrintFileLinks` implements stream R's `PrintFileLinks` port. It picks
the stored `pdf` format, or `print-png` for raster specs, and keys links by the template's first
print area (else `default`). It refuses an asset from another client.
- **Links.** Each link is `<base>/api/print-files/<token>.pdf|.png`. `PrintFileSigner` signs it
  with HMAC-SHA256 over the expiry and the storage key, using the same scheme as the publishing
  media links.
- **Serving.** `PrintFileController` serves only `fulfilment/assets/` keys with a PDF or PNG
  mime type. Its route is exempt from `ApiKeyFilter`.
- **Config.**
  - `genesis.fulfilment.print-files.signing-key` (falls back to `genesis.publishing.token-key`,
    base64 of 32 bytes)
  - `genesis.fulfilment.public-base-url` (falls back to `genesis.publishing.public-base-url`)
  - `genesis.fulfilment.print-files.ttl` (default `P7D`)
- **Inert when unset.** If either key is missing, it returns no links.

**Genesis Brands extension.**
- The rubric is `knowledge/layer1/modules/evaluation/asset-design-rubric.yaml`
  (`context: on_demand`).
- All 8 `<id>-evaluator.system-prompt` keys point to `agents/_shared/asset-design-evaluator.md`.
- `genesis.fulfilment.generation.rubric-module` is set to that rubric.
- `genesis.brand-book.print-spec` is set: Lulu, with US Letter (default), A4 and square sizes.

**Tests.**
- `PageGeometryTest`, `MockupCompositorTest` and `SignedPrintFileLinksTest`.
- `AssetGenerationEndToEndTest`: stationery business card with a stubbed model, a REVISE then
  ACCEPT round and real Chromium. It checks for a 1-page PDF with a 252×144 pt TrimBox and
  bleed, the CMYK note and a 1600 px preview. It is skipped when Chromium cannot launch.
- `AssetAgentKindsTest`.

**Deferred.**
- genesis-os has no Playwright, so there it renders HTML only (PDF/PNG report unavailable).
- No ICC output intent or PDF/X yet.
- No real DOCX/PPTX for office templates yet (PDF/HTML only).
- Dielines are approximate, not partner-exact.
- Per-network profile-cover sizes come through templates, not separate kinds.
- The brand-book renderer does not read `genesis.brand-book.print-spec` yet.

## Widgets (all modules)

| Widget | Module | Purpose |
|---|---|---|
| `dashboardAssets` (upgraded) | os/widgets/dashboardAssets | The **Brand kit** library (Variant A): stage chips, a "Print & merch" filter, cards with a "from $14" price. Clicking a card opens the asset drawer through `ctx.panel` (Variant C): "Use it on…", "Made from this", downloads. Built on `GET /api/client/library?showAll=` (os/fulfilment `library` package; also `/library/assets/{id}/preview` and `/files/{format}`). Config: upgradeUrl, title, defaultFilter, showPrices. Refreshes on bus `asset.derived`, `resource.updated`, `order.placed`. |
| `dashboardCatalog` → moved to os | os/widgets/dashboardCatalog | Template gallery: "Use it on…", grouped by category and filtered by sector, from `GET /api/client/templates` (active only, no partner data). Opened with an `assetId` (config or ctx) each card emits bus `template.picked`; config: title, assetId, sector, launch. |
| `resourceStudio` | os/widgets/resourceStudio | Set up a resource: options, live mockup, quote, approve proof, order. |
| `orders` | os/widgets/orders | Order list, tracking and Reorder. |
| `shippingAddresses` | os/widgets/shippingAddresses | Saved addresses on the Settings page. |

## Consultant and connectors
- `FulfilmentConsultantTools` (os/fulfilment, a `ConsultantToolProvider`):
  - `list_templates`, `make_resource`, `quote_resource`.
  - `place_order`: requires a proof approved in the chat. The Consultant shows the proof and
    asks, and the client's yes is recorded.
- Asset agents join the roster automatically through `availableForConsultant`.
- `FulfilmentClientTools` (a `ClientToolContributor`):
  - REST `/api/connect/resources`, `/api/connect/orders`.
  - MCP `resources_*`, `orders_*`.
- Ordering safeguards:
  - Ordering needs the key scope `orders:write`, which is opt-in and comes with a spending cap.
  - Every order needs a quote id, `approve_proof` and an idempotency key.
  - Orders are held for one hour before submission.

## Admin pages (each automatically a Platform-connector capability)
- `/dashboard/print-templates` (BUILT, nav order 60): list, edit form, spec and options JSON
  editors with server validation errors, mockup upload, cost estimate, partner SKUs, active.
- `/dashboard/starter-kits` (BUILT, order 62): kits per package, items, free quantities and
  sectors, with a sector preview.
- `/dashboard/print-pricing` (BUILT, order 61): category rules, tier discounts, general settings,
  and a price preview. Static pages in `os/fulfilment/.../static` share `fulfilment-admin.css`
  and `fulfilment-admin.js`.
- `/dashboard/print-partners`: adopted modules, status, routing rules.
- `/dashboard/print-orders`: all orders, holds, cancel and retry, partner refs.
- Themes page: the "Show client variants" toggle (U1).

## Streams and order

| Wave | Stream | Scope | Depends on |
|---|---|---|---|
| 0 | **F: Foundation** | U3 SDK methods + `availableForConsultant`. `os/print-sdk` SPI. `os/fulfilment` module skeleton: entities, repos, ClientAssetStore, empty services. U2 ctx members in loader/flow-runtime/widget-preview. CLAUDE.md contract updates. | — |
| 0 | **T: Themes** | `ClientBrandProvider` SPI + brands impl, U1 theme variants, brand-theme.css, admin toggle, customer pages use the variant | — (runs beside F) |
| 1 | **L: Library** | dashboardAssets → Brand kit (A + C drawer), dashboardCatalog → os gallery, library API | F |
| 1 | **E: Engine + agents** | LayoutRenderer, mockups, shared assetPlayground, the 8 asset agents | F |
| 1 | **P: Commerce** | PrintTemplate, pricing, StarterKit services + 5 admin pages + seed script; PrintRouter, orders, Gelato + Cloudprinter modules (sandbox) | F |
| 2 | **S: Studio & orders** | resourceStudio, orders, shippingAddresses widgets; payment; flows seeded | L, P, E |
| 2 | **C: Consultant & connectors** | tools, connectors, scopes, safeguards | P, E |
| 2 | **K: Kits live** | StarterKitTrigger/Selector wiring, applying kits on delivery | P, E |

Deploys: after wave 0 (no visible change, schema only), after wave 1 (themes, library, admin
pages, playground agents), and after wave 2. Each deploy covers both apps and waits for one active
revision. Prod checks go through www./platform.genesisbrands.ai.

Every stream works on its own branch (`feat/fulfilment-<stream>`) in a worktree, runs
`./gradlew build` green, and merges to main with `--no-ff`. The shared hotspots are app
`build.gradle` dependency lists, CLAUDE.md and this file. Add lines to them and never reorder
them.

### Kits live as built (stream K, 2026-11-29)

- **Trigger.** `StarterKitDelivery` (brands/app) calls the core `StarterKitTrigger.packageGranted(clientRef, packageCode)` when the client
  holds a package grant (`package.*`, latest unexpired `ClientGrant`) AND has an engagement that is DONE and PAID. The two facts arrive in
  either order, so it is called from the end of `EngagementOrchestratorService.runEngagement` (after DONE) and from
  `EngagementPaymentCompletionTrigger` (after `grants.record`). It never throws; core dedupes per client + kit + item, so repeat calls are safe.
  Only the latest package fires, so an upgrade does not re-apply the smaller kit.
- **Admin re-apply.** `POST /api/admin/engagements/{id}/starter-kit` (admin only) re-fires it for the engagement's client and returns
  `{fired, packageCode}`. No button: the admin pages have no engagement action row to put it beside.
- **Selector.** `EngagementStarterKitSelector` (brands/app). Sector keys are the tags on the kit's own items. The text is the `setup.*`
  sections (sector, one-liner, name) of the client's latest DONE engagement's playbook, read server-side. A key matches as a whole word,
  with an optional plural, on the key or an alias from `genesis.fulfilment.kits.sector-aliases.<key>` (application.yml). The sector with
  most matches wins (ties: first key). Untagged items always apply; tagged items apply when the winner is among their tags. No playbook or
  no match: ALL items.
- **SLOT agents in DIGITAL items.** `StarterKitServiceImpl` marks a DIGITAL item whose agent (item override, else template `producedBy`) is
  a SLOT agent in the catalog (`logo` in the "Logo pack" item) DONE without generating. The engagement already delivered that output, and
  the dashboard shows it. No `assetId` is stored for it.
- **Deferred.** The `KitAssetGenerator` adapter: `feat/fulfilment-engine` (stream E, `AssetGenerationService`) is not on main. Until it
  lands, CREATE-agent DIGITAL items stay PENDING and retry on the next apply.

### Consultant & connectors as built (stream C, 2026-11-29)

Branch `feat/fulfilment-consultant`. Code is in `os/fulfilment` (`consultant/`, `connect/`), plus small core changes.

- **Consultant tools** (`FulfilmentConsultantTools`, a `ConsultantToolProvider`): `list_templates`, `list_assets`, `list_shipping_addresses`, `make_resource`, `quote_resource`, `show_proof`, `approve_proof`, `place_order`.
  - Client identity comes only from the server-side chat origin. `ConsultantToolProvider` gained `toolsFor(subjectId, clientUserId)` (default delegates to the one-argument form), `ConsultantService` takes a list of providers and attaches the union, and both customer entry points pass the client id. No client means no tools.
  - `approve_proof` needs the client's own words and writes a `ChatProofApproval` (client, resource, the resource's `proofApprovedAt`). `place_order` refuses (409) unless that record matches the resource's current approval, and needs resource, quote, shipping address and idempotency key (400). R's one-hour hold and confirmation email apply unchanged.
  - A template with `producedBy` set is listed and made only when `AgentCatalogService.isAvailableForCustomerTools` allows that agent. The roster already honoured `availableForConsultant`, so no fix was needed.
- **Connector REST** (`FulfilmentClientTools.Rest`): `/api/connect/resources` (templates, assets, list, create, get, `PUT /{id}/options`, `/{id}/proof`, `/{id}/quote`, `/{id}/approve-proof`) and `/api/connect/orders` (list, get, place, `/{id}/cancel`).
- **Connector MCP** (`FulfilmentClientTools.Tools`): `resources_list_templates`, `resources_list_assets`, `resources_list`, `resources_create`, `resources_set_options`, `resources_get_proof`, `resources_quote`, `resources_approve_proof`, `orders_list`, `orders_get`, `orders_place`, `orders_cancel`.
- **Order safeguards** (`ConnectorOrdering`): reading and drafting need any client key. Approving a proof, placing and cancelling need the opt-in scope `orders:write` on the `ConnectorKey` (`ordersWrite`, default off), issued with a monthly cap (`monthlySpendCap` + `spendCapCurrency`, required with the scope, client keys only).
  - Refusals: scope missing 403; no approved proof 409; missing quote or idempotency key 400; cap exceeded or currency mismatch 402.
  - The `Idempotency-Key` header (REST) or `idempotency_key` (MCP) returns the same order on replay. The cap sums the key's non-cancelled orders in the current UTC calendar month (`PrintOrder.connectorKeyId`). Every connector order sends the existing `OrderNotifier` email, naming the key.
  - The cap check runs under a per-key lock in one process; across replicas a concurrent order could overshoot it, which the hold window covers.
- **Deferred:** tying a chat approval to a chat thread (tools get no chat id, so it is per client and resource), shipping-address CRUD over connectors, reorder over connectors, an admin UI for the scope and cap (the issue endpoints accept them).

### Product design over connectors (2026-12-03)

A client's own app or model designs products through the one product pipeline (`ProductDrafts` → `AssetGenerationService` → `ProductArtDirector`) with origin `ArtDirection.CONNECTOR`. The code is in `os/fulfilment` `connect/` (`ConnectorProductDesigns`, `ProductDesignConnector.Rest` + `.Tools`).

- **REST** `/api/connect/products`:
  - `GET /designable`
  - `POST /designs` (202, a job)
  - `GET /designs`, `GET /designs/{jobId}`
  - `GET` (list), `GET /{id}`, `GET /{id}/images/{index}`
  - `POST /{id}/changes` (202, a job)
  - `POST /{id}/approve`
  - `DELETE /{id}` (discard a draft)
- **MCP:** `products_list_designable`, `products_start_design`, `products_get_design_job`, `products_list_design_jobs`, `products_list`, `products_get`, `products_get_image` (base64), `products_request_change`, `products_approve`, `products_discard`.
- **Jobs:** a design takes minutes, so it runs as a `ProductDesignJob` row (RUNNING → READY | FAILED with `errorStatus`) on a small background pool, and the caller polls. A row still RUNNING after 30 minutes (a restart) is shown FAILED.
- **Charging is the Shop's:**
  - A new design uses one design. Each design includes `CHANGES_INCLUDED` rounds, and a later round uses one more.
  - Under a per-client lock, a start is refused with 429 when the designs left, minus the running jobs that will use one, reach 0. A client has at most 2 runs at once.
  - `ProductDrafts` itself checks and charges again when the run makes the draft.
- **Gating and identity:**
  - The client is the key's. A template with `producedBy` is listed and designed only while `isAvailableForCustomerTools` allows its agent.
  - Approving publishes the draft and approves its proof, so it needs `orders:write`, like `resources_approve_proof`.
- **Images:** the session-only `/api/client/library/...` pictures (two-up, mockups, flat design) are served to the key by index through `DesignImages`, which `LibraryController` also uses.
- **Not exposed yet:** going back to an earlier round, refresh from the current brand, logo-version or colourway choice.

## Basket as built

Founder decisions (2026-12-07): plans and packages keep their own checkout (`CartService` is untouched); one basket per brand; a line whose design changed after it was added stays and needs a fresh proof approval; saved for later is in v1.

- **Storage** (`os/fulfilment`, Hibernate-managed): `baskets` (one per `client_ref` + `brand_ref`, unique; `""` when the client has no brands), `basket_lines` (resource, quantity, line options JSON, `savedForLater`, the proof approval time when added), `basket_quotes` (a checkout quote's snapshot of lines, totals, address, expiry and, once used, its order id). No price is stored on a line.
- **Identity:** the client is the session's (`/api/client/basket`) or the connector key's (`/api/connect/basket`). The brand is the client's active space from `WorkspaceScope`, resolved server-side. A line, quote or product of another client or another brand is 404.
- **Lines** (`BasketService`):
  - Add needs an owned product in the open brand (404 otherwise). Digital-only is 400, retired 409. The same product with the same options adds to the existing active line.
  - Options per line are only `size`, `colour` (one the product was approved on) and `rush`, through `ResourceService.lineOptions`; anything that changes the design is 400.
  - Quantity defaults to the template's smallest quantity tier (`minQuantity`), else 1.
  - Saved for later lines leave the subtotal, parcels and checkout. Moving a line between the two states merges it into a matching line.
- **Proof state:** `APPROVED`, or `NEEDS_APPROVAL` with a reason: "Approve the proof before checkout", "Design changed since you added it" (approved when added, not now), retired or unavailable. Every such line is a `blocker` and makes `canCheckout` false.
- **Live pricing:** every view prices each active line through `PricingService.estimate(..., keep=false, kitPerk)` for the default address's country (US without one). The kit's free units go only to the first active line of each product, as on the single-order path. Print credit is previewed as `min(balance, order total)`, spread across lines in order (`creditCovered`).
- **Parcels:** active lines are grouped by print partner into an opaque `parcelKey` (a hash, never the partner name), labelled "One parcel" or "Parcel i of n", with "Arrives in X–Y days".
- **Checkout quote** (`POST /checkout/quote {shippingAddressId}`): prices every active line for that address, shipping per parcel, tax, kit free units and credit (`discounts`). `total` is what the card pays; `orderTotal` is before credit. It expires after the pricing setting `quoteTtlMinutes` (30 by default), like other quotes.
- **Checkout** (`POST /checkout {quoteId, idempotencyKey, shippingAddressId}`; the key may also come as an `Idempotency-Key` header):
  - The same idempotency key returns the same order. A used, expired or other-address quote is 409; any line needing approval is 409 with `blockers`; a basket or price that changed since the quote is 409.
  - It places one `PrintOrder` with one line per basket line (line options travel to the partner) through `PrintOrderService.placeQuoted`, so payment, credit spend, `holdUntil` and emails are exactly the single-order path's.
  - Payment modes: `PAID_BY_CREDIT` (credit covered it all) or `SAVED_CARD` (the rest charged to the saved card off-session). `clientSecret` is always null today.
  - Checked-out lines leave the basket; saved for later lines stay.
  - Concurrency: one lock per basket in this process plus the quote's order id. Two replicas checking out the same quote with different idempotency keys at the same instant are not guarded; the hold covers it.
- **Money:** decimal major units (e.g. `12.50`) in the quote's currency.
- **Errors:** `{message}`, plus `blockers: [{lineId, message}]` when lines are in the way.
- **Connectors:** REST `/api/connect/basket` (same routes) and MCP `basket_get`, `basket_add`, `basket_update`, `basket_remove`, `basket_quote`, `basket_checkout`. Checkout needs `orders:write` (403), an idempotency key and stays inside the key's monthly cap (402, counted on the order total before credit), through `ConnectorOrdering.checkoutBasket`.
- **Consultant:** `add_to_basket` (`FulfilmentConsultantTools`) adds one of the client's products, gated like the other fulfilment tools.

## Parked (low priority)

- **Blender render worker in prod** (founder, 2026-12-05: "may not need it, but not sure"). Today,
  book scenes are rendered once offline in Blender into UV and shading passes, and the app
  composites each client's cover into them in Java, so prod needs no Blender. Revisit if we want
  scenes made on demand: a CPU-only Container Apps job or worker with a ~1 GB Blender image,
  about 1–3 minutes a render, its output cached per cover.
