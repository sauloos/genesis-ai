package ai.genesisbrands.fulfilment.consultant;

import ai.genesisbrands.fulfilment.DesignAllowance;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.products.ProductDrafts;
import ai.genesisbrands.fulfilment.products.ProductService;
import ai.genesisbrands.fulfilment.products.ProductStatus;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import ai.genesisbrands.service.ConsultantActions;
import ai.genesisbrands.service.ConsultantToolProvider;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Lets the customer Consultant make and change the client's products ("My products") in the chat.
 * Anything that spends a design or throws work away is only proposed: the chat shows a card with
 * the cost, and {@link ProductActionHandler} runs it when the client presses Confirm. Accepting a
 * draft is free and needs the client's own words. The client id comes only from the server-side
 * chat origin; a template made by an agent is reachable only when that agent passes
 * {@code requireAvailableForCustomerTools}.
 */
@Component
@ConditionalOnClass(name = "ai.genesisbrands.service.ConsultantToolProvider")
public class ProductConsultantTools implements ConsultantToolProvider {

    private final ProductService products;
    private final ProductDrafts drafts;
    private final ResourceService resources;
    private final PrintTemplateRepository templates;
    private final AgentCatalogService catalog;
    private final ObjectProvider<ConsultantActions> actions;

    public ProductConsultantTools(ProductService products, ProductDrafts drafts, ResourceService resources,
                                  PrintTemplateRepository templates, AgentCatalogService catalog,
                                  ObjectProvider<ConsultantActions> actions) {
        this.products = products;
        this.drafts = drafts;
        this.resources = resources;
        this.templates = templates;
        this.catalog = catalog;
        this.actions = actions;
    }

    public record NoInput() {}

    public record CreateInput(@JsonPropertyDescription("Template id from list_templates") String templateId,
                              @JsonPropertyDescription("Optional colour, one of the template's stocked colours") String colour,
                              @JsonPropertyDescription("What the client wants it to look like, in their words; may be empty") String instructions,
                              @JsonPropertyDescription("Optional logo version key from the brand (e.g. symbol, stacked, wordmark) when the client asked for that version; empty lets the designer choose") String logoVersion) {}

    public record ChangeInput(@JsonPropertyDescription("Product id from list_products") String productId,
                              @JsonPropertyDescription("What to change, in the client's words") String feedback) {}

    public record LogoColourInput(@JsonPropertyDescription("Product id from list_products") String productId,
                                  @JsonPropertyDescription("auto (whatever reads best on each colour), brand (the logo's own colours), dark or light") String tone,
                                  @JsonPropertyDescription("Optional: one product colour (key or name) to change on its own; empty changes every colour") String colour) {}

    public record ProductInput(@JsonPropertyDescription("Product id from list_products") String productId) {}

    public record AcceptInput(@JsonPropertyDescription("Product id from list_products") String productId,
                              @JsonPropertyDescription("The client's own words saying they accept this draft. Never write this yourself.")
                              String clientConfirmation) {}

    @Override
    public List<ToolCallback> toolsFor(String subjectId) {
        return List.of();
    }

    @Override
    public List<ToolCallback> toolsFor(String subjectId, String clientUserId) {
        if (clientUserId == null || clientUserId.isBlank()) return List.of();
        String c = clientUserId;
        return List.of(
            tool("list_products", "List the client's products (\"My products\"): name, product type, status "
                    + "(DRAFT, READY, INCLUDED, ORDERED) and whether the brand changed since it was made.", NoInput.class,
                (NoInput in) -> products.list(c, false).stream().map(ProductConsultantTools::summary).toList()),
            tool("create_product", "Propose making a new product for the client from a template, designed from their brand "
                    + "and their instructions. A card with the cost appears in the chat; nothing is made until the client "
                    + "presses Confirm. Call it once per request.", CreateInput.class,
                (CreateInput in) -> proposeCreate(c, in)),
            tool("change_product", "Propose a round of changes to one of the client's products, following their feedback. "
                    + "A card with the cost appears in the chat; nothing changes until the client presses Confirm.", ChangeInput.class,
                (ChangeInput in) -> proposeChange(c, in)),
            tool("refresh_product", "Propose a new draft of a product whose brand changed since it was made "
                    + "(brandChangedSince in list_products), made from the current brand with the same content. The old product "
                    + "stays as it is until the client accepts the new draft. A card with the cost appears; nothing is made until "
                    + "the client presses Confirm.", ProductInput.class,
                (ProductInput in) -> proposeRefresh(c, in)),
            tool("accept_product", "Approve and publish a draft product so it is ready to order. Only call it after the client has seen "
                    + "the draft and clearly said yes in this chat; pass their words as clientConfirmation.", AcceptInput.class,
                (AcceptInput in) -> accept(c, in)),
            tool("discard_product", "Propose throwing away a draft product the client does not want. A card appears; it is "
                    + "only discarded when the client presses Confirm. Products that were accepted are retired from My products instead.",
                ProductInput.class, (ProductInput in) -> proposeDiscard(c, in)),
            tool("set_logo_colour", "Propose changing the logo colour on a printed product (merch printed without a background): "
                    + "auto, the brand's colours, dark or light, on every product colour or on one. Call logo_colours first to see "
                    + "each colour's tone and which are hard to see. Free, but the product needs approving again. A card appears; "
                    + "nothing changes until the client presses Confirm.", LogoColourInput.class,
                (LogoColourInput in) -> proposeLogoColour(c, in)),
            tool("logo_colours", "The logo colour of one product on each of its colours: the tone used, what Auto would pick, "
                    + "which colours are hard to see, and the tones on offer.", ProductInput.class,
                (ProductInput in) -> logoColours(c, in)));
    }

    private org.springframework.beans.factory.ObjectProvider<ai.genesisbrands.fulfilment.library.DesignTones> tones;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTones(org.springframework.beans.factory.ObjectProvider<ai.genesisbrands.fulfilment.library.DesignTones> tones) {
        this.tones = tones;
    }

    Map<String, Object> logoColours(String c, ProductInput in) {
        var t = tones == null ? null : tones.getIfAvailable();
        if (t == null) throw new OrderException(503, "Logo colours are not available right now.");
        return t.report(c, resources.get(c, in.productId()));
    }

    @SuppressWarnings("unchecked")
    Object proposeLogoColour(String c, LogoColourInput in) {
        String tone = in.tone() == null ? "" : in.tone().trim().toLowerCase(java.util.Locale.ROOT);
        if (!ai.genesisbrands.fulfilment.render.LogoTone.AUTO.equals(tone) && !ai.genesisbrands.fulfilment.render.LogoTone.isTone(tone)) {
            throw OrderException.invalid("The logo colour must be auto, brand, dark or light.");
        }
        ProductService.Product p = products.get(c, in.productId());
        if (ProductStatus.ORDERED.equals(p.status())) throw OrderException.conflict("This product has been ordered and can no longer be changed.");
        Map<String, Object> report = logoColours(c, new ProductInput(p.id()));
        if (!Boolean.TRUE.equals(report.get("supported"))) {
            throw OrderException.conflict("This product prints its whole design with a background, so its logo colour does not change.");
        }
        if (!ai.genesisbrands.fulfilment.render.LogoTone.AUTO.equals(tone) && !((List<String>) report.get("choices")).contains(tone)) {
            throw OrderException.invalid("This logo has no colours of its own; choose dark or light.");
        }
        Map<String, String> params = new TreeMap<>(Map.of("op", ProductActionHandler.LOGO_TONE, "productId", p.id(), "tone", tone));
        String label = null;
        if (!blank(in.colour())) {
            String want = in.colour().trim();
            Map<String, Object> match = ((List<Map<String, Object>>) report.get("colours")).stream()
                .filter(m -> want.equalsIgnoreCase(String.valueOf(m.get("key"))) || want.equalsIgnoreCase(String.valueOf(m.get("label"))))
                .findFirst().orElseThrow(() -> OrderException.invalid("'" + want + "' is not one of this product's colours."));
            if (ai.genesisbrands.fulfilment.render.LogoTone.AUTO.equals(tone)) {
                params.put("tone", "reset");
            }
            params.put("colour", String.valueOf(match.get("key")));
            label = String.valueOf(match.get("label"));
        }
        String what = switch (tone) {
            case "auto" -> "whatever reads best";
            case "brand" -> "the logo's own colours";
            default -> tone;
        };
        store().propose(c, new ConsultantActions.Proposal(ProductActionHandler.TYPE, "Change the logo colour on your " + p.name() + "?",
            "The logo prints in " + what + (label != null ? " on " + label + " only" : " on every colour")
                + ". You approve the product again before it can be ordered.", "Free", null, null, null, params));
        return "A card is now shown under your reply. Nothing changes until the client presses Confirm. Do not call this tool again for the same request.";
    }

    Object proposeCreate(String c, CreateInput in) {
        ProductDrafts.Setup setup = drafts.setup(c, in.templateId());
        PrintTemplate t = templates.findById(setup.templateId()).orElseThrow(() -> OrderException.notFound("Template not found."));
        if (!blank(t.getProducedBy())) catalog.requireAvailableForCustomerTools(t.getProducedBy());
        String[] cost = cost(c);
        Map<String, String> params = new TreeMap<>();
        params.put("op", ProductActionHandler.CREATE);
        params.put("templateId", setup.templateId());
        if (!blank(in.colour())) params.put("colour", in.colour().trim());
        String instructions = setup.designable() ? clip(in.instructions()) : null;
        if (instructions != null) params.put("instructions", instructions);
        if (!blank(in.logoVersion())) params.put("logoVersion", in.logoVersion().trim());
        String detail = "A draft " + setup.name() + (params.containsKey("colour") ? " in " + params.get("colour") : "")
            + (instructions != null ? ", following: “" + instructions + "”"
                : setup.designable() ? ", designed from your brand" : ", laid out from your brand")
            + ". You review it before anything is ordered.";
        store().propose(c, new ConsultantActions.Proposal(ProductActionHandler.TYPE, "Make a " + setup.name() + "?", detail,
            cost[0], cost[1], null, null, params));
        return reply(cost);
    }

    Object proposeChange(String c, ChangeInput in) {
        String feedback = clip(in.feedback());
        if (feedback == null) throw OrderException.invalid("Ask the client what to change first.");
        ProductService.Product p = products.get(c, in.productId());
        if (ProductStatus.ORDERED.equals(p.status())) throw OrderException.conflict("This product has been ordered and can no longer be changed.");
        if (p.retiredAt() != null) throw OrderException.conflict("This product is retired. The client can restore it in My products.");
        int left = p.changesIncluded() - p.changesUsed();
        String[] cost = left > 0
            ? new String[] { "Included (" + left + " of " + p.changesIncluded() + " changes left on this design)", null }
            : cost(c);
        Map<String, String> params = new TreeMap<>(Map.of("op", ProductActionHandler.CHANGE, "productId", p.id(), "feedback", feedback));
        store().propose(c, new ConsultantActions.Proposal(ProductActionHandler.TYPE, "Change your " + p.name() + "?",
            "It is redesigned following: “" + feedback + "”. The current design is archived, not deleted.",
            cost[0], cost[1], null, null, params));
        return reply(cost);
    }

    Object proposeRefresh(String c, ProductInput in) {
        ProductService.Product p = products.get(c, in.productId());
        if (p.retiredAt() != null) throw OrderException.conflict("This product is retired. The client can restore it in My products.");
        String[] cost = cost(c);
        store().propose(c, new ConsultantActions.Proposal(ProductActionHandler.TYPE, "Update your " + p.name() + " to your brand?",
            "A new draft from your current brand, with the same content. Your " + p.name() + " stays as it is until you accept it.",
            cost[0], cost[1], null, null, new TreeMap<>(Map.of("op", ProductActionHandler.REFRESH, "productId", p.id()))));
        return reply(cost);
    }

    Object proposeDiscard(String c, ProductInput in) {
        ProductService.Product p = products.get(c, in.productId());
        if (!"DRAFT".equals(p.workflowStatus())) {
            throw OrderException.conflict("Only a draft can be discarded. The client can retire this product in My products.");
        }
        store().propose(c, new ConsultantActions.Proposal(ProductActionHandler.TYPE, "Discard the draft " + p.name() + "?",
            "It is removed from My products. This cannot be undone.", "Free", null, null, null,
            new TreeMap<>(Map.of("op", ProductActionHandler.DISCARD, "productId", p.id()))));
        return "A card is now shown under your reply. Nothing is discarded until the client presses Confirm. Do not call this tool again for the same request.";
    }

    Object accept(String c, AcceptInput in) {
        if (blank(in.clientConfirmation())) throw OrderException.invalid("Ask the client to confirm in their own words before accepting.");
        return summary(drafts.accept(c, in.productId()));
    }

    private ConsultantActions store() {
        ConsultantActions a = actions.getIfAvailable();
        if (a == null) throw new OrderException(503, "Confirmations are not available right now.");
        return a;
    }

    /** {cost line, blockedReason}; blockedReason null means the client can confirm. */
    String[] cost(String c) {
        DesignAllowance.Allowance a = resources.allowance(c).orElse(null);
        if (a == null || !a.enforced()) return new String[] { "Uses one design", null };
        if (a.remaining() <= 0) {
            return new String[] { "No designs left", "You have used all " + a.perMonth() + " designs for this month. They reset next month." };
        }
        return new String[] { "Uses 1 of your " + a.remaining() + " design" + (a.remaining() == 1 ? "" : "s") + " left this month", null };
    }

    private static String reply(String[] cost) {
        return cost[1] != null
            ? "Proposed, but the client cannot do it right now: " + cost[1] + " A card in the chat says so. Do not retry."
            : "A confirmation card is now shown under your reply with the cost (" + cost[0] + "). Nothing has started: tell the "
                + "client in one short sentence to press Confirm on the card if they want it. Making the draft takes about a minute. "
                + "Do not call this tool again for the same request.";
    }

    static Map<String, Object> summary(ProductService.Product p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id());
        m.put("name", p.name());
        m.put("product", p.templateName());
        m.put("status", p.status());
        if (p.sides() != null && !p.sides().isEmpty()) m.put("sides", p.sides());
        if (p.options() != null && p.options().get("colour") != null) m.put("colour", p.options().get("colour"));
        if (p.outdated()) m.put("brandChangedSince", true);
        return m;
    }

    private static String clip(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > 2000 ? t.substring(0, 2000) : t;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** A tool whose refusals go back to the model as {@code {error}} so it can tell the client. */
    private static <I> ToolCallback tool(String name, String description, Class<I> type, Function<I, Object> body) {
        return FunctionToolCallback.builder(name, (I in) -> {
                try {
                    return body.apply(in);
                } catch (OrderException e) {
                    return Map.of("error", e.getMessage());
                } catch (ResponseStatusException e) {
                    return Map.of("error", e.getReason() != null ? e.getReason() : e.getStatusCode().toString());
                }
            })
            .description(description)
            .inputType(type)
            .build();
    }
}
