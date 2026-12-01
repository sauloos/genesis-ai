# My products and the full Brand kit — plan

Approved by the founder on 2026-12-01 from the design canvas (frames: Main, ProductDetail,
CreateFlow, EntryPoints, Lifecycle, BrandKit). Builds on `docs/fulfilment-plan.md`: templates,
the layout engine, product photos, pricing, starter kits and print orders already exist.

## Concepts

- **Brand kit** = the identity, one item per thing a product can depend on:
  logo versions, each colour, typography, voice and words, brand book, imagery.
- **Product template** = the catalogue (exists).
- **My product** = template + artwork (one file per printed side) + options + status
  (`DRAFT`, `READY`, `INCLUDED`, `ORDERED`, `RETIRED`). The word "resource" never shows to a client.
- **Usage link** = product → Brand kit item, pinned to the item's version. It drives
  "Used in N products", the delete guard and the "your logo changed" review.

## Slices

1. **Brand kit identity (core SPI + widget).**
   - `ClientWorkspaceProvider` gains identity items with a structured payload per kind:
     `logo` (versions × colour ways), `colours` (name, role, HEX/RGB/CMYK/Pantone, AA pairs),
     `typography` (faces, sample, font link), `voice` (tagline, pitch, mission, story,
     principles with say/not, vocabulary).
   - Core shapes stay generic; brands/app fills them from `DirectionOutput`. Chosen direction only
     (dashboard default filtering).
   - `dashboardAssets` renders one tile per kind; each opens in the host panel with copy buttons
     and downloads (ASE + CSS for colours, ZIP for the logo).
2. **Logo family (deterministic, no AI cost).**
   - From the symbol + the brand name set in the headline font and palette:
     full horizontal, stacked, symbol, wordmark, app icon/favicon.
   - Colour ways: full colour, one colour, reversed. Rendered by the `os/fulfilment` layout engine
     (PNG, PDF, SVG where the source is vector). `LogoKnockout`/`LogoTrim` move from brand-book into
     the logo module so the book and the kit share them.
   - Clear-space and minimum-size notes. The logo ZIP carries every version.
   - Regenerated when the logo or the visual identity changes (version bump).
3. **My products model.**
   - Product entity in `os/fulfilment` (client, template, options, status, sides → artwork asset,
     source version).
   - `ProductUsage` (product → kit item + version). Existing library entries made for a template
     migrate into products.
   - Package starter kits create `INCLUDED` products.
   - *As built (2026-12-01):*
     - A product is the existing `ClientResource`, so proofs, quotes and orders keep their routes.
       `retiredAt` was added to it.
     - `ProductStatus` derives the client-facing status from the order workflow. A starter-kit
       perk with `freeQty > 0` shows as `INCLUDED` until it is ordered.
     - The sides come from the artwork's `face-<side>` files.
     - `ProductUsage` rows (`product_usages`) are pinned to `BrandKitVersions`: a content
       fingerprint per item (`logo`, `colours`, `typography`, `words`) taken from the generic
       `ClientBrand`, so a new logo marks only the logo out of date.
     - Usages are pinned on create (asset, template, starter kit) and again on each fresh proof.
     - A retired product refuses option changes, proof approval, quotes and orders. The library
       hides it unless "show all" is on.
     - API: `/api/client/products` (list, get, `used-in`, `usage-counts`, retire, restore).
     - Admin: `POST /api/admin/fulfilment/products/migrate-template-assets`. It is a dry run by
       default; `dryRun=false` makes the products and needs the founder's yes on prod.
4. **My products shelf + product drawer** (Main, ProductDetail frames): status filters,
   "+ Add a product", "Ideas for your brand" from the compositor, order from the drawer.
   - *As built (2026-12-01):*
     - The core widget `myProducts` (`os/widgets/myProducts`) is adopted by both apps. Its config
       options are `title`, `defaultFilter`, `showIdeas`, `catalogueUrl` and `ordersUrl`.
     - Its cards use the first product photo (the artwork composited on the template's photo) or
       the preview.
     - The drawer (`ctx.panel`) shows photos and each side flat, the artwork files per side, and
       "Made from" kit chips with a changed-item notice. It also mounts `resourceStudio` for
       ordering.
     - "Ask about this", "Ask for changes" and "Ask for an updated draft" open the Consultant via
       bus `consultant.open`. They show only when the Consultant answers `consultant.available`.
     - Retire and restore are in the drawer, and retired products are behind "Show retired
       products".
     - `Product` gained `files` (artwork formats) and `photos` (mockup URLs).
     - Ideas come from `ProductIdeas`. It lays the client's raster logo (blob `/api/assets/...`)
       on the first photo of up to 10 printable templates, one per asset kind, that the client
       has no product for. The previews are cached in memory, and no AI is used. Endpoints:
       `GET /api/client/products/ideas` and `/ideas/{templateId}/{photoId}`.
     - "Make it" and "Add a product" call `POST /api/client/resources/design`, which uses the
       monthly allowance.
5. **One creation drawer** (CreateFlow): choose → instructions → draft review
   (Accept / Ask for changes / Discard). Design rounds count against the quota.
   - *As built (2026-12-01):*
     - `ProductDrafts` (os/fulfilment) backs `/api/client/products`:
       - `GET new/{templateId}`: sides, stocked colours, `designable` and rounds left
       - `POST drafts`
       - `POST {id}/changes`
       - `POST {id}/accept`
       - `DELETE {id}`: drafts only
     - A product is designed by its template's own asset agent (`PrintTemplate.producedBy`)
       through `AssetGenerationService.designForTemplate`, with the template's print spec and the
       brand resolved server-side. The agent must be offered to clients (`availableForLiveView`).
       Otherwise the product is laid out from the brand and takes no instructions.
     - The allowance is checked before any AI call. A draft and each round of changes use one
       design; accepting and discarding are free.
     - Draft artwork stays out of the Brand kit (asset stage `DRAFT`) until it is accepted.
       Replaced rounds are archived, never deleted.
     - Proofs now render with the agent's content (`content.json`).
     - In the `myProducts` widget, "Make it" (ideas, catalogue) opens the 3-step drawer, and a
       draft card opens straight on its review step. Starter chips fill in the instructions.
6. **Entry points** (EntryPoints): "Use it on…" from any kit item, "Make it mine" from the catalogue,
   Consultant `create_product` / `change_product` tools with an inline draft card,
   product and template context chips in the Consultant.
   - *As built (2026-12-01):*
     - Consultant tools `list_products`, `create_product`, `change_product`, `accept_product`
       and `discard_product` (`ProductConsultantTools`, os/fulfilment) live in the fulfilment
       module, so the core consultant knows nothing about products.
       - Create, change and discard are only proposed. The card shows the cost ("Uses 1 of your
         N designs left this month", or why it is blocked), and `ProductActionHandler` runs the
         action on Confirm with every check repeated.
       - Accepting needs the client's own words.
       - The template's agent must pass `requireAvailableForCustomerTools`.
     - Generic inline result: `ConsultantActionHandler.complete()` returns `Done(message, url,
       label, imageUrl)`, and the card shows the picture and a "Review the draft" link. Same-origin
       paths only (`ConsultantActions.local`). The link URL is
       `genesis.fulfilment.my-products-url` (default `/live/home`) plus `?open=<id>`.
     - Chat bus events: `consultant.action.done` {type, status} and `consultant.link`
       {url, handled}. myProducts opens a same-page `?open=` link in place and reloads the shelf
       after a product card.
     - The `dashboardCatalog` cards offer "Make it mine" and, when the client has one, "You have
       this · Open yours".
       - These emit `product.create` / `product.open`. myProducts answers them and
         `product.available`.
       - Otherwise the cards go to the `myProductsUrl` config with `?make=` / `?open=`, which
         myProducts reads on mount.
       - New config: `myProductsUrl`, `instructions`.
     - In the Brand kit, "Use it on…" opens the catalogue in product mode with "Use my <item>."
       as the starting instruction. A logo also lists the products using it (`used-in`). Without
       the shelf on the page, it keeps the studio path.
     - The myProducts "Ask …" buttons pass the product's artwork as the Consultant's asset chip.
7. **Lifecycle** (Lifecycle): delete guard with "Retire N products and delete" (ordered artwork
   archived, never deleted); "Your logo changed" review that makes drafts; "Product artwork"
   filter in the Brand kit.
   - *As built (2026-12-01):*
     - `KitItemRemoval` (os/fulfilment) backs `GET` / `POST /api/client/products/kit-removal/{assetId}`.
       The check lists the live products whose artwork is the item or was made from it.
       - Removing an item products use is refused (409) unless the call says `retireProducts=true`
         with the `expected` count the client was shown, so a stale screen changes nothing.
       - Removal archives the item and retires the products. Nothing is deleted: the item is back
         under "show all" and the products under "Show retired products". Draft artwork is refused
         (discard the draft instead).
     - In the Brand kit drawer, "Remove from Brand kit" names the products first, then offers
       "Retire N products and remove".
     - "Your brand changed": `ProductDrafts.refresh` (`POST /api/client/products/{id}/refresh`) makes
       a new draft of the product from the current brand, with the same content and colour. It uses one
       design, and the old product is untouched (it may be ordered).
       - myProducts shows a banner when products are out of date. Its review panel lists them with
         checkboxes, capped at the designs left, and "Make N updated drafts". The drawer's
         out-of-date notice has "Make an updated draft".
       - The Consultant gets `refresh_product`, proposed with the cost like the other tools.
     - The Brand kit gained a "Product artwork" filter: assets designed for a template. It shows only
       when there are some.

Connectors: products and kit items are exposed as REST + MCP like the library today.
