package ai.genesisbrands.fulfilment.credit;

import ai.genesisbrands.fulfilment.ClientEntitlementCodes;
import ai.genesisbrands.fulfilment.PrintCreditEntry;
import ai.genesisbrands.fulfilment.PrintCreditEntryRepository;
import ai.genesisbrands.fulfilment.StarterKit;
import ai.genesisbrands.fulfilment.StarterKitRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class PrintCreditServiceTest {

    private final List<PrintCreditEntry> rows = new ArrayList<>();
    private final PrintCreditEntryRepository entries = mock(PrintCreditEntryRepository.class);
    private final StarterKitRepository kits = mock(StarterKitRepository.class);
    private final ClientEntitlementCodes codes = mock(ClientEntitlementCodes.class);
    private final ObjectProvider<ClientEntitlementCodes> codesProvider = mock(ObjectProvider.class);
    private PrintCreditService service;

    @BeforeEach
    void setUp() {
        when(codesProvider.getIfAvailable()).thenReturn(codes);
        when(entries.findByClientRef(anyString())).thenAnswer(i ->
            rows.stream().filter(r -> r.getClientRef().equals(i.getArgument(0))).toList());
        when(entries.findByOrderId(anyString())).thenAnswer(i ->
            rows.stream().filter(r -> i.getArgument(0).equals(r.getOrderId())).toList());
        when(entries.existsByClientRefAndSourceKey(anyString(), anyString())).thenAnswer(i ->
            rows.stream().anyMatch(r -> r.getClientRef().equals(i.getArgument(0)) && i.getArgument(1).equals(r.getSourceKey())));
        when(entries.save(any())).thenAnswer(i -> store(i.getArgument(0)));
        when(entries.saveAndFlush(any())).thenAnswer(i -> store(i.getArgument(0)));
        service = new PrintCreditService(entries, kits, codesProvider);
    }

    private PrintCreditEntry store(PrintCreditEntry e) {
        if (e.getId() == null) e.setId(UUID.randomUUID().toString());
        if (e.getCreatedAt() == null) e.setCreatedAt(Instant.now());
        rows.add(e);
        return e;
    }

    private static StarterKit kit(String id, String code, String amount, String cadence, Integer months) {
        StarterKit k = new StarterKit();
        k.setId(id);
        k.setName(id);
        k.setActive(true);
        k.setPackageCodesJson("[\"" + code + "\"]");
        k.setPrintCreditAmount(amount == null ? null : new BigDecimal(amount));
        k.setPrintCreditCurrency("USD");
        k.setPrintCreditCadence(cadence);
        k.setPrintCreditExpiresMonths(months);
        return k;
    }

    @Test
    void grantsOnlyForHeldCodesWithACreditAndOnlyOncePerPeriod() {
        when(kits.findByActiveTrue()).thenReturn(List.of(
            kit("pkg", "package.basic", "0", "ONCE", 0),
            kit("pro", "plan.pro", "20", "MONTHLY", 3),
            kit("other", "plan.growth", "10", "MONTHLY", 3)));
        when(codes.activeCodes("c1")).thenReturn(List.of("plan.pro", "package.basic"));

        assertEquals(new BigDecimal("20.00"), service.balance("c1", "usd").amount());
        assertEquals(new BigDecimal("20.00"), service.balance("c1", "USD").amount()); // no second grant this month
        assertEquals(1, rows.size());
        assertEquals("pro:" + YearMonth.now(ZoneOffset.UTC), rows.get(0).getSourceKey());
    }

    @Test
    void anAdminGrantAddsToTheBalanceAndIsSpentLikeAnyOther() {
        when(kits.findByActiveTrue()).thenReturn(List.of());
        service.grantByAdmin("c1", new BigDecimal("150"), "usd", "Test order", 3);
        service.grantByAdmin("c1", new BigDecimal("10"), "USD", null, null);

        assertEquals(new BigDecimal("160.00"), service.balance("c1", "USD").amount());
        assertNotNull(service.balance("c1", "USD").nextExpiry());
        assertEquals(new BigDecimal("100.00"), service.spend("c1", "USD", new BigDecimal("100"), "o1"));
        assertEquals(new BigDecimal("60.00"), service.balance("c1", "USD").amount());

        assertThrows(IllegalArgumentException.class, () -> service.grantByAdmin("c1", BigDecimal.ZERO, "USD", null, null));
        assertThrows(IllegalArgumentException.class, () -> service.grantByAdmin(" ", BigDecimal.TEN, "USD", null, null));
    }

    @Test
    void spendsUpToTheBalanceAndGivesBackOnce() {
        when(kits.findByActiveTrue()).thenReturn(List.of(kit("pro", "plan.pro", "20", "ONCE", 0)));
        when(codes.activeCodes("c1")).thenReturn(List.of("plan.pro"));

        assertEquals(new BigDecimal("12.50"), service.spend("c1", "USD", new BigDecimal("12.50"), "o1"));
        assertEquals(new BigDecimal("7.50"), service.spend("c1", "USD", new BigDecimal("30"), "o2"));
        assertEquals(new BigDecimal("0.00"), service.balance("c1", "USD").amount());

        assertEquals(new BigDecimal("12.50"), service.giveBack("o1"));
        assertEquals(BigDecimal.ZERO, service.giveBack("o1"));
        assertEquals(new BigDecimal("12.50"), service.balance("c1", "USD").amount());
        assertNull(service.balance("c1", "USD").nextExpiry());
    }

    @Test
    void expiredGrantsDoNotCountAndOtherCurrenciesAreSeparate() {
        when(kits.findByActiveTrue()).thenReturn(List.of());
        PrintCreditEntry old = new PrintCreditEntry();
        old.setClientRef("c1");
        old.setKind(PrintCreditEntry.GRANT);
        old.setAmount(new BigDecimal("50.00"));
        old.setCurrency("USD");
        old.setSourceKey("x:2020-01");
        old.setExpiresAt(Instant.now().minusSeconds(5));
        store(old);
        PrintCreditEntry gbp = new PrintCreditEntry();
        gbp.setClientRef("c1");
        gbp.setKind(PrintCreditEntry.GRANT);
        gbp.setAmount(new BigDecimal("5.00"));
        gbp.setCurrency("GBP");
        gbp.setSourceKey("y:once");
        store(gbp);

        assertEquals(new BigDecimal("0.00"), service.balance("c1", "USD").amount());
        assertEquals(BigDecimal.ZERO, service.spend("c1", "USD", new BigDecimal("10"), "o1"));
        assertEquals(1, service.balances("c1").size());
        assertEquals("GBP", service.balances("c1").get(0).currency());
    }

    @Test
    void monthlyGrantsExpireOnTheFirstOfALaterMonth() {
        StarterKit k = kit("pro", "plan.pro", "20", "MONTHLY", 3);
        YearMonth m = YearMonth.of(2026, 11);
        assertEquals(Instant.parse("2027-02-01T00:00:00Z"), PrintCreditService.expiry(k, true, m, Instant.now()));
        k.setPrintCreditExpiresMonths(0);
        assertNull(PrintCreditService.expiry(k, true, m, Instant.now()));
    }
}
