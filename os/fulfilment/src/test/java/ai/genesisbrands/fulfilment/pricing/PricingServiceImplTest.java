package ai.genesisbrands.fulfilment.pricing;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PricingRule;
import ai.genesisbrands.fulfilment.PricingRuleRepository;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PrintRouter;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PrintPartner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class PricingServiceImplTest {

    private final PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    private final PricingRuleRepository rules = mock(PricingRuleRepository.class);
    private final PrintQuoteRepository quotes = mock(PrintQuoteRepository.class);
    private final ObjectProvider<PrintRouter> router = mock(ObjectProvider.class);
    private final ObjectProvider<TaxCalculator> tax = mock(ObjectProvider.class);
    private final ObjectProvider<ClientTierResolver> tiers = mock(ObjectProvider.class);
    private final PricingServiceImpl service = new PricingServiceImpl(templates, rules, quotes, router, tax, tiers);
    private PrintTemplate template;
    private ClientResource resource;

    @BeforeEach
    void setUp() {
        template = new PrintTemplate();
        template.setId("t1");
        template.setCategory("apparel");
        template.setBaseCostJson("{\"USD\":10,\"GBP\":8}");
        when(templates.findById("t1")).thenReturn(Optional.of(template));
        resource = new ClientResource();
        resource.setId("r1");
        resource.setClientRef("c1");
        resource.setTemplateId("t1");

        PricingRule apparel = new PricingRule();
        apparel.setMarkupPercent(new BigDecimal("60"));
        apparel.setHandlingFeesJson("{\"USD\":3,\"GBP\":3}");
        apparel.setMinMarginJson("{\"USD\":8,\"GBP\":6}");
        apparel.setRushPercent(new BigDecimal("25"));
        apparel.setVolumeTiersJson("[{\"minQty\":50,\"discountPercent\":10}]");
        when(rules.findByScopeAndScopeKey("CATEGORY", "apparel")).thenReturn(Optional.of(apparel));
        PricingRule growth = new PricingRule();
        growth.setDiscountPercent(new BigDecimal("10"));
        when(rules.findByScopeAndScopeKey("TIER", "growth")).thenReturn(Optional.of(growth));
        PricingRule settings = new PricingRule();
        settings.setSettingsJson("{\"defaultCurrency\":\"USD\",\"currencyByCountry\":{\"GB\":\"GBP\"},"
            + "\"quoteTtlMinutes\":30,\"estimatedShipping\":{\"USD\":6,\"GBP\":5}}");
        when(rules.findByScopeAndScopeKey("SETTINGS", "general")).thenReturn(Optional.of(settings));
        when(router.getIfAvailable()).thenReturn(null);
        when(tax.getIfAvailable(any())).thenAnswer(inv -> TaxCalculator.NONE);
        when(tiers.stream()).thenAnswer(inv -> java.util.stream.Stream.<ClientTierResolver>empty());
    }

    @Test
    void estimateQuoteInUsdWithHandlingAndThirtyMinuteExpiry() {
        Instant before = Instant.now();
        Quote q = service.quote(resource, 1, "US");
        // 10 * 1.6 = 16.00; floor 10 + 8 - 3 = 15 not hit; shipping 6.00 + handling 3
        assertEquals("USD", q.currency());
        assertEquals(new BigDecimal("16.00"), q.lines().get(0).lineTotal());
        assertEquals(new BigDecimal("9.00"), q.shipping());
        assertEquals(new BigDecimal("0.00"), q.tax());
        assertEquals(new BigDecimal("25.00"), q.total());
        assertTrue(Duration.between(before, q.expiresAt()).toMinutes() >= 29);
        ArgumentCaptor<PrintQuote> row = ArgumentCaptor.forClass(PrintQuote.class);
        verify(quotes).save(row.capture());
        assertEquals("ESTIMATE", row.getValue().getCostSource());
        assertEquals(q.id(), row.getValue().getId());
    }

    @Test
    void aProbeForAProductNotMadeYetIsPricedButNotKept() {
        resource.setId(null);
        Quote q = service.quote(resource, 1, "US");
        assertEquals(new BigDecimal("25.00"), q.total());
        verify(quotes, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void ukShipsInPounds() {
        assertEquals("GBP", service.quote(resource, 1, "GB").currency());
    }

    @Test
    void tierDiscountAndVolumeAndRush() {
        ClientTierResolver resolver = c -> Optional.of("growth");
        when(tiers.stream()).thenAnswer(inv -> java.util.stream.Stream.of(resolver));
        resource.setOptionsJson("{\"rush\":true}");
        // 10 * 1.6 = 16; volume 10% -> 14.4; tier 10% -> 12.96; * 50 = 648; rush 25% -> 810.00
        Quote q = service.quote(resource, 50, "US");
        assertEquals(new BigDecimal("810.00"), q.lines().get(0).lineTotal());
    }

    @Test
    void partnerCostIsUsedButNeverLeaksIntoTheQuote() {
        PrintPartner partner = mock(PrintPartner.class);
        when(partner.partnerId()).thenReturn("acme");
        when(partner.quote(any())).thenReturn(new PartnerQuote("acme", "USD",
            List.of(new PartnerQuote.LineCost("r1", new BigDecimal("20"), new BigDecimal("20"))),
            new BigDecimal("4.10"), new BigDecimal("24.10"), null, null, null));
        PrintRouter r = mock(PrintRouter.class);
        when(r.candidates(any(), anyString())).thenReturn(List.of(partner));
        when(router.getIfAvailable()).thenReturn(r);
        template.setPartnerSkusJson("{\"acme\":\"SKU-1\"}");

        Quote q = service.quote(resource, 1, "US");
        // 20 * 1.6 = 32.00; shipping 4.10 -> 4.50 + 3
        assertEquals(new BigDecimal("32.00"), q.lines().get(0).lineTotal());
        assertEquals(new BigDecimal("7.50"), q.shipping());
        assertTrue(!q.toString().contains("acme"));
        ArgumentCaptor<PrintQuote> row = ArgumentCaptor.forClass(PrintQuote.class);
        verify(quotes).save(row.capture());
        assertEquals("acme", row.getValue().getPartnerId());
    }

    @Test
    void failingPartnerFallsBackToTheEstimate() {
        PrintRouter r = mock(PrintRouter.class);
        when(r.candidates(any(), anyString())).thenThrow(new IllegalStateException("down"));
        when(router.getIfAvailable()).thenReturn(r);
        assertEquals("USD", service.quote(resource, 1, "US").currency());
    }

    @Test
    void digitalOnlyAndUncostedTemplatesAreRefused() {
        template.setDigitalOnly(true);
        assertThrows(IllegalArgumentException.class, () -> service.quote(resource, 1, "US"));
        template.setDigitalOnly(false);
        template.setBaseCostJson(null);
        assertThrows(IllegalArgumentException.class, () -> service.quote(resource, 1, "US"));
    }

    @Test
    void fromPriceUsesTheEstimate() {
        assertEquals(Optional.of(new BigDecimal("16.00")), service.fromPrice(template, "USD"));
        assertEquals(Optional.empty(), service.fromPrice(template, "EUR"));
    }

    @Test
    void findQuoteReturnsThePersistedQuote() {
        Quote q = service.quote(resource, 1, "US");
        ArgumentCaptor<PrintQuote> row = ArgumentCaptor.forClass(PrintQuote.class);
        verify(quotes).save(row.capture());
        when(quotes.findById(q.id())).thenReturn(Optional.of(row.getValue()));
        Quote found = service.findQuote(q.id()).orElseThrow();
        assertEquals(q.total(), found.total());
        assertEquals(q.expiresAt(), found.expiresAt());
        assertEquals(q.lines().get(0).resourceId(), found.lines().get(0).resourceId());
        assertTrue(service.findQuote("nope").isEmpty());
        assertTrue(service.findQuote(null).isEmpty());
    }
}
