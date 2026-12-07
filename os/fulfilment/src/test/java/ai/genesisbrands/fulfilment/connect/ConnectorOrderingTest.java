package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.auth.ConnectorKey;
import ai.genesisbrands.connector.auth.ConnectorKeyRepository;
import ai.genesisbrands.connector.auth.ConnectorPrincipal;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintOrderRepository;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConnectorOrderingTest {

    private ConnectorKeyRepository keys;
    private PrintOrderService orders;
    private PricingService pricing;
    private PrintOrderRepository orderRepo;
    private ConnectorOrdering ordering;
    private ConnectorKey key;
    private final ConnectorPrincipal principal = new ConnectorPrincipal("key-1", "my agent", ConnectorKey.SCOPE_CLIENT, "client-1");

    @BeforeEach
    void setUp() {
        keys = mock(ConnectorKeyRepository.class);
        orders = mock(PrintOrderService.class);
        pricing = mock(PricingService.class);
        orderRepo = mock(PrintOrderRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC);
        ordering = new ConnectorOrdering(keys, orders, pricing, orderRepo, clock);
        key = new ConnectorKey();
        key.setId("key-1");
        key.setLabel("my agent");
        key.setOrdersWrite(true);
        key.setMonthlySpendCap(new BigDecimal("100.00"));
        key.setSpendCapCurrency("USD");
        when(keys.findById("key-1")).thenReturn(Optional.of(key));
        when(pricing.findQuote("q1")).thenReturn(Optional.of(quote("q1", "60.00", "USD")));
        when(orderRepo.spentByKeySince(eq("key-1"), any())).thenReturn(BigDecimal.ZERO);
    }

    private static Quote quote(String id, String total, String currency) {
        return new Quote(id, Instant.now().plusSeconds(600), List.of(), BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal(total), currency);
    }

    @Test
    void keyWithoutOrdersScopeIsRefusedWith403() {
        key.setOrdersWrite(null);
        OrderException e = assertThrows(OrderException.class, () -> ordering.place(principal, "q1", "a1", "idem-1"));
        assertEquals(403, e.status());
        verify(orders, never()).place(anyString(), anyString(), anyBoolean(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void revokedKeyIsRefusedWith403() {
        key.setRevokedAt(Instant.now());
        assertEquals(403, assertThrows(OrderException.class, () -> ordering.place(principal, "q1", "a1", "idem-1")).status());
    }

    @Test
    void cancelNeedsTheScopeToo() {
        key.setOrdersWrite(false);
        assertEquals(403, assertThrows(OrderException.class, () -> ordering.cancel(principal, "o1")).status());
    }

    @Test
    void missingIdempotencyKeyIs400() {
        assertEquals(400, assertThrows(OrderException.class, () -> ordering.place(principal, "q1", "a1", " ")).status());
    }

    @Test
    void unapprovedProofIs409FromTheOrderService() {
        when(orders.place("client-1", "q1", true, "idem-1", "a1", "key-1", "my agent"))
            .thenThrow(OrderException.conflict("Approve the proof before ordering."));
        assertEquals(409, assertThrows(OrderException.class, () -> ordering.place(principal, "q1", "a1", "idem-1")).status());
    }

    @Test
    void placesAndStampsTheKeyOnTheOrder() {
        PrintOrder placed = new PrintOrder();
        when(orders.replayOf("client-1", "idem-1")).thenReturn(Optional.empty());
        when(orders.place("client-1", "q1", true, "idem-1", "a1", "key-1", "my agent")).thenReturn(placed);
        assertSame(placed, ordering.place(principal, "q1", "a1", "idem-1"));
    }

    @Test
    void sameIdempotencyKeyReturnsTheSameOrderWithoutPlacingAgain() {
        PrintOrder existing = new PrintOrder();
        when(orders.replayOf("client-1", "idem-1")).thenReturn(Optional.of(existing));
        assertSame(existing, ordering.place(principal, "q1", "a1", "idem-1"));
        verify(orders, never()).place(anyString(), anyString(), anyBoolean(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void capExceededIs402() {
        when(orderRepo.spentByKeySince(eq("key-1"), any())).thenReturn(new BigDecimal("50.00"));
        OrderException e = assertThrows(OrderException.class, () -> ordering.place(principal, "q1", "a1", "idem-2"));
        assertEquals(402, e.status());
        verify(orders, never()).place(anyString(), anyString(), anyBoolean(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void capCountsFromTheStartOfTheCalendarMonth() {
        when(orders.replayOf(anyString(), anyString())).thenReturn(Optional.empty());
        when(orders.place(anyString(), anyString(), anyBoolean(), anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new PrintOrder());
        ordering.place(principal, "q1", "a1", "idem-3");
        verify(orderRepo).spentByKeySince("key-1", Instant.parse("2026-11-01T00:00:00Z"));
    }

    @Test
    void currencyMismatchIs402() {
        when(pricing.findQuote("q2")).thenReturn(Optional.of(quote("q2", "10.00", "GBP")));
        assertEquals(402, assertThrows(OrderException.class, () -> ordering.place(principal, "q2", "a1", "idem-4")).status());
    }

    @Test
    void basketCheckoutWithoutOrdersScopeIs403() {
        key.setOrdersWrite(null);
        ai.genesisbrands.fulfilment.basket.BasketService basket = mock(ai.genesisbrands.fulfilment.basket.BasketService.class);
        OrderException e = assertThrows(OrderException.class,
            () -> ordering.checkoutBasket(principal, basket, "bq1", "a1", "idem-5"));
        assertEquals(403, e.status());
        verify(basket, never()).checkout(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void basketCheckoutPastTheCapIs402() {
        ai.genesisbrands.fulfilment.basket.BasketService basket = mock(ai.genesisbrands.fulfilment.basket.BasketService.class);
        when(basket.checkout(eq("client-1"), eq("bq1"), eq("idem-6"), eq("a1"), eq("key-1"), eq("my agent"), any()))
            .thenAnswer(i -> {
                java.util.function.Consumer<Quote> before = i.getArgument(6);
                before.accept(quote("bq1", "150.00", "USD"));
                return null;
            });
        assertEquals(402, assertThrows(OrderException.class,
            () -> ordering.checkoutBasket(principal, basket, "bq1", "a1", "idem-6")).status());
        assertEquals(400, assertThrows(OrderException.class,
            () -> ordering.checkoutBasket(principal, basket, "bq1", "a1", " ")).status());
    }

    private static boolean anyBoolean() {
        return org.mockito.ArgumentMatchers.anyBoolean();
    }
}
