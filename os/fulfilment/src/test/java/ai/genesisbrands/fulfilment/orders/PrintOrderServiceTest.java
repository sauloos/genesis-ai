package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PricingService;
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
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.PrintPartnerException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PrintOrderServiceTest {

    PrintOrderRepository orders = mock(PrintOrderRepository.class);
    PrintOrderLineRepository lines = mock(PrintOrderLineRepository.class);
    ClientResourceRepository resources = mock(ClientResourceRepository.class);
    PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    ShippingAddressRepository addresses = mock(ShippingAddressRepository.class);
    PricingService pricing = mock(PricingService.class);
    PrintRouter router = mock(PrintRouter.class);
    PaymentGateway payments = mock(PaymentGateway.class);
    OrderNotifier notifier = mock(OrderNotifier.class);
    PrintPartner partner = mock(PrintPartner.class);
    PrintFileLinks fileLinks = (r, t) -> Map.of("front", "https://files.example/front.pdf");

    List<PrintOrder> savedOrders = new ArrayList<>();
    List<PrintOrderLine> savedLines = new ArrayList<>();
    ClientResource resource = new ClientResource();
    PrintOrderService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        resource.setId("res1");
        resource.setClientRef("c1");
        resource.setTemplateId("tpl1");
        resource.setStatus(ClientResource.APPROVED);
        resource.setProofApprovedAt(Instant.now());
        when(resources.findByIdAndClientRef("res1", "c1")).thenReturn(Optional.of(resource));
        when(resources.findById("res1")).thenReturn(Optional.of(resource));

        ShippingAddress addr = new ShippingAddress();
        addr.setId("a1");
        addr.setName("Ann");
        addr.setLine1("1 High St");
        addr.setCity("London");
        addr.setCountry("GB");
        when(addresses.findByIdAndClientRef("a1", "c1")).thenReturn(Optional.of(addr));

        when(orders.findByIdempotencyKey(anyString())).thenAnswer(i ->
            savedOrders.stream().filter(o -> i.getArgument(0).equals(o.getIdempotencyKey())).findFirst());
        when(orders.saveAndFlush(any())).thenAnswer(i -> persist(i.getArgument(0)));
        when(orders.save(any())).thenAnswer(i -> persist(i.getArgument(0)));
        when(orders.findById(anyString())).thenAnswer(i ->
            savedOrders.stream().filter(o -> i.getArgument(0).equals(o.getId())).findFirst());
        when(lines.save(any())).thenAnswer(i -> {
            PrintOrderLine l = i.getArgument(0);
            if (l.getId() == null) l.setId("line" + (savedLines.size() + 1));
            if (!savedLines.contains(l)) savedLines.add(l);
            return l;
        });
        when(lines.findByOrderId(anyString())).thenAnswer(i -> new ArrayList<>(savedLines));

        when(payments.charge(anyString(), org.mockito.ArgumentMatchers.anyLong(), anyString(), anyString(), anyString()))
            .thenReturn(new PaymentGateway.Charge("pay1"));

        ObjectProvider<PrintPartner> partners = mock(ObjectProvider.class);
        when(partners.stream()).thenAnswer(i -> Stream.of(partner));
        ObjectProvider<PrintFileLinks> links = mock(ObjectProvider.class);
        when(links.getIfAvailable()).thenReturn(fileLinks);
        when(partner.partnerId()).thenReturn("gelato");

        service = new PrintOrderService(orders, lines, resources, templates, addresses, pricing, router, payments,
            notifier, partners, links, Duration.ofHours(1), 3);
    }

    private PrintOrder persist(PrintOrder o) {
        if (o.getId() == null) o.setId("order" + (savedOrders.size() + 1));
        if (!savedOrders.contains(o)) savedOrders.add(o);
        return o;
    }

    private Quote quote(Instant expires) {
        return new Quote("q1", expires, List.of(new QuoteLine("res1", 2, new BigDecimal("5.00"), new BigDecimal("10.00"))),
            new BigDecimal("3.00"), BigDecimal.ZERO, new BigDecimal("13.00"), "GBP");
    }

    private PrintOrder place() {
        when(pricing.findQuote("q1")).thenReturn(Optional.of(quote(Instant.now().plusSeconds(600))));
        return service.place("c1", "q1", true, "key1", "a1");
    }

    @Test
    void placeCreatesHeldOrderAndChargesOnce() {
        PrintOrder o = place();
        assertEquals(PrintOrder.ORDERED, o.getStatus());
        assertEquals("pay1", o.getPaymentRef());
        assertNull(o.getSubmittedAt());
        assertTrue(o.getHoldUntil().isAfter(Instant.now().plus(Duration.ofMinutes(59))));
        assertEquals(ClientResource.ORDERED, resource.getStatus());
        verify(payments).charge("c1", 1300L, "GBP", "key1", "Print order order1");
    }

    @Test
    void placeIsIdempotentOnKey() {
        PrintOrder first = place();
        PrintOrder second = service.place("c1", "q1", true, "key1", "a1");
        assertSame(first, second);
        verify(payments).charge(anyString(), org.mockito.ArgumentMatchers.anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void sameKeyFromAnotherClientIsRefused() {
        place();
        assertThrows(OrderException.class, () -> service.place("c2", "q1", true, "key1", "a1"));
    }

    @Test
    void expiredQuoteIsRefused() {
        when(pricing.findQuote("q1")).thenReturn(Optional.of(quote(Instant.now().minusSeconds(1))));
        OrderException e = assertThrows(OrderException.class, () -> service.place("c1", "q1", true, "k", "a1"));
        assertEquals(409, e.status());
        verify(payments, never()).charge(anyString(), org.mockito.ArgumentMatchers.anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void unapprovedProofIsRefused() {
        resource.setStatus(ClientResource.PROOF_READY);
        when(pricing.findQuote("q1")).thenReturn(Optional.of(quote(Instant.now().plusSeconds(600))));
        assertThrows(OrderException.class, () -> service.place("c1", "q1", true, "k", "a1"));
        resource.setStatus(ClientResource.APPROVED);
        resource.setProofApprovedAt(null);
        assertThrows(OrderException.class, () -> service.place("c1", "q1", true, "k", "a1"));
    }

    @Test
    void proofConfirmationIsRequired() {
        assertThrows(OrderException.class, () -> service.place("c1", "q1", false, "k", "a1"));
    }

    @Test
    void failedChargeLeavesNoOrder() {
        when(payments.charge(anyString(), org.mockito.ArgumentMatchers.anyLong(), anyString(), anyString(), anyString()))
            .thenThrow(new OrderException(402, "declined"));
        when(pricing.findQuote("q1")).thenReturn(Optional.of(quote(Instant.now().plusSeconds(600))));
        assertThrows(OrderException.class, () -> service.place("c1", "q1", true, "k", "a1"));
        verify(orders).delete(any(PrintOrder.class));
    }

    @Test
    void clientCannotCancelAfterHold() {
        PrintOrder o = place();
        o.setHoldUntil(Instant.now().minusSeconds(5));
        when(orders.findByIdAndClientRef("order1", "c1")).thenReturn(Optional.of(o));
        assertThrows(OrderException.class, () -> service.cancelByClient("c1", "order1"));
    }

    @Test
    void clientCancelWithinHoldRefunds() {
        PrintOrder o = place();
        when(orders.findByIdAndClientRef("order1", "c1")).thenReturn(Optional.of(o));
        when(orders.claimForSubmit(anyString(), any())).thenReturn(1);
        PrintOrder cancelled = service.cancelByClient("c1", "order1");
        assertEquals(PrintOrder.CANCELLED, cancelled.getStatus());
        verify(payments).refund("pay1", "Cancelled by the client");
        assertEquals(ClientResource.APPROVED, resource.getStatus());
    }

    @Test
    void cancelLosesRaceToSubmission() {
        PrintOrder o = place();
        when(orders.findByIdAndClientRef("order1", "c1")).thenReturn(Optional.of(o));
        when(orders.claimForSubmit(anyString(), any())).thenReturn(0);
        assertThrows(OrderException.class, () -> service.cancelByClient("c1", "order1"));
        verify(payments, never()).refund(anyString(), anyString());
    }

    private void readyToSubmit() {
        place();
        PrintTemplate t = new PrintTemplate();
        t.setId("tpl1");
        t.setCategory("stationery");
        t.setPartnerSkusJson("{\"gelato\":\"SKU-1\"}");
        when(templates.findById("tpl1")).thenReturn(Optional.of(t));
        when(router.candidates(any(), anyString(), any(PartnerOrder.class))).thenReturn(List.of(partner));
    }

    @Test
    void submitSendsLineAndRecordsPartnerRef() {
        readyToSubmit();
        when(partner.submit(any())).thenReturn(PartnerStatus.of("ref1", PartnerStatus.State.RECEIVED));
        service.submit("order1");
        PrintOrderLine line = savedLines.get(0);
        assertEquals("ref1", line.getPartnerRef());
        assertEquals("gelato", line.getPartnerId());
        assertEquals(PrintOrder.SENT_TO_PARTNER, line.getStatus());
        assertEquals(PrintOrder.SENT_TO_PARTNER, savedOrders.get(0).getStatus());
        assertNull(savedOrders.get(0).getError());
    }

    @Test
    void retryablePartnerErrorBacksOffAndReleasesClaim() {
        readyToSubmit();
        PrintOrder o = savedOrders.get(0);
        o.setSubmittedAt(Instant.now());
        when(partner.submit(any())).thenThrow(PrintPartnerException.retryable("503"));
        Instant before = Instant.now();
        service.submit("order1");
        assertNull(o.getSubmittedAt());
        assertEquals(1, o.getSubmitAttempts());
        assertTrue(o.getHoldUntil().isAfter(before.plus(Duration.ofSeconds(90))));
        assertNotNull(o.getError());
        assertEquals(PrintOrder.ORDERED, o.getStatus());
    }

    @Test
    void givesUpAfterMaxAttempts() {
        readyToSubmit();
        PrintOrder o = savedOrders.get(0);
        o.setSubmitAttempts(2);
        o.setSubmittedAt(Instant.now());
        when(partner.submit(any())).thenThrow(PrintPartnerException.retryable("503"));
        service.submit("order1");
        assertNotNull(o.getSubmittedAt()); // stays claimed: only an admin retry resubmits
        assertEquals(3, o.getSubmitAttempts());
    }

    @Test
    void permanentPartnerErrorIsRecordedNotRetried() {
        readyToSubmit();
        PrintOrder o = savedOrders.get(0);
        o.setSubmittedAt(Instant.now());
        when(partner.submit(any())).thenThrow(PrintPartnerException.permanent("bad address"));
        service.submit("order1");
        assertNotNull(o.getSubmittedAt());
        assertEquals("bad address", o.getError());
    }

    @Test
    void webhookStatusAdvancesLineAndOrder() {
        readyToSubmit();
        when(partner.submit(any())).thenReturn(PartnerStatus.of("ref1", PartnerStatus.State.RECEIVED));
        service.submit("order1");
        when(lines.findByPartnerIdAndPartnerRef("gelato", "ref1")).thenReturn(Optional.of(savedLines.get(0)));
        service.applyStatus("gelato", new PartnerStatus("ref1", PartnerStatus.State.SHIPPED, "TRK1", "https://t/1", "DHL", null, null));
        assertEquals(PrintOrder.SHIPPED, savedOrders.get(0).getStatus());
        assertEquals("TRK1", savedLines.get(0).getTrackingNumber());
        verify(notifier).shipped(any(), any());
        // a late, older update never moves the line backwards
        service.applyStatus("gelato", PartnerStatus.of("ref1", PartnerStatus.State.IN_PRODUCTION));
        assertEquals(PrintOrder.SHIPPED, savedLines.get(0).getStatus());
    }

    @Test
    void backoffGrowsAndIsCapped() {
        AtomicInteger last = new AtomicInteger();
        for (int a = 1; a <= 12; a++) {
            long m = PrintOrderService.backoff(a).toMinutes();
            assertTrue(m >= last.get());
            assertTrue(m <= PrintOrderService.MAX_BACKOFF_MINUTES);
            last.set((int) m);
        }
        assertEquals(2, PrintOrderService.backoff(1).toMinutes());
    }
}
