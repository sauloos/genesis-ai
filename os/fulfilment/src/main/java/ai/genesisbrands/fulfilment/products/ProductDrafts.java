package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.DesignAllowance;
import ai.genesisbrands.fulfilment.LayoutRenderer;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductUsageRepository;
import ai.genesisbrands.fulfilment.generation.ArtDirection;
import ai.genesisbrands.fulfilment.generation.AssetGenerationService;
import ai.genesisbrands.fulfilment.library.LibraryService;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.photos.MockupColours;
import ai.genesisbrands.fulfilment.render.Decorations;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.fulfilment.templates.AcceptedKinds;
import ai.genesisbrands.service.AgentCatalogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The creation drawer's backend: choose a product, say what it should look like, then review the
 * draft (accept, ask for changes or discard). A draft is a {@link ClientResource} whose artwork is
 * designed by the template's own asset agent from the client's brand (resolved server-side) and
 * their instructions. Each design and each round of changes uses one design from the monthly
 * allowance; accepting and discarding are free. A template without an available asset agent is
 * laid out from the brand alone, with no instructions.
 */
@Service
public class ProductDrafts {

    private static final Logger log = LoggerFactory.getLogger(ProductDrafts.class);
    static final int MAX_TEXT = 2000;
    /** Rounds of changes each design includes; the next round uses another design. */
    public static final int CHANGES_INCLUDED = 2;

    private final ResourceService resources;
    private final ClientResourceRepository resourceRows;
    private final ClientAssetRepository assets;
    private final PrintTemplateRepository templates;
    private final ProductUsageRepository usages;
    private final ProductService products;
    private final ObjectProvider<AssetGenerationService> generation;
    private final ObjectProvider<AgentCatalogService> catalog;
    private final ObjectProvider<ai.genesisbrands.fulfilment.photos.ProductPhotoService> photos;
    private final ObjectMapper json = new ObjectMapper();

    public ProductDrafts(ResourceService resources, ClientResourceRepository resourceRows, ClientAssetRepository assets,
                         PrintTemplateRepository templates, ProductUsageRepository usages,
                         ProductService products, ObjectProvider<AssetGenerationService> generation,
                         ObjectProvider<AgentCatalogService> catalog,
                         ObjectProvider<ai.genesisbrands.fulfilment.photos.ProductPhotoService> photos) {
        this.photos = photos;
        this.resources = resources;
        this.resourceRows = resourceRows;
        this.assets = assets;
        this.templates = templates;
        this.usages = usages;
        this.products = products;
        this.generation = generation;
        this.catalog = catalog;
    }

    /** One printed side the design is made for. */
    public record Side(String key, String label, String size) {}

    /**
     * What the drawer shows before the client commits: the product's sides, colours (with a swatch
     * {@code hex} when known) and materials ({@code stocks}), whether instructions apply
     * ({@code designable}), the designs left (null when unlimited) and how many rounds of changes
     * each design includes. {@code photos} take {@code &colour=<key>} to show the product in a colour.
     * {@code decorations} lists {key, label, method} when the product is made more than one way
     * (embroidered or printed), default first; empty otherwise. {@code madeFrom} names the client's
     * finished file a product prints as it is ("brand book"), null for a product that is designed;
     * such a product's {@code photos} show the client's own file on it (front cover, back cover,
     * open book) and {@code fileAssetId} is that file, whose pages "Look inside" shows
     * ({@code /api/client/library/assets/{fileAssetId}/pages}). Null until the client has the file.
     * {@code catalogPhotos} are the product's own catalogue photos, which the Options step shows
     * before anything is made; for a designed product they are the same as {@code photos}.
     */
    public record Setup(String templateId, String name, String category, String size, List<Side> sides,
                        Object colours, boolean designable, Long designsRemaining, Integer designsPerMonth,
                        List<String> photos, Object stocks, int changesIncluded, Object decorations, String madeFrom,
                        String fileAssetId, List<String> catalogPhotos) {

        public Setup {
            if (catalogPhotos == null) catalogPhotos = photos;
        }

        public Setup(String templateId, String name, String category, String size, List<Side> sides,
                     Object colours, boolean designable, Long designsRemaining, Integer designsPerMonth,
                     List<String> photos, Object stocks, int changesIncluded, Object decorations, String madeFrom,
                     String fileAssetId) {
            this(templateId, name, category, size, sides, colours, designable, designsRemaining, designsPerMonth, photos,
                stocks, changesIncluded, decorations, madeFrom, fileAssetId, null);
        }

        public Setup(String templateId, String name, String category, String size, List<Side> sides,
                     Object colours, boolean designable, Long designsRemaining, Integer designsPerMonth,
                     List<String> photos, Object stocks, int changesIncluded, Object decorations, String madeFrom) {
            this(templateId, name, category, size, sides, colours, designable, designsRemaining, designsPerMonth, photos,
                stocks, changesIncluded, decorations, madeFrom, null);
        }

        public Setup(String templateId, String name, String category, String size, List<Side> sides,
                     Object colours, boolean designable, Long designsRemaining, Integer designsPerMonth,
                     List<String> photos, Object stocks, int changesIncluded, Object decorations) {
            this(templateId, name, category, size, sides, colours, designable, designsRemaining, designsPerMonth, photos,
                stocks, changesIncluded, decorations, null);
        }

        public Setup(String templateId, String name, String category, String size, List<Side> sides,
                     Object colours, boolean designable, Long designsRemaining, Integer designsPerMonth,
                     List<String> photos, Object stocks, int changesIncluded) {
            this(templateId, name, category, size, sides, colours, designable, designsRemaining, designsPerMonth, photos,
                stocks, changesIncluded, List.of());
        }

        public Setup(String templateId, String name, String category, String size, List<Side> sides,
                     Object colours, boolean designable, Long designsRemaining, Integer designsPerMonth, List<String> photos) {
            this(templateId, name, category, size, sides, colours, designable, designsRemaining, designsPerMonth, photos,
                List.of(), CHANGES_INCLUDED, List.of());
        }
    }

    public Setup setup(String clientRef, String templateId) {
        PrintTemplate t = printable(templateId);
        Map<String, Object> choices = resources.choicesFor(t);
        List<Side> sides = sides(t);
        Object stocks = choices.get("stocks");
        Object decorations = choices.get("decorations");
        if (AcceptedKinds.printsAsIs(t)) {
            // Printed from the client's own file: nothing is designed, so no design is used. The
            // photos show their own file on the book from the Design step on;
            // Options shows the catalogue photos, as for any product.
            String file = ownFile(clientRef, t);
            List<String> catalogue = photoUrls(t, clientRef, null);
            return new Setup(t.getId(), t.getName(), t.getCategory(), sides.isEmpty() ? null : sides.get(0).size(), sides,
                colours(t, choices.get("colours")), false, null, null, file == null ? catalogue : photoUrls(t, clientRef, file),
                stocks == null ? List.of() : stocks, 0, List.of(), madeFrom(t), file, catalogue);
        }
        DesignAllowance.Allowance a = resources.allowance(clientRef).orElse(null);
        return new Setup(t.getId(), t.getName(), t.getCategory(), sides.isEmpty() ? null : sides.get(0).size(), sides,
            colours(t, choices.get("colours")), designable(t), a == null ? null : a.remaining(), a == null ? null : a.perMonth(),
            photoUrls(t, clientRef, null), stocks == null ? List.of() : stocks, CHANGES_INCLUDED, decorations == null ? List.of() : decorations);
    }

    /** The offered colours as {key, label, hex}; hex only when the product's swatches name it. */
    private List<Map<String, String>> colours(PrintTemplate t, Object offered) {
        if (!(offered instanceof List<?> list)) return List.of();
        List<MockupColours.Swatch> swatches = MockupColours.of(t.getOptionsSchemaJson(), resources.offeredColours(t));
        List<Map<String, String>> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) continue;
            String key = String.valueOf(m.get("key"));
            Map<String, String> c = new java.util.LinkedHashMap<>();
            c.put("key", key);
            c.put("label", m.get("label") == null ? key : String.valueOf(m.get("label")));
            MockupColours.find(swatches, key).map(MockupColours.Swatch::hex).ifPresent(h -> c.put("hex", h));
            out.add(c);
        }
        return out;
    }

    /**
     * The product's photos for the client, their sector's first: the catalogue photos (the same URLs
     * the catalogue cards use), or with {@code assetId} the client's file on each.
     */
    private List<String> photoUrls(PrintTemplate t, String clientRef, String assetId) {
        ai.genesisbrands.fulfilment.photos.ProductPhotoService ps = photos == null ? null : photos.getIfAvailable();
        if (ps == null) return List.of();
        return ps.forTemplate(t, clientRef).stream()
            .map(p -> assetId == null
                ? "/api/client/templates/" + t.getId() + "/photos/" + p.getId() + "?v=" + p.version()
                : "/api/client/library/assets/" + assetId + "/mockups/" + t.getId() + "/" + p.getId() + "?v=" + p.version())
            .toList();
    }

    /** The client's own file of a kind the template prints as it is (their brand book's print copy), or null. */
    private String ownFile(String clientRef, PrintTemplate t) {
        if (library == null) return null;
        try {
            return library.printFileOfKind(clientRef, AcceptedKinds.of(t)).orElse(null);
        } catch (LibraryService.PrintFileException | OrderException e) {
            log.info("No file of {} to show on {} yet: {}", AcceptedKinds.of(t), t.getId(), e.getMessage());
            return null;
        }
    }

    /** Makes a draft: one design round, the agent's design when the template has one, the chosen colour. */
    public ProductService.Product create(String clientRef, String templateId, String colour, String instructions) {
        return create(clientRef, templateId, colour, instructions, ArtDirection.SHOP_DEFAULT);
    }

    /** {@link #create} from a named origin (Shop, Consultant, a logo version, a connector, the kit). */
    public ProductService.Product create(String clientRef, String templateId, String colour, String instructions,
                                         ArtDirection direction) {
        return create(clientRef, templateId, colour, null, instructions, direction);
    }

    /**
     * {@link #create} with the material ({@code stock}) too. The design is charged here ("Make it");
     * its preview goes straight onto the product's photos (in the chosen colour) for review. The
     * proof itself is rendered when the client approves, so the shelf keeps it a draft until then.
     */
    public ProductService.Product create(String clientRef, String templateId, String colour, String stock,
                                         String instructions, ArtDirection direction) {
        return create(clientRef, templateId, colour, null, stock, instructions, direction);
    }

    /**
     * {@link #create} where the buyer may choose the colour at order: {@code colours} lists the ones
     * offered ({@code colour} is the default). The design is asked to read on every one of them.
     */
    public ProductService.Product create(String clientRef, String templateId, String colour, List<String> colours,
                                         String stock, String instructions, ArtDirection direction) {
        return create(clientRef, templateId, colour, colours, stock, null, instructions, direction);
    }

    /**
     * {@link #create} with the decoration too (embroidered or printed, when the product offers a
     * choice): the design is made for that decoration's limits. Blank means the default.
     */
    public ProductService.Product create(String clientRef, String templateId, String colour, List<String> colours,
                                         String stock, String decoration, String instructions, ArtDirection direction) {
        PrintTemplate raw = printable(templateId);
        if (AcceptedKinds.printsAsIs(raw)) return fromOwnFile(clientRef, raw, stock);
        String deco = decoration == null || decoration.isBlank() ? null : decoration.trim();
        if (deco != null && Decorations.find(raw.getPrintSpecJson(), deco).isEmpty()) {
            throw OrderException.invalid("'" + deco + "' is not an available decoration.");
        }
        PrintTemplate t = Decorations.effective(raw, deco);
        resources.requireDesignRound(clientRef);
        List<String> buyer = colours == null ? List.of()
            : colours.stream().filter(c -> c != null && !c.isBlank()).distinct().toList();
        String ask = text(instructions);
        if (buyer.size() > 1) {
            String names = String.join(", ", buyer);
            String note = "This product is sold in several colours (" + names + "), chosen by the buyer: "
                + "use a logo colour way and colours that read clearly on every one of them.";
            ask = ask == null ? note : ask + "\n" + note;
        }
        String artwork = designable(t) ? design(clientRef, t, ask, null, null, direction) : null;
        ClientResource r = resources.createFromTemplate(clientRef, t.getId());
        if (artwork != null) r = resources.replaceArtwork(clientRef, r.getId(), artwork);
        if (ask != null) {
            // every later round of changes is designed with the same brief
            r.setInstructions(ask);
            resourceRows.save(r);
        }
        Map<String, Object> picked = new java.util.LinkedHashMap<>();
        if (colour != null && !colour.isBlank()) picked.put("colour", colour);
        if (buyer.size() > 1) picked.put("colours", buyer);
        if (stock != null && !stock.isBlank()) picked.put("stock", stock);
        if (deco != null) picked.put(Decorations.OPTION, deco);
        if (!picked.isEmpty()) {
            try {
                // the design was made for this decoration, so it needs no further check
                resources.setOptions(clientRef, r.getId(), picked, true);
            } catch (OrderException e) {
                log.info("Draft {} kept the default options: {}", r.getId(), e.getMessage());
            }
        }
        return products.get(clientRef, r.getId());
    }

    static final String REFRESH_FEEDBACK = "The brand changed since this was made. Use the current logo, colours, fonts "
        + "and words, and keep the message and layout otherwise.";

    /**
     * "Your brand changed": a new draft of this product made from the current brand, keeping its
     * content and colour. The old product is untouched (it may be ordered) until the client
     * accepts the new one and retires the old. Uses one design, like any draft.
     */
    public ProductService.Product refresh(String clientRef, String id) {
        ClientResource old = resources.get(clientRef, id);
        if (old.getRetiredAt() != null) throw OrderException.conflict("This product is retired. Restore it first.");
        Object decoration = resources.optionsOf(old).get(Decorations.OPTION);
        PrintTemplate t = Decorations.effective(printable(old.getTemplateId()), decoration);
        resources.requireDesignRound(clientRef);
        String artwork = designable(t) ? design(clientRef, t, old.getInstructions(), REFRESH_FEEDBACK, resources.contentOf(clientRef, old),
            ArtDirection.of(ArtDirection.REFRESH)) : null;
        ClientResource r = resources.createFromTemplate(clientRef, t.getId());
        if (artwork != null) r = resources.replaceArtwork(clientRef, r.getId(), artwork);
        if (old.getInstructions() != null) {
            r.setInstructions(old.getInstructions());
            resourceRows.save(r);
        }
        Map<String, Object> oldOptions = products.get(clientRef, old.getId()).options();
        Object colour = oldOptions.get("colour");
        if ((colour instanceof String c && !c.isBlank()) || decoration != null) {
            Map<String, Object> keep = new java.util.LinkedHashMap<>();
            if (colour instanceof String c && !c.isBlank()) keep.put("colour", c);
            if (oldOptions.get("colours") instanceof List<?> list && list.size() > 1) keep.put("colours", list);
            if (decoration != null) keep.put(Decorations.OPTION, decoration);
            try {
                resources.setOptions(clientRef, r.getId(), keep, true);
            } catch (OrderException e) {
                log.info("Refreshed draft {} kept the default colour: {}", r.getId(), e.getMessage());
            }
        }
        return products.get(clientRef, r.getId());
    }

    /**
     * A round of changes: the agent revises the current design with the client's feedback. Each
     * design includes {@value #CHANGES_INCLUDED} rounds; later rounds use another design each.
     */
    public ProductService.Product change(String clientRef, String id, String feedback) {
        return change(clientRef, id, feedback, ArtDirection.SHOP_DEFAULT);
    }

    /** {@link #change} from a named origin (the Consultant follows the client's words closely). */
    public ProductService.Product change(String clientRef, String id, String feedback, ArtDirection direction) {
        String fb = text(feedback);
        if (fb == null) throw OrderException.invalid("Say what to change.");
        ClientResource r = resources.get(clientRef, id);
        if (r.getRetiredAt() != null) throw OrderException.conflict("This product is retired. Restore it to change it.");
        if (ClientResource.ORDERED.equals(r.getStatus())) {
            throw OrderException.conflict("This item has been ordered and can no longer be changed.");
        }
        PrintTemplate t = Decorations.effective(resources.templateOf(r), resources.optionsOf(r));
        if (!designable(t)) {
            throw OrderException.conflict("This product is laid out from your brand automatically, so it cannot take instructions.");
        }
        int used = r.getChangesUsed() == null ? 0 : r.getChangesUsed();
        boolean included = used < CHANGES_INCLUDED;
        if (!included) resources.requireDesignRound(clientRef);
        String previousAsset = r.getAssetId();
        AssetGenerationService.AssetResult made = designResult(clientRef, t, r.getInstructions(), fb,
            resources.contentOf(clientRef, r), direction);
        String artwork = made.assetId();
        noteChange(clientRef, artwork, made);
        // a change the designer could make none of (it needs details the client has not given) is not counted
        boolean counted = !"none".equals(made.changeMade());
        if (!included && counted) resources.useDesignRound(clientRef);
        ClientResource now = resources.replaceArtwork(clientRef, id, artwork);
        // a paid round starts a fresh set of included changes
        if (counted) now.setChangesUsed(included ? used + 1 : 0);
        resourceRows.save(now);
        keepRound(clientRef, now, previousAsset);
        return products.get(clientRef, id);
    }

    /**
     * Changes how the product is decorated (embroidered or printed). Like a new material, the
     * approval is withdrawn. When the new decoration has different layout limits (stitches need
     * bigger text and fewer colours than print), the design is made again for them from the
     * current one, without using a design, and the earlier rounds (made for the old limits) are
     * archived. A product laid out from the brand alone is re-laid out at its next proof.
     */
    public ProductService.Product redecorate(String clientRef, String id, String decoration) {
        String key = decoration == null ? "" : decoration.trim();
        ClientResource r = resources.get(clientRef, id);
        if (r.getRetiredAt() != null) throw OrderException.conflict("This product is retired. Restore it to change it.");
        if (ClientResource.ORDERED.equals(r.getStatus())) {
            throw OrderException.conflict("This item has been ordered and can no longer be changed.");
        }
        PrintTemplate raw = resources.templateOf(r);
        Decorations.Option to = Decorations.find(raw.getPrintSpecJson(), key)
            .orElseThrow(() -> OrderException.invalid("'" + key + "' is not an available decoration."));
        Map<String, Object> options = new java.util.LinkedHashMap<>(resources.optionsOf(r));
        Object from = options.get(Decorations.OPTION);
        if (Decorations.find(raw.getPrintSpecJson(), from).map(o -> o.key().equals(to.key())).orElse(false)) {
            return products.get(clientRef, id);
        }
        if (r.getAssetId() != null && Decorations.limitsDiffer(raw.getPrintSpecJson(), from, to.key())) {
            PrintTemplate t = Decorations.effective(raw, to.key());
            if (!designable(t)) {
                throw OrderException.conflict("This design cannot be made again for " + to.label().toLowerCase(Locale.ROOT) + " right now.");
            }
            String artwork = design(clientRef, t, r.getInstructions(), redecorateFeedback(to), resources.contentOf(clientRef, r),
                ArtDirection.SHOP_DEFAULT);
            ClientResource now = resources.replaceArtwork(clientRef, id, artwork);
            dropRounds(clientRef, now);
            now.setChangesUsed(0);
            resourceRows.save(now);
        }
        options.put(Decorations.OPTION, to.key());
        resources.setOptions(clientRef, id, options, true);
        return products.get(clientRef, id);
    }

    /** Picks a colour a merch design reads on; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.library.DesignTones tones;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTones(@org.springframework.context.annotation.Lazy ai.genesisbrands.fulfilment.library.DesignTones tones) {
        this.tones = tones;
    }

    /** What the designer is told when an admin remakes a design after a fix on our side. */
    static final String REMAKE_FEEDBACK = "Make this design again from the current brand. Use the brand name exactly as the "
        + "brand kit gives it, never with a legal form (Ltd, LLC, Inc), and use the brand's real logo version.";

    /**
     * Admin only: a new design for a product after a fault on our side (a wrong logo, a legal form
     * in the name). It uses none of the client's designs or changes, keeps the current artwork as
     * an earlier round the client can switch back to, and withdraws an approval like any change.
     */
    public ProductService.Product remake(String id, String note) {
        return remake(id, note, false);
    }

    /**
     * {@link #remake(String, String)}; {@code fresh} designs from the brief alone instead of revising
     * the current content, for a design whose whole approach was held back by a fault on our side.
     * A merch product without a chosen colour also moves to a colour the new design reads on.
     */
    public ProductService.Product remake(String id, String note, boolean fresh) {
        ClientResource r = resourceRows.findById(id).orElseThrow(() -> OrderException.notFound("No such product."));
        String clientRef = r.getClientRef();
        if (r.getRetiredAt() != null) throw OrderException.conflict("This product is retired.");
        if (ClientResource.ORDERED.equals(r.getStatus())) throw OrderException.conflict("This item has been ordered.");
        PrintTemplate t = Decorations.effective(resources.templateOf(r), resources.optionsOf(r));
        if (!designable(t)) throw OrderException.conflict("This product is laid out from the brand automatically; it re-lays out at its next proof.");
        String fb = text(note) == null ? REMAKE_FEEDBACK : REMAKE_FEEDBACK + " " + text(note);
        String previousAsset = r.getAssetId();
        String artwork = fresh
            ? design(clientRef, t, joinBrief(r.getInstructions(), text(note)), null, null, ArtDirection.of(ArtDirection.KIT))
            : design(clientRef, t, r.getInstructions(), fb, resources.contentOf(clientRef, r), ArtDirection.of(ArtDirection.REFRESH));
        ClientResource now = resources.replaceArtwork(clientRef, id, artwork);
        keepRound(clientRef, now, previousAsset);
        Map<String, Object> options = new java.util.LinkedHashMap<>(resources.optionsOf(now));
        if (tones != null && options.get("colour") == null) {
            try {
                String colour = tones.readableColour(clientRef, t, artwork);
                if (colour != null) {
                    options.put("colour", colour);
                    resources.setOptions(clientRef, id, options, true);
                }
            } catch (RuntimeException e) {
                log.info("Remade {} kept its colour: {}", id, e.getMessage());
            }
        }
        return products.get(clientRef, id);
    }

    /** What the designer is told when the decoration changes: keep the design, fit the new limits. */
    static String redecorateFeedback(Decorations.Option to) {
        String limits = to.decoration().designNote();
        return "This product is now " + to.label() + " instead. Keep the message, logo and layout, and fit them to how it is "
            + "now made" + (limits.isBlank() ? ": full-colour print, so fine detail and smaller text are possible again." : ". " + limits);
    }

    /** At most this many earlier rounds are kept on a draft; older ones are archived. */
    static final int KEPT_ROUNDS = 5;

    /**
     * Goes back to an earlier round of a draft ("v1"): that artwork becomes current and the current
     * one joins the earlier rounds, so the client can switch again. Uses no design round.
     */
    public ProductService.Product useRound(String clientRef, String id, String assetId) {
        ClientResource r = resources.get(clientRef, id);
        if (!ClientResource.DRAFT.equals(r.getStatus()) || r.getRetiredAt() != null) {
            throw OrderException.conflict("Only a draft can go back to an earlier version.");
        }
        List<String> ids = new ArrayList<>(ProductService.roundIds(r.getRoundsJson()));
        if (assetId == null || !ids.remove(assetId)) throw OrderException.notFound("That version is not on this draft.");
        String current = r.getAssetId();
        ClientResource now = resources.replaceArtwork(clientRef, id, assetId);
        if (current != null && !current.equals(assetId)) ids.add(current);
        now.setRoundsJson(writeRounds(ids));
        resourceRows.save(now);
        return products.get(clientRef, id);
    }

    /** Adds the replaced artwork to the draft's earlier rounds, archiving the oldest past {@link #KEPT_ROUNDS}. */
    private void keepRound(String clientRef, ClientResource r, String previousAsset) {
        if (previousAsset == null || previousAsset.equals(r.getAssetId())) return;
        List<String> ids = new ArrayList<>(ProductService.roundIds(r.getRoundsJson()));
        ids.remove(previousAsset);
        ids.add(previousAsset);
        while (ids.size() > KEPT_ROUNDS) archiveRound(clientRef, ids.remove(0), r.getId());
        r.setRoundsJson(writeRounds(ids));
        resourceRows.save(r);
    }

    /** Archives every earlier round of the draft and forgets them (accepted or discarded). */
    private void dropRounds(String clientRef, ClientResource r) {
        List<String> ids = ProductService.roundIds(r.getRoundsJson());
        if (ids.isEmpty()) return;
        ids.forEach(a -> { if (!a.equals(r.getAssetId())) archiveRound(clientRef, a, null); });
        r.setRoundsJson(null);
    }

    private String writeRounds(List<String> ids) {
        if (ids.isEmpty()) return null;
        try {
            return json.writeValueAsString(ids);
        } catch (Exception e) {
            return null;
        }
    }

    /** One included change back on a draft, for a change that did not do what the client asked (admin). */
    public ProductService.Product giveBackChange(String clientRef, String id) {
        ClientResource r = resources.get(clientRef, id);
        int used = r.getChangesUsed() == null ? 0 : r.getChangesUsed();
        if (used <= 0) throw OrderException.conflict("This product has all its included changes left.");
        r.setChangesUsed(used - 1);
        resourceRows.save(r);
        log.info("Gave back one change on product {} ({} -> {} used)", id, used, used - 1);
        return products.get(clientRef, id);
    }

    /**
     * Approves and publishes the draft: its proof is approved (made first if it is not yet), so it
     * is ready to order, and its artwork joins the Brand kit. Free.
     */
    public ProductService.Product accept(String clientRef, String id) {
        ClientResource r = resources.get(clientRef, id);
        if (r.getRetiredAt() != null) throw OrderException.conflict("This product is retired. Restore it first.");
        if (!ProductService.roundIds(r.getRoundsJson()).isEmpty()) {
            dropRounds(clientRef, r);
            r = resourceRows.save(r);
        }
        if (ClientResource.DRAFT.equals(r.getStatus())) resources.proof(clientRef, id, LayoutRenderer.Format.PNG);
        resources.approveProof(clientRef, id);
        if (r.getAssetId() != null) {
            assets.findByIdAndClientRef(r.getAssetId(), clientRef)
                .filter(a -> ClientAsset.STAGE_DRAFT.equals(a.getStage()))
                .ifPresent(a -> {
                    a.setStage(ClientAsset.STAGE_READY);
                    assets.save(a);
                });
        }
        return products.get(clientRef, id);
    }

    /**
     * Throws away a draft that was never accepted: the product goes, and its draft artwork is
     * archived (hidden, not deleted). An accepted product is retired instead.
     */
    public void discard(String clientRef, String id) {
        ClientResource r = resources.get(clientRef, id);
        if (!ClientResource.DRAFT.equals(r.getStatus())) {
            throw OrderException.conflict("Only a draft can be discarded. Retire this product instead.");
        }
        String art = r.getAssetId();
        List<String> earlier = ProductService.roundIds(r.getRoundsJson());
        usages.deleteAll(usages.findByResourceId(r.getId()));
        resourceRows.delete(r);
        archiveRound(clientRef, art, null);
        earlier.forEach(a -> archiveRound(clientRef, a, null));
    }

    // ------------------------------------------------------------ helpers

    private String design(String clientRef, PrintTemplate t, String hints, String feedback, Map<String, Object> previous,
                          ArtDirection direction) {
        return designResult(clientRef, t, hints, feedback, previous, direction).assetId();
    }

    /** Keeps on the new round's artwork what the designer left out of the client's change, and how much it made. */
    private void noteChange(String clientRef, String assetId, AssetGenerationService.AssetResult made) {
        if (made.leftOut().isEmpty() && made.changeMade() == null) return;
        assets.findByIdAndClientRef(assetId, clientRef).ifPresent(a -> {
            if (!made.leftOut().isEmpty()) {
                try {
                    a.setLeftOutJson(json.writeValueAsString(made.leftOut()));
                } catch (Exception e) {
                    log.warn("Could not keep the left-out details of {}: {}", assetId, e.getMessage());
                }
            }
            a.setChangeMade(made.changeMade());
            assets.save(a);
        });
    }

    private AssetGenerationService.AssetResult designResult(String clientRef, PrintTemplate t, String hints, String feedback,
                                                            Map<String, Object> previous, ArtDirection direction) {
        AssetGenerationService g = generation.getIfAvailable();
        if (g == null) throw new OrderException(503, "Designing is not available right now.");
        AssetGenerationService.AssetResult result;
        try {
            result = g.designForTemplate(t, clientRef, hints, feedback, previous, direction);
        } catch (RuntimeException e) {
            log.warn("Design for template {} failed: {}", t.getId(), e.getMessage());
            throw new OrderException(502, "The design could not be made. Please try again.");
        }
        if (result.assetId() == null) throw new OrderException(502, "The design could not be saved. Please try again.");
        assets.findByIdAndClientRef(result.assetId(), clientRef).ifPresent(a -> {
            a.setStage(ClientAsset.STAGE_DRAFT);
            assets.save(a);
        });
        return result;
    }

    /**
     * Archives the artwork of an earlier round when nothing else prints it and it was made for
     * this product's template by a design round (never a kit asset the client made elsewhere).
     */
    private void archiveRound(String clientRef, String assetId, String keepFor) {
        if (assetId == null) return;
        ClientAsset a = assets.findByIdAndClientRef(assetId, clientRef).orElse(null);
        if (a == null || a.getTemplateId() == null || a.getProducedBy() == null) return;
        boolean used = resources.list(clientRef).stream()
            .anyMatch(x -> assetId.equals(x.getAssetId()) && !Objects.equals(x.getId(), keepFor));
        if (used) return;
        a.setStage(ClientAsset.STAGE_ARCHIVED);
        assets.save(a);
    }

    private static String joinBrief(String brief, String note) {
        if (brief == null) return note;
        return note == null ? brief : brief + "\n" + note;
    }

    /** Instructions are optional; trimmed and capped. */
    static String text(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
    }

    /**
     * A product that prints the client's own finished file as it is (the brand book as a book): a
     * print copy of their file goes on it. No design is made and none is used.
     */
    ProductService.Product fromOwnFile(String clientRef, PrintTemplate t, String stock) {
        LibraryService lib = library;
        if (lib == null) throw OrderException.invalid("This product cannot be made right now.");
        String assetId;
        try {
            assetId = lib.printFileOfKind(clientRef, AcceptedKinds.of(t)).orElseThrow(() ->
                OrderException.invalid("Your " + madeFrom(t) + " is not ready yet. It appears in your Brand kit when it is."));
        } catch (LibraryService.PrintFileException e) {
            throw e.status() == 404 ? OrderException.notFound(e.getMessage()) : OrderException.invalid(e.getMessage());
        }
        ClientResource r = resources.create(clientRef, assetId, t.getId());
        if (stock != null && !stock.isBlank()) {
            try {
                resources.setOptions(clientRef, r.getId(), Map.of("stock", stock));
            } catch (OrderException e) {
                log.info("Book {} kept the default paper: {}", r.getId(), e.getMessage());
            }
        }
        return products.get(clientRef, r.getId());
    }

    /** "brand book" for a template that prints brand-book files; the kind's words otherwise. */
    static String madeFrom(PrintTemplate t) {
        List<String> kinds = AcceptedKinds.of(t);
        return kinds.isEmpty() ? null : kinds.get(0).replace('-', ' ');
    }

    private LibraryService library;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLibrary(@org.springframework.context.annotation.Lazy LibraryService library) {
        this.library = library;
    }

    private PrintTemplate printable(String templateId) {
        if (templateId == null || templateId.isBlank()) throw OrderException.invalid("Choose a product to design.");
        PrintTemplate t = templates.findById(templateId).filter(PrintTemplate::isActive)
            .orElseThrow(() -> OrderException.notFound("Template not found."));
        if (t.isDigitalOnly()) throw OrderException.invalid("That template is digital only and cannot be printed.");
        return t;
    }

    /**
     * Instructions apply when the template's agent is installed and offered to clients, as a
     * live-view card or Consultant only (the product orchestrator reaches it the way Consultant
     * tools do; asset agents default to Consultant only, with no dashboard card).
     */
    boolean designable(PrintTemplate t) {
        AssetGenerationService g = generation.getIfAvailable();
        if (g == null || !g.canDesign(t)) return false;
        AgentCatalogService c = catalog.getIfAvailable();
        return c == null || c.isAvailableForCustomerTools(t.getProducedBy());
    }

    List<Side> sides(PrintTemplate t) {
        if (t.getPrintSpecJson() == null || t.getPrintSpecJson().isBlank()) return List.of();
        try {
            PrintSpec spec = PrintSpec.parse(t.getPrintSpecJson(), json);
            String unit = spec.unit().name().toLowerCase(Locale.ROOT);
            List<Side> out = new ArrayList<>();
            for (PrintSpec.Face f : spec.faces()) {
                out.add(new Side(f.key(), f.label(), num(spec.trimW()) + " × " + num(spec.trimH()) + " " + unit));
            }
            return out;
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    private static String num(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }
}
