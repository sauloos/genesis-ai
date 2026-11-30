package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ShippingAddress;
import ai.genesisbrands.fulfilment.ShippingAddressRepository;
import ai.genesisbrands.fulfilment.orders.ClientOrderController;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.resources.ClientResourceController;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The client-safe read shapes shared by the Consultant tools and the connectors, so the two
 * outside doors show a client exactly what the dashboard does: our names and prices, never a
 * partner, SKU or cost. Every method takes the already-authenticated {@code clientRef}.
 */
@Service
public class FulfilmentClientApi {

    private final PrintTemplateRepository templates;
    private final ClientAssetRepository assets;
    private final ShippingAddressRepository addresses;
    private final ResourceService resources;
    private final PricingService pricing;
    private final PrintOrderService orders;

    public FulfilmentClientApi(PrintTemplateRepository templates, ClientAssetRepository assets,
                               ShippingAddressRepository addresses, ResourceService resources,
                               PricingService pricing, PrintOrderService orders) {
        this.templates = templates;
        this.assets = assets;
        this.addresses = addresses;
        this.resources = resources;
        this.pricing = pricing;
        this.orders = orders;
    }

    public record TemplateView(String id, String name, String category, String assetKind,
                               Map<String, Object> optionChoices, BigDecimal fromPrice, String currency) {}

    public record AssetView(String id, String kind, String label, String stage) {}

    public record AddressView(String id, String label, String name, String line1, String city, String country,
                              boolean defaultAddress) {}

    /** Active, printable templates with the "from" price; {@code allowed} drops templates the caller may not reach. */
    public List<TemplateView> templates(String clientRef, Predicate<PrintTemplate> allowed) {
        String currency = currencyFor(clientRef);
        return templates.findByActiveTrueOrderByCategoryAscNameAsc().stream()
            .filter(t -> !t.isDigitalOnly())
            .filter(allowed)
            .map(t -> new TemplateView(t.getId(), t.getName(), t.getCategory(), t.getAssetKind(),
                ClientResourceController.choices(t.getOptionsSchemaJson()),
                safeFromPrice(t, currency), currency))
            .toList();
    }

    public List<AssetView> assets(String clientRef) {
        return assets.findByClientRefOrderByCreatedAtDesc(clientRef).stream()
            .filter(a -> !ClientAsset.STAGE_ARCHIVED.equals(a.getStage()))
            .map(a -> new AssetView(a.getId(), a.getKind(), a.getLabel(), a.getStage()))
            .toList();
    }

    public List<AddressView> addresses(String clientRef) {
        return addresses.findByClientRefOrderByCreatedAtAsc(clientRef).stream()
            .map(a -> new AddressView(a.getId(), a.getLabel(), a.getName(), a.getLine1(), a.getCity(), a.getCountry(),
                a.isDefaultAddress()))
            .toList();
    }

    public ClientResourceController.ResourceView resource(ClientResource r) {
        PrintTemplate t = resources.templateOf(r);
        return new ClientResourceController.ResourceView(r.getId(), r.getAssetId(), r.getTemplateId(), t.getName(),
            t.getCategory(), resources.optionsOf(r), ClientResourceController.choices(t.getOptionsSchemaJson()),
            r.getStatus(), r.getProofApprovedAt(), resources.renderingAvailable(), r.getCreatedAt());
    }

    public ClientResourceController.QuoteView quote(Quote q, String resourceId) {
        var line = q.lines().stream().filter(l -> resourceId.equals(l.resourceId())).findFirst().orElse(q.lines().get(0));
        return new ClientResourceController.QuoteView(q.id(), q.expiresAt(), q.shipping(), q.tax(), q.total(),
            q.currency(), line.unitPrice(), line.lineTotal(), line.quantity(), line.freeUnits(), null, null);
    }

    public ClientOrderController.OrderView order(PrintOrder o) {
        Instant now = Instant.now();
        boolean cancellable = PrintOrder.ORDERED.equals(o.getStatus()) && o.getSubmittedAt() == null
            && o.getHoldUntil() != null && now.isBefore(o.getHoldUntil());
        var lines = orders.linesOf(o.getId()).stream().map(l -> new ClientOrderController.LineView(l.getResourceId(),
            l.getQuantity(), l.getUnitPrice(), l.getLineTotal(), l.getStatus(), l.getTrackingNumber(),
            l.getTrackingUrl(), l.getCarrier())).toList();
        return new ClientOrderController.OrderView(o.getId(), o.getStatus(), o.getCurrency(), o.getSubtotal(),
            o.getShipping(), o.getTax(), o.getTotal(), o.getCreatedAt(), o.getHoldUntil(), cancellable, lines);
    }

    /** What a placement returns: the order and its cancel window. */
    public Map<String, Object> placed(PrintOrder o) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("orderId", o.getId());
        out.put("status", o.getStatus());
        out.put("currency", o.getCurrency());
        out.put("total", o.getTotal());
        out.put("holdUntil", o.getHoldUntil());
        out.put("note", "The order is held until holdUntil. The client was emailed and can cancel until then.");
        return out;
    }

    private String currencyFor(String clientRef) {
        String country = addresses.findByClientRefOrderByCreatedAtAsc(clientRef).stream()
            .filter(ShippingAddress::isDefaultAddress).map(ShippingAddress::getCountry).findFirst().orElse("US");
        return "GB".equalsIgnoreCase(country) ? "GBP" : "USD";
    }

    private BigDecimal safeFromPrice(PrintTemplate t, String currency) {
        try {
            return pricing.fromPrice(t, currency).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
