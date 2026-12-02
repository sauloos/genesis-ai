package ai.genesisbrands.service;

import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.repository.ProductOptionRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PackageUpgradeTest {

    private final ProductOptionRepository repo = mock(ProductOptionRepository.class);

    private static ProductOption option(long cents, String currency, boolean active) {
        ProductOption o = new ProductOption();
        o.setPriceCents(cents);
        o.setCurrency(currency);
        o.setActive(active);
        return o;
    }

    @Test
    void upgradeCostsProfessionalMinusEssentialFromTheCatalogue() {
        when(repo.findByGrantKey("package.basic")).thenReturn(List.of(option(22900, "usd", true)));
        when(repo.findByGrantKey("package.medium")).thenReturn(List.of(option(44900, "usd", true)));
        assertThat(PackageUpgrade.difference(repo)).hasValueSatisfying(p -> {
            assertThat(p.cents()).isEqualTo(22000);
            assertThat(p.currency()).isEqualTo("usd");
        });
    }

    @Test
    void theUpgradeProductItselfDoesNotMaskTheProfessionalPrice() {
        when(repo.findByGrantKey("package.basic")).thenReturn(List.of(option(22900, "usd", true)));
        // "Unlock all directions" carries package.medium too, at the difference price.
        when(repo.findByGrantKey("package.medium")).thenReturn(List.of(option(22000, "usd", true), option(44900, "usd", true)));
        assertThat(PackageUpgrade.difference(repo).orElseThrow().cents()).isEqualTo(22000);
    }

    @Test
    void withoutAnEssentialOptionItIsTheFullProfessionalPrice() {
        when(repo.findByGrantKey("package.basic")).thenReturn(List.of());
        when(repo.findByGrantKey("package.medium")).thenReturn(List.of(option(4900, "usd", true)));
        assertThat(PackageUpgrade.difference(repo).orElseThrow().cents()).isEqualTo(4900);
    }

    @Test
    void noActiveProfessionalOptionMeansNoOffer() {
        when(repo.findByGrantKey("package.medium")).thenReturn(List.of(option(44900, "usd", false)));
        assertThat(PackageUpgrade.difference(repo)).isEmpty();
    }

    @Test
    void mixedCurrenciesOrNoSavingMeansNoOffer() {
        when(repo.findByGrantKey("package.basic")).thenReturn(List.of(option(22900, "gbp", true)));
        when(repo.findByGrantKey("package.medium")).thenReturn(List.of(option(44900, "usd", true)));
        assertThat(PackageUpgrade.difference(repo)).isEmpty();
        when(repo.findByGrantKey("package.basic")).thenReturn(List.of(option(44900, "usd", true)));
        assertThat(PackageUpgrade.difference(repo)).isEmpty();
    }
}
