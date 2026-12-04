package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.credit.PrintCreditService;
import ai.genesisbrands.service.ClientBrandProvider;
import ai.genesisbrands.service.ClientNextStep;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductNextStepsTest {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> none() {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(null);
        return p;
    }

    private static ProductService.Product product(String id, String status, String artwork, int freeQty, String note,
                                                  int used, int included) {
        return new ProductService.Product(id, "Cards", "t1", "Business card", "stationery", status, "DRAFT", artwork,
            List.of(), List.of(), null, List.of(), Map.of(), freeQty, List.of(), false, null, null, null, List.of(),
            used, included, note);
    }

    private final ProductNextSteps steps = new ProductNextSteps(mock(ProductService.class), mock(PrintTemplateRepository.class),
        none(), none(), () -> LocalDate.of(2026, 12, 4));

    @Test
    void aKitProductNotOrderedLeadsWithWhatIsAlreadyPaidFor() {
        ClientNextStep s = steps.freeInKit("c1", List.of(product("p1", ProductStatus.INCLUDED, null, 250, null, 0, 2))).orElseThrow();
        assertThat(s.title()).isEqualTo("Your 250 business cards are waiting");
        assertThat(s.tag()).isEqualTo("Free in your kit");
        assertThat(s.value()).isEqualTo("Already paid for");
        assertThat(s.ctaLabel()).isEqualTo("Design it");
        assertThat(s.ctaUrl()).isEqualTo("/live/home?open=p1");
    }

    @Test
    void anOrderedProductIsNotOfferedAgain() {
        assertThat(steps.freeInKit("c1", List.of(product("p1", ProductStatus.ORDERED, "a1", 0, null, 0, 2)))).isEmpty();
    }

    @Test
    void printCreditIsOfferedWhenNoKitProductIsWaiting() {
        PrintCreditService credit = mock(PrintCreditService.class);
        when(credit.balances("c1")).thenReturn(List.of(new PrintCreditService.Balance(new java.math.BigDecimal("40.00"), "USD", null)));
        @SuppressWarnings("unchecked") ObjectProvider<PrintCreditService> cp = mock(ObjectProvider.class);
        when(cp.getIfAvailable()).thenReturn(credit);
        ProductNextSteps s = new ProductNextSteps(mock(ProductService.class), mock(PrintTemplateRepository.class), cp, none(),
            () -> LocalDate.of(2026, 12, 4));
        assertThat(s.freeInKit("c1", List.of()).orElseThrow().title()).isEqualTo("You have $40 of print credit");
    }

    @Test
    void aFlaggedDesignAsksForASecondLookWithTheRefinesLeft() {
        ClientNextStep s = steps.secondLook(List.of(product("p2", ProductStatus.READY, "a1", 0, "Logo is small", 1, 2))).orElseThrow();
        assertThat(s.title()).isEqualTo("Your business card design has an open note");
        assertThat(s.value()).isEqualTo("1 refine included");
        assertThat(steps.secondLook(List.of(product("p3", ProductStatus.ORDERED, "a1", 0, "note", 0, 2)))).isEmpty();
    }

    @Test
    void theSeasonFollowsTheCalendar() {
        assertThat(steps.season().title()).isEqualTo("Make something for the holidays");
        assertThat(ProductNextSteps.seasonOf(LocalDate.of(2026, 7, 1))).isEqualTo("summer");
        assertThat(ProductNextSteps.plural("Tote bags", 5)).isEqualTo("tote bags");
    }

    @Test
    void withoutABrandThereAreNoProductSteps() {
        ClientBrandProvider b = mock(ClientBrandProvider.class);
        when(b.brandFor("c1")).thenReturn(Optional.empty());
        @SuppressWarnings("unchecked") ObjectProvider<ClientBrandProvider> bp = mock(ObjectProvider.class);
        when(bp.getIfAvailable()).thenReturn(b);
        ProductNextSteps s = new ProductNextSteps(mock(ProductService.class), mock(PrintTemplateRepository.class), none(), bp,
            () -> LocalDate.of(2026, 12, 4));
        assertThat(s.nextSteps("c1")).isEmpty();
    }
}
