package ai.genesisbrands.fulfilment.basket;

import ai.genesisbrands.fulfilment.Basket;
import ai.genesisbrands.fulfilment.BasketLine;
import ai.genesisbrands.fulfilment.BasketLineRepository;
import ai.genesisbrands.fulfilment.BasketQuote;
import ai.genesisbrands.fulfilment.BasketQuoteRepository;
import ai.genesisbrands.fulfilment.BasketRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Estimate;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PricingService.QuoteLine;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintOrderLine;
import ai.genesisbrands.fulfilment.PrintOrderLineRepository;
import ai.genesisbrands.fulfilment.PrintOrderRepository;
import ai.genesisbrands.fulfilment.PrintRouter;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ShippingAddress;
import ai.genesisbrands.fulfilment.ShippingAddressRepository;
import ai.genesisbrands.fulfilment.WorkspaceScope;
import ai.genesisbrands.fulfilment.basket.BasketService.BasketView;
import ai.genesisbrands.fulfilment.basket.BasketService.CheckoutQuote;
import ai.genesisbrands.fulfilment.basket.BasketService.CheckoutResult;
import ai.genesisbrands.fulfilment.basket.BasketService.LineView;
import ai.genesisbrands.fulfilment.credit.PrintCreditService;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.OrderNotifier;
import ai.genesisbrands.fulfilment.orders.PaymentGateway;
import ai.genesisbrands.fulfilment.orders.PrintFileLinks;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.products.ProductService;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.service.ClientWorkspaceProvider.Space;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The basket over in-memory repositories, with the real {@link PrintOrderService} behind checkout
 * and a mocked payment gateway (Stripe is never called).
 */
class BasketServiceTest {

    BasketRepository baskets = mock(BasketRepository.class);
    BasketLineRepository basketLines = mock(BasketLineRepository.class);
    BasketQuoteRepository basketQuotes = mock(BasketQuoteRepository.class);
    ClientResourceRepository resources = mock(ClientResourceRepository.class);
    PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    ShippingAddressRepository addresses = mock(ShippingAddressRepository.class);
    PricingService pricing = mock(PricingService.class);
    ResourceService resourceService = mock(ResourceService.class);
    WorkspaceScope workspaces = mock(WorkspaceScope.class);
    PrintOrderRepository orders = mock(PrintOrderRepository.class);
    PrintOrderLineRepository orderLines = mock(PrintOrderLineRepository.class);
    PaymentGateway payments = mock(PaymentGateway.class);
    OrderNotifier notifier = mock(OrderNotifier.class);

    final List<Basket> savedBaskets = new ArrayList<>();
    final List<BasketLine> savedLines = new ArrayList<>();
    final List<BasketQuote> savedQuotes = new ArrayList<>();
    final List<PrintOrder> savedOrders = new ArrayList<>();
    final List<PrintOrderLine> savedOrderLines = new ArrayList<>();
    final Map<String, ClientResource> owned = new HashMap<>();
    final Map<String, List<Space>> spaces = new HashMap<>();

    BigDecimal unitPrice = new BigDecimal("5.00");
    PrintOrderService orderService;
    BasketService basket;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        PrintTemplate t = new PrintTemplate();
        t.setId("tpl1");
        t.setName("Mug");
        when(templates.findById("tpl1")).thenReturn(Optional.of(t));

        product("c1", "r1", null);
        product("c1", "r2", null);
        when(resources.findByIdAndClientRef(anyString(), anyString())).thenAnswer(i -> {
            ClientResource r = owned.get(i.getArgument(0, String.class));
            return r != null && r.getClientRef().equals(i.getArgument(1)) ? Optional.of(r) : Optional.empty();
        });

        ShippingAddress a = new ShippingAddress();
        a.setId("a1");
        a.setClientRef("c1");
        a.setName("Ann");
        a.setLine1("1 High St");
        a.setCity("London");
        a.setCountry("GB");
        a.setDefaultAddress(true);
        when(addresses.findByIdAndClientRef("a1", "c1")).thenReturn(Optional.of(a));
        when(addresses.findByClientRefOrderByCreatedAtAsc("c1")).thenReturn(List.of(a));

        when(workspaces.spaces(anyString())).thenAnswer(i -> spaces.getOrDefault(i.getArgument(0, String.class), List.of()));
        when(resourceService.lineOptions(any(), any())).thenAnswer(i -> {
            Map<String, Object> in = i.getArgument(1);
            return in == null ? new TreeMap<>() : new TreeMap<>(in);
        });
        when(resourceService.optionsOf(any())).thenAnswer(i -> new LinkedHashMap<String, Object>());

        when(pricing.estimate(any(), anyInt(), any(), anyBoolean(), anyBoolean())).thenAnswer(i -> {
            ClientResource r = i.getArgument(0);
            int qty = i.getArgument(1);
            boolean perk = i.getArgument(4);
            int free = perk && "r2".equals(r.getId()) ? Math.min(qty, 1) : 0;
            BigDecimal line = unitPrice.multiply(BigDecimal.valueOf(qty - free));
            BigDecimal ship = new BigDecimal("3.00");
            Quote q = new Quote(null, Instant.now().plusSeconds(1800),
                List.of(new QuoteLine(r.getId(), qty, unitPrice, line, free)), ship, BigDecimal.ZERO, line.add(ship), "GBP");
            return new Estimate(q, "gelato", 3, 5);
        });

        // in-memory repositories
        when(baskets.findByClientRefAndBrandRef(anyString(), anyString())).thenAnswer(i -> savedBaskets.stream()
            .filter(b -> b.getClientRef().equals(i.getArgument(0)) && b.getBrandRef().equals(i.getArgument(1))).findFirst());
        when(baskets.saveAndFlush(any())).thenAnswer(i -> keep(savedBaskets, i.getArgument(0, Basket.class)));
        when(baskets.save(any())).thenAnswer(i -> i.getArgument(0));
        when(basketLines.findByBasketIdOrderByCreatedAtAsc(anyString())).thenAnswer(i -> savedLines.stream()
            .filter(l -> l.getBasketId().equals(i.getArgument(0))).toList());
        when(basketLines.findByIdAndBasketId(anyString(), anyString())).thenAnswer(i -> savedLines.stream()
            .filter(l -> l.getId().equals(i.getArgument(0)) && l.getBasketId().equals(i.getArgument(1))).findFirst());
        when(basketLines.save(any())).thenAnswer(i -> {
            BasketLine l = i.getArgument(0);
            if (l.getId() == null) l.setId(UUID.randomUUID().toString());
            if (!savedLines.contains(l)) savedLines.add(l);
            return l;
        });
        org.mockito.Mockito.doAnswer(i -> savedLines.remove(i.getArgument(0, BasketLine.class)))
            .when(basketLines).delete(any());
        when(basketQuotes.save(any())).thenAnswer(i -> {
            BasketQuote q = i.getArgument(0);
            if (q.getId() == null) q.setId(UUID.randomUUID().toString());
            if (!savedQuotes.contains(q)) savedQuotes.add(q);
            return q;
        });
        when(basketQuotes.findByIdAndBasketId(anyString(), anyString())).thenAnswer(i -> savedQuotes.stream()
            .filter(q -> q.getId().equals(i.getArgument(0)) && q.getBasketId().equals(i.getArgument(1))).findFirst());

        when(orders.findByIdempotencyKey(anyString())).thenAnswer(i ->
            savedOrders.stream().filter(o -> i.getArgument(0).equals(o.getIdempotencyKey())).findFirst());
        when(orders.saveAndFlush(any())).thenAnswer(i -> persist(i.getArgument(0)));
        when(orders.save(any())).thenAnswer(i -> persist(i.getArgument(0)));
        when(orderLines.save(any())).thenAnswer(i -> {
            PrintOrderLine l = i.getArgument(0);
            if (!savedOrderLines.contains(l)) savedOrderLines.add(l);
            return l;
        });
        when(payments.charge(anyString(), anyLong(), anyString(), anyString(), anyString()))
            .thenReturn(new PaymentGateway.Charge("pay1"));

        ObjectProvider<PrintPartner> partners = mock(ObjectProvider.class);
        when(partners.stream()).thenAnswer(i -> Stream.empty());
        ObjectProvider<PrintFileLinks> links = mock(ObjectProvider.class);
        orderService = new PrintOrderService(orders, orderLines, resources, templates, addresses, pricing,
            mock(PrintRouter.class), payments, notifier, partners, links, Duration.ofHours(1), 3);

        ObjectProvider<ProductService> products = mock(ObjectProvider.class);
        ObjectProvider<PrintCreditService> credit = mock(ObjectProvider.class);
        basket = new BasketService(baskets, basketLines, basketQuotes, resources, templates, addresses, pricing,
            resourceService, orderService, workspaces, products, credit);
    }

    private ClientResource product(String client, String id, String workspace) {
        ClientResource r = new ClientResource();
        r.setId(id);
        r.setClientRef(client);
        r.setTemplateId("tpl1");
        r.setName("Product " + id);
        r.setStatus(ClientResource.APPROVED);
        r.setProofApprovedAt(Instant.now().minusSeconds(60));
        r.setWorkspaceId(workspace);
        r.setCreatedAt(Instant.now().minusSeconds(3600));
        owned.put(id, r);
        return r;
    }

    private static <T> T keep(List<T> list, T item) {
        if (item instanceof Basket b && b.getId() == null) b.setId(UUID.randomUUID().toString());
        if (!list.contains(item)) list.add(item);
        return item;
    }

    private PrintOrder persist(PrintOrder o) {
        if (o.getId() == null) o.setId("order" + (savedOrders.size() + 1));
        if (!savedOrders.contains(o)) savedOrders.add(o);
        return o;
    }

    private void changeDesign(String id) {
        ClientResource r = owned.get(id);
        r.setStatus(ClientResource.DRAFT);
        r.setProofApprovedAt(null);
    }

    // ------------------------------------------------------------------ lines

    @Test
    void addingTheSameProductAndOptionsMergesQuantities() {
        basket.add("c1", "r1", 2, null);
        BasketView v = basket.add("c1", "r1", 3, Map.of());
        assertEquals(1, v.lines().size());
        assertEquals(5, v.lines().get(0).quantity());

        v = basket.add("c1", "r1", 1, Map.of("size", "L"));
        assertEquals(2, v.lines().size());
        assertEquals("Size L", v.lines().get(1).optionsSummary());
        assertEquals(new BigDecimal("30.00"), v.subtotal());
        assertEquals(2, v.counts().active());
    }

    @Test
    void quantityDefaultsToTheSmallestAndLinesPriceLiveWithoutStoringAQuote() {
        owned.get("r1");
        BasketView v = basket.add("c1", "r1", null, null);
        LineView l = v.lines().get(0);
        assertEquals(1, l.quantity());
        assertEquals(new BigDecimal("5.00"), l.unitPrice());
        assertEquals(BasketService.APPROVED, l.proof());
        assertEquals("One parcel", l.parcelLabel());
        assertEquals("Arrives in 3–5 days", l.etaLabel());
        assertTrue(l.parcelKey().startsWith("p-"));
        assertFalse(l.parcelKey().contains("gelato"));
        verify(pricing, never()).quote(any(), anyInt(), any());
        verify(pricing).estimate(any(), eq(1), eq("GB"), eq(false), eq(true));

        unitPrice = new BigDecimal("6.00");
        assertEquals(new BigDecimal("6.00"), basket.view("c1").lines().get(0).unitPrice());
    }

    @Test
    void savedForLaterLeavesTheSubtotalAndMovesBackIntoAMatchingLine() {
        basket.add("c1", "r1", 2, null);
        String id = basket.view("c1").lines().get(0).id();
        BasketView v = basket.update("c1", id, null, true);
        assertEquals(0, v.counts().active());
        assertEquals(1, v.counts().saved());
        assertEquals(0, v.subtotal().signum());
        assertFalse(v.canCheckout());
        assertNull(v.lines().get(0).parcelKey());

        basket.add("c1", "r1", 1, null);
        v = basket.update("c1", id, null, false);
        assertEquals(1, v.lines().size());
        assertEquals(3, v.lines().get(0).quantity());
    }

    @Test
    void basketIsPerBrand() {
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        spaces.put("c1", List.of(new Space("brandA", "A", null, true, t0), new Space("brandB", "B", null, false, t0)));
        owned.get("r1").setWorkspaceId("brandA");
        owned.get("r2").setWorkspaceId("brandB");

        BasketView a = basket.add("c1", "r1", 1, null);
        assertEquals("brandA", a.brandRef());
        // r2 belongs to the other brand: not addable while brand A is open.
        assertEquals(404, assertThrows(OrderException.class, () -> basket.add("c1", "r2", 1, null)).status());

        spaces.put("c1", List.of(new Space("brandA", "A", null, false, t0), new Space("brandB", "B", null, true, t0)));
        BasketView b = basket.view("c1");
        assertEquals("brandB", b.brandRef());
        assertNotEquals(a.id(), b.id());
        assertTrue(b.lines().isEmpty());
        // brand A's line is not reachable from brand B
        assertEquals(404, assertThrows(OrderException.class,
            () -> basket.remove("c1", a.lines().get(0).id())).status());
    }

    @Test
    void anotherClientsProductOrLineIs404() {
        product("c2", "r9", null);
        assertEquals(404, assertThrows(OrderException.class, () -> basket.add("c1", "r9", 1, null)).status());

        String line = basket.add("c1", "r1", 1, null).lines().get(0).id();
        assertEquals(404, assertThrows(OrderException.class, () -> basket.update("c2", line, 3, null)).status());
        assertEquals(404, assertThrows(OrderException.class, () -> basket.remove("c2", line)).status());
        assertEquals(1, basket.view("c1").lines().get(0).quantity());
    }

    @Test
    void designChangedAfterAddingNeedsApproval() {
        basket.add("c1", "r1", 1, null);
        changeDesign("r1");
        BasketView v = basket.view("c1");
        LineView l = v.lines().get(0);
        assertEquals(BasketService.NEEDS_APPROVAL, l.proof());
        assertEquals("Design changed since you added it", l.proofReason());
        assertFalse(v.canCheckout());
        assertEquals(l.id(), v.blockers().get(0).lineId());

        // approving again clears it
        ClientResource r = owned.get("r1");
        r.setStatus(ClientResource.APPROVED);
        r.setProofApprovedAt(Instant.now());
        assertEquals(BasketService.APPROVED, basket.view("c1").lines().get(0).proof());
    }

    @Test
    void anUnapprovedProductCanBeAddedButIsFlagged() {
        changeDesign("r2");
        LineView l = basket.add("c1", "r2", 1, null).lines().get(0);
        assertEquals(BasketService.NEEDS_APPROVAL, l.proof());
        assertEquals("Approve the proof before checkout", l.proofReason());
    }

    // ------------------------------------------------------------------ quote and checkout

    @Test
    void quoteSpansEveryActiveLineWithShippingPerParcelAndKitFreeUnits() {
        basket.add("c1", "r1", 2, null);
        basket.add("c1", "r2", 3, null);
        basket.add("c1", "r2", 2, Map.of("size", "L"));
        CheckoutQuote q = basket.quote("c1", "a1");
        assertEquals(3, q.lines().size());
        // r2's kit perk (1 free) goes to its first line only
        assertEquals(1, q.lines().get(1).freeQty());
        assertEquals(new BigDecimal("5.00"), q.lines().get(1).freeAmount());
        assertEquals(0, q.lines().get(2).freeQty());
        assertEquals(new BigDecimal("30.00"), q.subtotal());
        assertEquals(new BigDecimal("9.00"), q.shipping());
        assertEquals(1, q.parcels().size());
        assertEquals(new BigDecimal("39.00"), q.total());
        assertEquals(0, q.discounts().signum());
        assertTrue(q.expiresAt().isAfter(Instant.now()));
    }

    @Test
    void checkoutPlacesOneOrderAndKeepsSavedForLaterLines() {
        basket.add("c1", "r1", 2, null);
        basket.add("c1", "r2", 1, Map.of("size", "M"));
        String saved = basket.view("c1").lines().get(1).id();
        basket.update("c1", saved, null, true);

        CheckoutQuote q = basket.quote("c1", "a1");
        CheckoutResult res = basket.checkout("c1", q.quoteId(), "idem-1", "a1");
        assertEquals(BasketService.SAVED_CARD, res.payment().mode());
        assertNull(res.payment().clientSecret());
        assertEquals(PrintOrder.ORDERED, res.status());
        assertTrue(res.holdUntil().isAfter(Instant.now()));

        assertEquals(1, savedOrders.size());
        assertEquals(1, savedOrderLines.size());
        assertEquals("r1", savedOrderLines.get(0).getResourceId());
        assertEquals(new BigDecimal("13.00"), savedOrders.get(0).getTotal());
        verify(payments, times(1)).charge(eq("c1"), eq(1300L), eq("GBP"), eq("idem-1"), anyString());

        BasketView after = basket.view("c1");
        assertEquals(1, after.lines().size());
        assertEquals(saved, after.lines().get(0).id());
        assertTrue(after.lines().get(0).savedForLater());
    }

    @Test
    void lineOptionsTravelToTheOrderLine() {
        basket.add("c1", "r1", 1, Map.of("size", "XL"));
        CheckoutQuote q = basket.quote("c1", "a1");
        basket.checkout("c1", q.quoteId(), "idem-opts", "a1");
        assertEquals("{\"size\":\"XL\"}", savedOrderLines.get(0).getOptionsJson());
    }

    @Test
    void checkoutIsIdempotent() {
        basket.add("c1", "r1", 2, null);
        CheckoutQuote q = basket.quote("c1", "a1");
        CheckoutResult first = basket.checkout("c1", q.quoteId(), "idem-2", "a1");
        CheckoutResult again = basket.checkout("c1", q.quoteId(), "idem-2", "a1");
        assertEquals(first.orderId(), again.orderId());
        assertEquals(1, savedOrders.size());
        verify(payments, times(1)).charge(anyString(), anyLong(), anyString(), anyString(), anyString());

        // the same quote with a new key is refused: it is used
        assertEquals(409, assertThrows(OrderException.class,
            () -> basket.checkout("c1", q.quoteId(), "idem-3", "a1")).status());
        assertEquals(400, assertThrows(OrderException.class,
            () -> basket.checkout("c1", q.quoteId(), " ", "a1")).status());
    }

    @Test
    void checkoutIsBlockedByAProofThatNeedsApproval() {
        basket.add("c1", "r1", 1, null);
        basket.add("c1", "r2", 1, null);
        CheckoutQuote q = basket.quote("c1", "a1");
        changeDesign("r2");
        BasketException e = assertThrows(BasketException.class, () -> basket.checkout("c1", q.quoteId(), "idem-4", "a1"));
        assertEquals(409, e.status());
        assertEquals(1, e.blockers().size());
        assertEquals("Design changed since you added it", e.blockers().get(0).message());
        assertTrue(savedOrders.isEmpty());
        verify(payments, never()).charge(anyString(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void checkoutIsBlockedByAnExpiredQuote() {
        basket.add("c1", "r1", 1, null);
        CheckoutQuote q = basket.quote("c1", "a1");
        savedQuotes.get(0).setExpiresAt(Instant.now().minusSeconds(1));
        OrderException e = assertThrows(OrderException.class, () -> basket.checkout("c1", q.quoteId(), "idem-5", "a1"));
        assertEquals(409, e.status());
        assertTrue(e.getMessage().contains("expired"));
        assertTrue(savedOrders.isEmpty());
    }

    @Test
    void checkoutIsRefusedWhenTheBasketOrPriceChanged() {
        basket.add("c1", "r1", 1, null);
        CheckoutQuote q = basket.quote("c1", "a1");
        basket.add("c1", "r1", 1, null);
        assertEquals(409, assertThrows(OrderException.class, () -> basket.checkout("c1", q.quoteId(), "idem-6", "a1")).status());

        CheckoutQuote q2 = basket.quote("c1", "a1");
        unitPrice = new BigDecimal("7.00");
        OrderException e = assertThrows(OrderException.class, () -> basket.checkout("c1", q2.quoteId(), "idem-7", "a1"));
        assertEquals(409, e.status());
        assertTrue(e.getMessage().contains("Prices changed"));
        assertTrue(savedOrders.isEmpty());
    }

    @Test
    void anotherClientCannotUseTheQuote() {
        basket.add("c1", "r1", 1, null);
        CheckoutQuote q = basket.quote("c1", "a1");
        assertEquals(404, assertThrows(OrderException.class, () -> basket.checkout("c2", q.quoteId(), "idem-8", "a1")).status());
    }

    @Test
    void printCreditCoveringTheWholeOrderIsPaidByCredit() {
        PrintCreditService credit = mock(PrintCreditService.class);
        when(credit.spend(eq("c1"), eq("GBP"), any(), anyString())).thenAnswer(i -> i.getArgument(2));
        when(credit.balance("c1", "GBP")).thenReturn(new PrintCreditService.Balance(new BigDecimal("100.00"), "GBP", null));
        orderService.setCredit(credit);
        @SuppressWarnings("unchecked")
        ObjectProvider<PrintCreditService> cp = mock(ObjectProvider.class);
        when(cp.getIfAvailable()).thenReturn(credit);
        @SuppressWarnings("unchecked")
        ObjectProvider<ProductService> pp = mock(ObjectProvider.class);
        basket = new BasketService(baskets, basketLines, basketQuotes, resources, templates, addresses, pricing,
            resourceService, orderService, workspaces, pp, cp);

        basket.add("c1", "r1", 2, null);
        assertEquals(new BigDecimal("10.00"), basket.view("c1").lines().get(0).creditCovered());
        CheckoutQuote q = basket.quote("c1", "a1");
        assertEquals(new BigDecimal("13.00"), q.discounts());
        assertEquals(0, q.total().signum());
        assertEquals(new BigDecimal("13.00"), q.orderTotal());

        CheckoutResult res = basket.checkout("c1", q.quoteId(), "idem-9", "a1");
        assertEquals(BasketService.PAID_BY_CREDIT, res.payment().mode());
        verify(payments, never()).charge(anyString(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void connectorCapCheckRunsBeforePlacing() {
        basket.add("c1", "r1", 1, null);
        CheckoutQuote q = basket.quote("c1", "a1");
        OrderException e = assertThrows(OrderException.class, () -> basket.checkout("c1", q.quoteId(), "idem-10", "a1",
            "key-1", "agent", quote -> {
                assertEquals(new BigDecimal("8.00"), quote.total());
                throw new OrderException(402, "cap");
            }));
        assertEquals(402, e.status());
        assertTrue(savedOrders.isEmpty());
    }
}
