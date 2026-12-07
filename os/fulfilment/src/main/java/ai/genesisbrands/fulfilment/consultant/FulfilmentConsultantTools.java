package ai.genesisbrands.fulfilment.consultant;

import ai.genesisbrands.fulfilment.ChatProofApproval;
import ai.genesisbrands.fulfilment.ChatProofApprovalRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.basket.BasketService;
import ai.genesisbrands.fulfilment.connect.FulfilmentClientApi;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import ai.genesisbrands.service.ConsultantToolProvider;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Lets the customer Consultant make, price, proof and order print resources for the client in the
 * chat. The client id comes only from the server-side chat origin (the two-argument
 * {@code toolsFor}); no tool argument names a client, and with no client there are no tools.
 * <p>
 * Ordering is gated twice. {@code approve_proof} needs the client's own words ({@code
 * clientConfirmation}) and records a {@link ChatProofApproval} server-side; {@code place_order}
 * refuses unless that record matches the resource's current approval, the resource is APPROVED,
 * and a quote id, shipping address id and idempotency key are given. The order keeps the same
 * one-hour hold and confirmation email as one placed on the dashboard. A template made by an
 * agent is reachable only when that agent passes {@code requireAvailableForCustomerTools}.
 */
@Component
@ConditionalOnClass(name = "ai.genesisbrands.service.ConsultantToolProvider")
public class FulfilmentConsultantTools implements ConsultantToolProvider {

    private final ResourceService resources;
    private final PrintOrderService orders;
    private final FulfilmentClientApi api;
    private final ChatProofApprovalRepository approvals;
    private final AgentCatalogService catalog;
    private final PrintTemplateRepository templates;

    public FulfilmentConsultantTools(ResourceService resources, PrintOrderService orders, FulfilmentClientApi api,
                                     ChatProofApprovalRepository approvals, AgentCatalogService catalog,
                                     PrintTemplateRepository templates) {
        this.resources = resources;
        this.orders = orders;
        this.api = api;
        this.approvals = approvals;
        this.catalog = catalog;
        this.templates = templates;
    }

    private BasketService basket;

    /** Optional: lets the Consultant put a product in the client's basket. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setBasket(BasketService basket) {
        this.basket = basket;
    }

    public record NoInput() {}

    public record BasketInput(@JsonPropertyDescription("Resource id of one of the client's products") String resourceId,
                              @JsonPropertyDescription("How many; leave out for the product's smallest quantity") Integer quantity,
                              @JsonPropertyDescription("Optional picks for this line only: size, colour (one the product was approved on), rush")
                              Map<String, Object> options) {}

    public record MakeInput(@JsonPropertyDescription("Asset id from list_assets") String assetId,
                            @JsonPropertyDescription("Template id from list_templates") String templateId) {}

    public record QuoteInput(@JsonPropertyDescription("Resource id from make_resource") String resourceId,
                             @JsonPropertyDescription("Option values by key (size, stock, colour, decoration), from the template's optionChoices; may be empty")
                             Map<String, Object> options,
                             @JsonPropertyDescription("How many to print") Integer quantity) {}

    public record ResourceInput(@JsonPropertyDescription("Resource id") String resourceId) {}

    public record ApproveInput(@JsonPropertyDescription("Resource id") String resourceId,
                               @JsonPropertyDescription("The client's own words saying they approve this proof. Never write this yourself.")
                               String clientConfirmation) {}

    public record PlaceInput(@JsonPropertyDescription("Resource id") String resourceId,
                             @JsonPropertyDescription("Quote id from quote_resource") String quoteId,
                             @JsonPropertyDescription("Shipping address id from list_shipping_addresses") String shippingAddressId,
                             @JsonPropertyDescription("A unique string for this order; reuse it only to retry the same order") String idempotencyKey) {}

    @Override
    public List<ToolCallback> toolsFor(String subjectId) {
        return List.of();
    }

    @Override
    public List<ToolCallback> toolsFor(String subjectId, String clientUserId) {
        if (clientUserId == null || clientUserId.isBlank()) return List.of();
        String c = clientUserId;
        List<ToolCallback> tools = new java.util.ArrayList<>(List.of(
            tool("list_templates", "List the print products the client can make, with a from price.", NoInput.class,
                (NoInput in) -> api.templates(c, this::reachable)),
            tool("list_assets", "List the client's brand-kit assets a print resource can be made from.", NoInput.class,
                (NoInput in) -> api.assets(c)),
            tool("list_shipping_addresses", "List the client's saved shipping addresses.", NoInput.class,
                (NoInput in) -> api.addresses(c)),
            tool("make_resource", "Set up a print resource from one of the client's assets and a template.", MakeInput.class,
                (MakeInput in) -> {
                    PrintTemplate t = templateFor(in.templateId());
                    requireReachable(t);
                    return api.resource(resources.create(c, in.assetId(), in.templateId()));
                }),
            tool("quote_resource", "Set the options and quantity on a resource and price it. Returns a quote id, price and expiry. "
                    + "Changing options withdraws any earlier proof approval.", QuoteInput.class,
                (QuoteInput in) -> {
                    if (in.options() != null && !in.options().isEmpty()) resources.setOptions(c, in.resourceId(), in.options());
                    return api.quote(resources.quote(c, in.resourceId(), in.quantity(), null), in.resourceId());
                }),
            tool("show_proof", "Prepare the proof and give the client the link to look at it. They must see it before approving.",
                ResourceInput.class, (ResourceInput in) -> {
                    resources.proof(c, in.resourceId(), ai.genesisbrands.fulfilment.LayoutRenderer.Format.PNG);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("proofUrl", "/api/client/resources/" + in.resourceId() + "/proof?format=png");
                    out.put("note", "Show this link to the client and ask whether they approve it.");
                    return out;
                }),
            tool("approve_proof", "Record that the client approved the proof. Only call it after the client has seen the proof "
                    + "and clearly said yes in this chat; pass their words as clientConfirmation.", ApproveInput.class,
                (ApproveInput in) -> approve(c, in)),
            tool("place_order", "Place the print order. Refused unless the client approved this resource's proof in this chat, "
                    + "and a quote id, shipping address id and idempotency key are given. The order is held for an hour "
                    + "and the client is emailed.", PlaceInput.class,
                (PlaceInput in) -> place(c, in))));
        if (basket != null) {
            tools.add(tool("add_to_basket", "Put one of the client's products in their basket for the brand they have open, so they can "
                    + "check several products out together. The same product with the same picks adds to that line. Nothing is "
                    + "ordered or charged; the client checks out themselves.", BasketInput.class,
                (BasketInput in) -> addToBasket(c, in)));
        }
        return tools;
    }

    Object addToBasket(String client, BasketInput in) {
        if (blank(in.resourceId())) throw OrderException.invalid("A resource id is required.");
        ClientResource r = resources.get(client, in.resourceId());
        templates.findById(r.getTemplateId()).ifPresent(this::requireReachable);
        BasketService.BasketView v = basket.add(client, in.resourceId(), in.quantity(), in.options());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("added", true);
        out.put("activeLines", v.counts().active());
        out.put("savedLines", v.counts().saved());
        out.put("subtotal", v.subtotal());
        out.put("currency", v.currency());
        out.put("canCheckout", v.canCheckout());
        out.put("needsApproval", v.blockers());
        out.put("note", "Tell the client it is in their basket; they check out from the basket themselves.");
        return out;
    }

    Object approve(String client, ApproveInput in) {
        if (in.clientConfirmation() == null || in.clientConfirmation().isBlank()) {
            throw OrderException.invalid("Ask the client to confirm in their own words before approving.");
        }
        ClientResource r = resources.approveProof(client, in.resourceId());
        ChatProofApproval a = new ChatProofApproval();
        a.setClientRef(client);
        a.setResourceId(r.getId());
        a.setProofApprovedAt(r.getProofApprovedAt());
        a.setConfirmation(in.clientConfirmation().length() > 1000 ? in.clientConfirmation().substring(0, 1000) : in.clientConfirmation());
        approvals.save(a);
        return api.resource(r);
    }

    Object place(String client, PlaceInput in) {
        if (blank(in.resourceId()) || blank(in.quoteId()) || blank(in.shippingAddressId()) || blank(in.idempotencyKey())) {
            throw OrderException.invalid("A resource id, quote id, shipping address id and idempotency key are all required.");
        }
        ClientResource r = resources.get(client, in.resourceId());
        if (!ClientResource.APPROVED.equals(r.getStatus()) && !ClientResource.ORDERED.equals(r.getStatus())) {
            throw OrderException.conflict("The proof is not approved yet.");
        }
        if (r.getProofApprovedAt() == null
            || !approvals.existsByClientRefAndResourceIdAndProofApprovedAt(client, r.getId(), r.getProofApprovedAt())) {
            throw OrderException.conflict("The client has not approved this proof in the chat. Show the proof and ask for their approval first.");
        }
        return api.placed(resources.order(client, in.resourceId(), in.quoteId(), in.shippingAddressId(), in.idempotencyKey()));
    }

    private PrintTemplate templateFor(String templateId) {
        return templates.findById(templateId == null ? "" : templateId)
            .filter(PrintTemplate::isActive)
            .orElseThrow(() -> OrderException.notFound("That template is not available."));
    }

    private boolean reachable(PrintTemplate t) {
        return blank(t.getProducedBy()) || catalog.isAvailableForCustomerTools(t.getProducedBy());
    }

    private void requireReachable(PrintTemplate t) {
        if (!blank(t.getProducedBy())) catalog.requireAvailableForCustomerTools(t.getProducedBy());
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
