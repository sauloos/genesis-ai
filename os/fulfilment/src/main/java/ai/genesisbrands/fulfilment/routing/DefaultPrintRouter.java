package ai.genesisbrands.fulfilment.routing;

import ai.genesisbrands.fulfilment.PartnerRoute;
import ai.genesisbrands.fulfilment.PartnerRouteRepository;
import ai.genesisbrands.fulfilment.PrintRouter;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PrintPartner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Routes by the admin's {@link PartnerRoute} rules first, then falls back to any adopted partner
 * that is configured and supports the template's SKU for the country, cheapest first and then
 * fastest. Digital-only templates and templates with no partner SKU have no candidates.
 */
@Slf4j
@Service
public class DefaultPrintRouter implements PrintRouter {

    private final PartnerRouteRepository routes;
    private final java.util.function.Supplier<List<PrintPartner>> partners;

    @org.springframework.beans.factory.annotation.Autowired
    public DefaultPrintRouter(PartnerRouteRepository routes, org.springframework.beans.factory.ObjectProvider<PrintPartner> partners) {
        this(routes, () -> partners.orderedStream().toList());
    }

    DefaultPrintRouter(PartnerRouteRepository routes, java.util.function.Supplier<List<PrintPartner>> partners) {
        this.routes = routes;
        this.partners = partners;
    }

    @Override
    public List<PrintPartner> candidates(PrintTemplate template, String country) {
        return candidates(template, country, (PartnerOrder) null);
    }

    @Override
    public List<PrintPartner> candidates(PrintTemplate template, String country, PartnerOrder sample) {
        Map<String, String> chosen = sample == null || sample.lines().isEmpty() ? Map.of() : sample.lines().get(0).options();
        return rank(template, country, routes.findByActiveTrueOrderByPriorityAsc(),
            sample == null ? null : p -> quote(p, template, sample, country), chosen);
    }

    List<PrintPartner> rank(PrintTemplate template, String country, List<PartnerRoute> rules,
                            Function<PrintPartner, PartnerQuote> quoter) {
        return rank(template, country, rules, quoter, Map.of());
    }

    /**
     * Pure ranking: rule order first, then the capability fallback by cost and lead time. A partner
     * whose variants do not include the chosen colour/size for the country is not a candidate.
     */
    List<PrintPartner> rank(PrintTemplate template, String country, List<PartnerRoute> rules,
                            Function<PrintPartner, PartnerQuote> quoter, Map<String, String> chosen) {
        if (template == null || template.isDigitalOnly()) return List.of();
        Map<String, PrintPartner> usable = new LinkedHashMap<>();
        for (PrintPartner p : partners.get()) {
            String sku = PartnerVariants.resolve(template, p.partnerId(), chosen, country)
                .map(PartnerVariants.Resolved::sku).orElse(null);
            if (sku != null && p.configured() && p.supports(sku, country)) usable.put(p.partnerId(), p);
        }
        List<PrintPartner> out = new ArrayList<>();
        for (String id : PartnerRouteResolver.resolve(rules, template.getCategory(), country)) {
            PrintPartner p = usable.remove(id);
            if (p != null) out.add(p);
        }
        List<PrintPartner> rest = new ArrayList<>(usable.values());
        if (quoter != null && rest.size() > 1) {
            Map<String, PartnerQuote> quotes = new LinkedHashMap<>();
            for (PrintPartner p : rest) {
                try {
                    quotes.put(p.partnerId(), quoter.apply(p));
                } catch (RuntimeException e) {
                    log.debug("Could not quote {} for routing: {}", p.partnerId(), e.getMessage());
                }
            }
            rest.sort(Comparator
                .comparing((PrintPartner p) -> quotes.get(p.partnerId()) == null)
                .thenComparing(p -> cost(quotes.get(p.partnerId())))
                .thenComparingInt(p -> days(quotes.get(p.partnerId())))
                .thenComparing(PrintPartner::partnerId));
        } else {
            rest.sort(Comparator.comparing(PrintPartner::partnerId));
        }
        out.addAll(rest);
        return out;
    }

    private static BigDecimal cost(PartnerQuote q) {
        return q == null || q.totalCost() == null ? BigDecimal.ZERO : q.totalCost();
    }

    private static int days(PartnerQuote q) {
        return q == null || q.maxDays() == null ? Integer.MAX_VALUE : q.maxDays();
    }

    private PartnerQuote quote(PrintPartner p, PrintTemplate template, PartnerOrder sample, String country) {
        List<PartnerOrderLine> lines = sample.lines().stream().map(l -> {
            PartnerVariants.Resolved r = PartnerVariants.resolve(template, p.partnerId(), l.options(), country).orElseThrow();
            return new PartnerOrderLine(l.lineId(), r.sku(), l.quantity(), r.options(), l.printFiles());
        }).toList();
        return p.quote(new PartnerOrder(sample.orderId(), null, lines, sample.shipTo(), sample.currency(), sample.shippingMethod()));
    }
}
