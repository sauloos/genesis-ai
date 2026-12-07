package ai.genesisbrands.fulfilment.consultant;

import ai.genesisbrands.fulfilment.generation.ArtDirection;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.products.ProductDrafts;
import ai.genesisbrands.fulfilment.products.ProductService;
import ai.genesisbrands.fulfilment.render.LogoTone;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import ai.genesisbrands.service.ConsultantActionHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runs the product actions the Consultant proposed ({@link ProductConsultantTools}) once the client
 * presses Confirm: make a draft, a round of changes, a draft from the current brand, or discard a draft. Every check runs again
 * here through {@link ProductDrafts} (ownership, status, the design allowance), and the template's
 * agent must still be offered to clients. The card then shows the draft and a link to review it in
 * My products ({@code genesis.fulfilment.my-products-url}, opened with {@code ?open=<id>}).
 */
@Component
@ConditionalOnClass(name = "ai.genesisbrands.service.ConsultantActionHandler")
public class ProductActionHandler implements ConsultantActionHandler {

    public static final String TYPE = "product";
    static final String CREATE = "create";
    static final String CHANGE = "change";
    static final String DISCARD = "discard";
    static final String REFRESH = "refresh";
    static final String LOGO_TONE = "logoTone";

    private final ProductDrafts drafts;
    private final PrintTemplateRepository templates;
    private final AgentCatalogService catalog;
    private final String productsUrl;
    private final ProductService products;
    private final ResourceService resources;

    public ProductActionHandler(ProductDrafts drafts, PrintTemplateRepository templates, AgentCatalogService catalog,
                                ProductService products, ResourceService resources,
                                @Value("${genesis.fulfilment.my-products-url:/live/home}") String productsUrl) {
        this.products = products;
        this.resources = resources;
        this.drafts = drafts;
        this.templates = templates;
        this.catalog = catalog;
        this.productsUrl = productsUrl == null || productsUrl.isBlank() ? null : productsUrl.trim();
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String perform(String clientUserId, Map<String, String> params) {
        return complete(clientUserId, params).message();
    }

    @Override
    public Done complete(String clientUserId, Map<String, String> params) {
        String op = params.getOrDefault("op", "");
        try {
            return switch (op) {
                case CREATE -> {
                    String templateId = params.get("templateId");
                    templates.findById(templateId == null ? "" : templateId).map(PrintTemplate::getProducedBy)
                        .filter(a -> !a.isBlank()).ifPresent(catalog::requireAvailableForCustomerTools);
                    ProductService.Product p = drafts.create(clientUserId, templateId, params.get("colour"), params.get("instructions"),
                        consultantDirection(params));
                    yield review(p, "Your draft " + nameOf(p.name()) + " is ready. Look it over, then accept it or ask me for changes.");
                }
                case CHANGE -> {
                    ProductService.Product p = drafts.change(clientUserId, params.get("productId"), params.get("feedback"),
                        ArtDirection.of(ArtDirection.CONSULTANT));
                    yield review(p, changeMessage(p));
                }
                case REFRESH -> {
                    ProductService.Product p = drafts.refresh(clientUserId, params.get("productId"));
                    yield review(p, "Here is a new draft of your " + nameOf(p.name()) + " from your current brand. "
                        + "Accept it, then retire the old one when you no longer need it.");
                }
                case DISCARD -> {
                    drafts.discard(clientUserId, params.get("productId"));
                    yield Done.of("The draft was discarded.");
                }
                case LOGO_TONE -> {
                    ProductService.Product p = products.get(clientUserId, params.get("productId"));
                    Map<String, Object> options = new LinkedHashMap<>(p.options() == null ? Map.of() : p.options());
                    LogoTone.Setting was = LogoTone.Setting.of(options.get(LogoTone.OPTION));
                    String tone = params.getOrDefault("tone", LogoTone.AUTO);
                    String colour = params.get("colour");
                    Map<String, String> per = new LinkedHashMap<>(was.colours());
                    LogoTone.Setting now;
                    if (colour == null || colour.isBlank()) {
                        now = new LogoTone.Setting(tone, Map.of()); // every colour: single-colour changes go
                    } else {
                        if ("reset".equals(tone)) per.remove(colour); else per.put(colour, tone);
                        now = new LogoTone.Setting(was.all(), per);
                    }
                    options.put(LogoTone.OPTION, now.toMap());
                    resources.setOptions(clientUserId, p.id(), options);
                    yield review(products.get(clientUserId, p.id()), "The logo colour on your " + nameOf(p.name())
                        + " is changed. Look it over, then approve it again.");
                }
                default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown request.");
            };
        } catch (OrderException e) {
            throw new ResponseStatusException(HttpStatus.valueOf(e.status()), e.getMessage());
        }
    }

    private Done review(ProductService.Product p, String message) {
        String image = p.photos() != null && !p.photos().isEmpty() ? p.photos().get(0) : p.previewUrl();
        String url = productsUrl == null ? null
            : productsUrl + (productsUrl.contains("?") ? "&" : "?") + "open=" + URLEncoder.encode(p.id(), StandardCharsets.UTF_8);
        return new Done(message, url, url == null ? null : "Review the draft", image);
    }

    private static String nameOf(String name) {
        return name == null || name.isBlank() ? "product" : name;
    }

    /** The Consultant's origin, with the logo version the client asked for when they named one. */
    static ArtDirection consultantDirection(Map<String, String> params) {
        return new ArtDirection(ArtDirection.CONSULTANT, params.get("logoVersion"), params.get("colourway"));
    }

    /** The Consultant's reply after a change, naming any details left out because the client has not given them. */
    static String changeMessage(ProductService.Product p) {
        if (p.leftOut().isEmpty()) {
            return "Here is the new draft of your " + nameOf(p.name()) + ". Accept it or ask for more changes.";
        }
        String missing = String.join(", ", p.leftOut());
        return (p.changeNotCounted() ? "I couldn't make that change to your " : "Here is the new draft of your ")
            + nameOf(p.name()) + (p.changeNotCounted() ? "" : ", but I left out " + missing)
            + (p.changeNotCounted() ? " because I don't know " + missing : " because I don't know them")
            + ", and I never make up details for you. Tell me and I'll add them."
            + (p.changeNotCounted() ? " This didn't use one of your included changes." : "");
    }
}
