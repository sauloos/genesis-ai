package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.auth.ConnectorKey;
import ai.genesisbrands.connector.auth.ConnectorKeyRepository;
import ai.genesisbrands.connector.auth.ConnectorPrincipal;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintOrderRepository;
import ai.genesisbrands.fulfilment.basket.BasketService;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The safeguards for orders placed through a connector key. A key places orders only with the
 * opt-in {@code orders:write} scope (403 without it); an order needs a quote, an approved proof
 * (409 otherwise, enforced by {@link PrintOrderService}) and an idempotency key (the same key
 * returns the same order); and the key's orders in the current calendar month (UTC), cancelled
 * ones excluded, may not add up past its cap (402). The client is emailed for every order, and
 * can cancel within the hold. The cap check and the placement run under one lock per key in this
 * process; across replicas the cap can be overshot by a concurrent order, which the hold covers.
 */
@Service
@ConditionalOnClass(name = "ai.genesisbrands.connector.auth.ConnectorKeyRepository")
public class ConnectorOrdering {

    private final ConnectorKeyRepository keys;
    private final PrintOrderService orders;
    private final PricingService pricing;
    private final PrintOrderRepository orderRepo;
    private final Clock clock;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public ConnectorOrdering(ConnectorKeyRepository keys, PrintOrderService orders, PricingService pricing,
                             PrintOrderRepository orderRepo) {
        this(keys, orders, pricing, orderRepo, Clock.systemUTC());
    }

    ConnectorOrdering(ConnectorKeyRepository keys, PrintOrderService orders, PricingService pricing,
                      PrintOrderRepository orderRepo, Clock clock) {
        this.keys = keys;
        this.orders = orders;
        this.pricing = pricing;
        this.orderRepo = orderRepo;
        this.clock = clock;
    }

    /** The calling key, if it holds {@code orders:write}; otherwise a 403. */
    public ConnectorKey requireOrderScope(ConnectorPrincipal p) {
        ConnectorKey key = p.keyId() == null ? null : keys.findById(p.keyId()).orElse(null);
        if (key == null || key.getRevokedAt() != null || !key.canOrder()) {
            throw new OrderException(403, "This key cannot order. Issue a key with the orders:write scope and a monthly spending cap.");
        }
        return key;
    }

    public PrintOrder place(ConnectorPrincipal p, String quoteId, String shippingAddressId, String idempotencyKey) {
        ConnectorKey key = requireOrderScope(p);
        String client = p.clientUserId();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw OrderException.invalid("An idempotency key is required (Idempotency-Key header or idempotency_key).");
        }
        if (quoteId == null || quoteId.isBlank()) throw OrderException.invalid("A quote id is required.");
        synchronized (locks.computeIfAbsent(key.getId(), k -> new Object())) {
            Optional<PrintOrder> replay = orders.replayOf(client, idempotencyKey);
            if (replay.isPresent()) return replay.get();
            Quote quote = pricing.findQuote(quoteId)
                .orElseThrow(() -> OrderException.notFound("That quote is no longer available."));
            checkCap(key, quote);
            return orders.place(client, quoteId, true, idempotencyKey, shippingAddressId, key.getId(), key.getLabel());
        }
    }

    /**
     * Checks out the key's client's basket under the same rules as {@link #place}: the
     * {@code orders:write} scope (403), an idempotency key, and the monthly cap (402) counted on the
     * order's total before print credit.
     */
    public BasketService.CheckoutResult checkoutBasket(ConnectorPrincipal p, BasketService basket, String quoteId,
                                                       String shippingAddressId, String idempotencyKey) {
        ConnectorKey key = requireOrderScope(p);
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw OrderException.invalid("An idempotency key is required (Idempotency-Key header or idempotency_key).");
        }
        if (quoteId == null || quoteId.isBlank()) throw OrderException.invalid("A quote id is required.");
        synchronized (locks.computeIfAbsent(key.getId(), k -> new Object())) {
            return basket.checkout(p.clientUserId(), quoteId, idempotencyKey, shippingAddressId, key.getId(), key.getLabel(),
                q -> checkCap(key, q));
        }
    }

    public PrintOrder cancel(ConnectorPrincipal p, String orderId) {
        requireOrderScope(p);
        return orders.cancelByClient(p.clientUserId(), orderId);
    }

    private void checkCap(ConnectorKey key, Quote quote) {
        BigDecimal cap = key.getMonthlySpendCap();
        if (cap == null || key.getSpendCapCurrency() == null) {
            throw new OrderException(402, "This key has no spending cap set, so it cannot order.");
        }
        if (!key.getSpendCapCurrency().equalsIgnoreCase(quote.currency())) {
            throw new OrderException(402, "This key's spending cap is in " + key.getSpendCapCurrency()
                + ", and this quote is in " + quote.currency() + ".");
        }
        Instant monthStart = YearMonth.now(clock.withZone(ZoneOffset.UTC)).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        BigDecimal spent = orderRepo.spentByKeySince(key.getId(), monthStart);
        BigDecimal total = quote.total() == null ? BigDecimal.ZERO : quote.total();
        if ((spent == null ? BigDecimal.ZERO : spent).add(total).compareTo(cap) > 0) {
            throw new OrderException(402, "This would pass the key's monthly spending cap of " + cap + " "
                + key.getSpendCapCurrency() + ".");
        }
    }
}
