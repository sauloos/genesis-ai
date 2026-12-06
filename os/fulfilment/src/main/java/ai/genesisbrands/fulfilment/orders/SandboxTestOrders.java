package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.routing.PartnerVariants;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.PrintPartnerException;
import ai.genesisbrands.platform.print.ShipTo;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Admin test orders: sends one item to a print partner that is in sandbox mode (Gelato makes it a
 * draft order), with the same print files a real order would get. It never takes payment, never
 * spends print credit and never saves a {@code PrintOrder}; a partner that is live is refused.
 */
@Service
public class SandboxTestOrders {

    public record Request(String clientRef, String resourceId, String assetId, String templateId, String partnerId,
                          Map<String, String> options, Integer quantity, String currency, ShipTo shipTo) {}

    public record Result(String partnerId, boolean sandbox, String sku, String partnerRef, String state,
                         String message, Integer pageCount, Map<String, String> printFiles) {}

    private final ObjectProvider<PrintPartner> partners;
    private final ClientResourceRepository resources;
    private final ClientAssetRepository assets;
    private final PrintTemplateRepository templates;
    private final ObjectProvider<PrintFileLinks> fileLinks;
    private PreparedPrintFiles prepared;

    public SandboxTestOrders(ObjectProvider<PrintPartner> partners, ClientResourceRepository resources,
                             ClientAssetRepository assets, PrintTemplateRepository templates,
                             ObjectProvider<PrintFileLinks> fileLinks) {
        this.partners = partners;
        this.resources = resources;
        this.assets = assets;
        this.templates = templates;
        this.fileLinks = fileLinks;
    }

    @Autowired(required = false)
    public void setPreparedPrintFiles(PreparedPrintFiles prepared) {
        this.prepared = prepared;
    }

    public Result place(Request r) {
        if (r == null || r.partnerId() == null || r.partnerId().isBlank()) throw OrderException.invalid("Name the partner.");
        PrintPartner p = partners.stream().filter(x -> x.partnerId().equals(r.partnerId().trim())).findFirst()
            .orElseThrow(() -> OrderException.invalid("Unknown partner: " + r.partnerId()));
        if (!p.sandbox()) throw new OrderException(409, p.displayName() + " is live, not in sandbox; test orders are refused.");
        if (!p.configured()) throw new OrderException(409, p.displayName() + " is not configured.");
        ShipTo to = r.shipTo();
        if (to == null || blank(to.name()) || blank(to.line1()) || blank(to.city()) || blank(to.postalCode())
            || blank(to.country()) || blank(to.email())) {
            throw OrderException.invalid("The ship-to needs a name, street, city, postcode, country and email.");
        }
        ClientResource resource = resource(r);
        PrintTemplate template = templates.findById(resource.getTemplateId())
            .orElseThrow(() -> OrderException.notFound("Template not found."));
        Map<String, String> options = r.options() == null ? Map.of() : r.options();
        PartnerVariants.Resolved variant = PartnerVariants.resolve(template, p.partnerId(), options, to.country())
            .orElseThrow(() -> OrderException.invalid(p.displayName() + " has no SKU on this template for these options."));

        Map<String, String> files = null;
        Integer pageCount = null;
        if (prepared != null) {
            try {
                Optional<PreparedPrintFiles.Files> built = prepared.prepare(resource, template, p, variant.sku());
                if (built.isPresent()) {
                    files = built.get().links();
                    pageCount = built.get().pageCount();
                }
            } catch (IllegalArgumentException e) {
                throw new OrderException(422, e.getMessage());
            }
        }
        if (files == null) {
            PrintFileLinks links = fileLinks.getIfAvailable();
            files = links == null ? null : links.linksFor(resource, template, options);
        }
        if (files == null || files.isEmpty()) throw new OrderException(422, "No print files could be made for this item.");

        int qty = r.quantity() == null || r.quantity() < 1 ? 1 : Math.min(r.quantity(), 5);
        String orderId = "test-" + UUID.randomUUID();
        PartnerOrder po = new PartnerOrder(orderId, orderId,
            java.util.List.of(new PartnerOrderLine(orderId + "-1", variant.sku(), qty, variant.options(), files, pageCount)),
            to, blank(r.currency()) ? "USD" : r.currency().trim().toUpperCase(java.util.Locale.ROOT), null);
        try {
            PartnerStatus st = p.submit(po);
            return new Result(p.partnerId(), true, variant.sku(), st.partnerRef(),
                st.state() == null ? null : st.state().name(), st.message(), pageCount, files);
        } catch (PrintPartnerException e) {
            throw new OrderException(502, p.displayName() + " refused the test order: " + e.getMessage());
        }
    }

    /** Cancels a test order at a sandbox partner. */
    public boolean cancel(String partnerId, String partnerRef) {
        PrintPartner p = partners.stream().filter(x -> x.partnerId().equals(partnerId)).findFirst()
            .orElseThrow(() -> OrderException.invalid("Unknown partner: " + partnerId));
        if (!p.sandbox()) throw new OrderException(409, p.displayName() + " is live; cancel from the orders list instead.");
        try {
            return p.cancel(partnerRef);
        } catch (PrintPartnerException e) {
            throw new OrderException(502, e.getMessage());
        }
    }

    private ClientResource resource(Request r) {
        if (!blank(r.resourceId())) {
            ClientResource res = resources.findById(r.resourceId().trim())
                .orElseThrow(() -> OrderException.notFound("Product not found."));
            if (!blank(r.clientRef()) && !r.clientRef().trim().equals(res.getClientRef())) {
                throw OrderException.invalid("That product belongs to another client.");
            }
            return res;
        }
        if (blank(r.clientRef()) || blank(r.assetId()) || blank(r.templateId())) {
            throw OrderException.invalid("Give a resourceId, or a clientRef with an assetId and a templateId.");
        }
        assets.findByIdAndClientRef(r.assetId().trim(), r.clientRef().trim())
            .orElseThrow(() -> OrderException.notFound("That client has no such asset."));
        // Transient: never saved, so the client's product list does not change.
        ClientResource res = new ClientResource();
        res.setId("test-" + UUID.randomUUID());
        res.setClientRef(r.clientRef().trim());
        res.setAssetId(r.assetId().trim());
        res.setTemplateId(r.templateId().trim());
        return res;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
