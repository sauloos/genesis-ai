package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.credit.PrintCreditService;
import ai.genesisbrands.fulfilment.library.AssetShape;
import ai.genesisbrands.fulfilment.templates.AcceptedKinds;
import ai.genesisbrands.service.ClientBrandProvider;
import ai.genesisbrands.service.ClientNextStep;
import ai.genesisbrands.service.ClientNextStepProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * What a client's products are worth doing next, for Home's "What's next": what their package
 * already paid for, a design the review flagged, a design for the season and the printed brand
 * book. Each step says what the client gets out of it. Nothing here is made or charged: every
 * step only links to the Shop or to the product, where the reviewed design workflow starts.
 */
@Component
public class ProductNextSteps implements ClientNextStepProvider {

    static final int FREE_IN_KIT = 45;
    static final int SECOND_LOOK = 40;
    static final int SEASON = 20;
    static final int BRAND_BOOK = 10;
    static final String HOME = "/live/home";
    static final String SHOP = "/live/shop";

    private final ProductService products;
    private final PrintTemplateRepository templates;
    private final ObjectProvider<PrintCreditService> credit;
    private final ObjectProvider<ClientBrandProvider> brands;
    private final Supplier<LocalDate> today;
    private final AssetShape shapes;

    @Autowired
    public ProductNextSteps(ProductService products, PrintTemplateRepository templates,
                            ObjectProvider<PrintCreditService> credit, ObjectProvider<ClientBrandProvider> brands,
                            ObjectProvider<AssetShape> shapes) {
        this(products, templates, credit, brands, LocalDate::now, shapes.getIfAvailable());
    }

    ProductNextSteps(ProductService products, PrintTemplateRepository templates, ObjectProvider<PrintCreditService> credit,
                     ObjectProvider<ClientBrandProvider> brands, Supplier<LocalDate> today) {
        this(products, templates, credit, brands, today, null);
    }

    ProductNextSteps(ProductService products, PrintTemplateRepository templates, ObjectProvider<PrintCreditService> credit,
                     ObjectProvider<ClientBrandProvider> brands, Supplier<LocalDate> today, AssetShape shapes) {
        this.products = products;
        this.templates = templates;
        this.credit = credit;
        this.brands = brands;
        this.today = today;
        this.shapes = shapes;
    }

    @Override
    public List<ClientNextStep> nextSteps(String clientUserId) {
        // Products are made from a brand: before there is one, the brand steps come first.
        if (!hasBrand(clientUserId)) return List.of();
        List<ProductService.Product> mine = products.list(clientUserId, false);
        List<ClientNextStep> out = new ArrayList<>();
        freeInKit(clientUserId, mine).ifPresent(out::add);
        secondLook(mine).ifPresent(out::add);
        out.add(season());
        brandBook(clientUserId, mine).ifPresent(out::add);
        return out;
    }

    /** A kit product not ordered yet, else print credit to spend. */
    Optional<ClientNextStep> freeInKit(String clientRef, List<ProductService.Product> mine) {
        for (ProductService.Product p : mine) {
            if (!ProductStatus.INCLUDED.equals(p.status())) continue;
            String name = plural(label(p), p.freeQty());
            boolean designed = p.artworkAssetId() != null;
            String title = p.freeQty() > 1 ? "Your " + p.freeQty() + " " + name + " are waiting" : "Your " + name + " is waiting";
            String body = designed
                ? "The design is ready. Check it once more and order: the print run is part of your package."
                : "We design it in your brand and check every proof before it goes to print.";
            return Optional.of(new ClientNextStep("kit-" + p.id(), title, body, FREE_IN_KIT,
                designed ? "Order them" : "Design it", HOME + "?open=" + p.id(), "product",
                "Free in your kit", "Already paid for", null));
        }
        PrintCreditService c = credit.getIfAvailable();
        if (c == null) return Optional.empty();
        try {
            for (PrintCreditService.Balance b : c.balances(clientRef)) {
                if (b.isZero()) continue;
                return Optional.of(new ClientNextStep("kit-credit", "You have " + money(b.amount(), b.currency()) + " of print credit",
                    "Put it toward anything in the shop. We design it in your brand and check every proof.", FREE_IN_KIT,
                    "Choose a product", SHOP, "product", "Free in your kit", "Already paid for", null));
            }
        } catch (RuntimeException e) {
            // no credit step rather than no steps
        }
        return Optional.empty();
    }

    /** A product whose design check left a note the client should settle. */
    Optional<ClientNextStep> secondLook(List<ProductService.Product> mine) {
        for (ProductService.Product p : mine) {
            if (p.reviewNote() == null || p.reviewNote().isBlank()) continue;
            if (!ProductStatus.DRAFT.equals(p.status()) && !ProductStatus.READY.equals(p.status())) continue;
            int left = Math.max(0, p.changesIncluded() - p.changesUsed());
            return Optional.of(new ClientNextStep("look-" + p.id(),
                "Your " + label(p).toLowerCase(Locale.ROOT) + " design has an open note",
                "Our design check flagged something it could not settle. Look at it and refine it in one round.",
                SECOND_LOOK, "Refine it", HOME + "?open=" + p.id(), "product", "Worth a second look",
                left == 0 ? null : left == 1 ? "1 refine included" : left + " refines included", null));
        }
        return Optional.empty();
    }

    ClientNextStep season() {
        String s = seasonOf(today.get());
        return new ClientNextStep("season", "Make something for " + s,
            "A new product design for " + s + ", in your brand.", SEASON, "Ask for a design", SHOP, "product",
            null, null, null);
    }

    /** The printed brand book, while the client has not made one: the book whose pages run their file's way. */
    Optional<ClientNextStep> brandBook(String clientUserId, List<ProductService.Product> mine) {
        if (mine.stream().anyMatch(p -> AcceptedKinds.printsAsIs(templateOf(p)))) return Optional.empty();
        // Portrait (the house style) first, unless the client's own file runs landscape.
        List<PrintTemplate> books = templates.findByActiveTrueOrderByCategoryAscNameAsc().stream()
            .filter(t -> !t.isDigitalOnly() && AcceptedKinds.printsAsIs(t))
            .sorted(java.util.Comparator.comparing(t -> Boolean.TRUE.equals(AcceptedKinds.landscapeTrim(t)))).toList();
        if (books.isEmpty()) return Optional.empty();
        if (books.size() > 1 && shapes != null) {
            java.util.Set<String> kinds = new java.util.HashSet<>();
            books.forEach(t -> kinds.addAll(AcceptedKinds.of(t)));
            List<PrintTemplate> fit = AcceptedKinds.fitShape(books, shapes.newestOfKind(clientUserId, kinds).orElse(null));
            if (!fit.isEmpty()) books = fit;
        }
        PrintTemplate t = books.get(0);
        return Optional.of(new ClientNextStep("brand-book", "Order your printed brand book",
            "A hardcover copy of your brand book, made from your PDF. Good for the team and for pitches.",
            BRAND_BOOK, "See the book", SHOP + "?make=" + t.getId(), "product", null, null, null));
    }

    private PrintTemplate templateOf(ProductService.Product p) {
        return p.templateId() == null ? null : templates.findById(p.templateId()).orElse(null);
    }

    private boolean hasBrand(String clientUserId) {
        ClientBrandProvider b = brands.getIfAvailable();
        if (b == null) return true;
        try {
            return b.brandFor(clientUserId).isPresent();
        } catch (RuntimeException e) {
            return false;
        }
    }

    static String seasonOf(LocalDate d) {
        Month m = d.getMonth();
        if (m == Month.NOVEMBER && d.getDayOfMonth() >= 15 || m == Month.DECEMBER) return "the holidays";
        if (m == Month.JANUARY) return "the new year";
        if (m.getValue() <= 5) return "spring";
        if (m.getValue() <= 8) return "summer";
        return "autumn";
    }

    private static String label(ProductService.Product p) {
        String n = p.templateName() != null && !p.templateName().isBlank() ? p.templateName() : p.name();
        return n == null || n.isBlank() ? "product" : n.trim();
    }

    /** "Business card" to "business cards" for more than one; a name already plural stays. */
    static String plural(String name, int qty) {
        String n = name.toLowerCase(Locale.ROOT);
        if (qty <= 1 || n.endsWith("s")) return n;
        return n + "s";
    }

    private static String money(BigDecimal amount, String currency) {
        BigDecimal a = amount.setScale(amount.stripTrailingZeros().scale() <= 0 ? 0 : 2, RoundingMode.HALF_UP);
        return switch (currency == null ? "" : currency.toUpperCase(Locale.ROOT)) {
            case "USD" -> "$" + a.toPlainString();
            case "GBP" -> "£" + a.toPlainString();
            case "EUR" -> "€" + a.toPlainString();
            default -> a.toPlainString() + " " + currency;
        };
    }
}
