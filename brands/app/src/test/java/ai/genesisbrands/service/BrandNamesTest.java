package ai.genesisbrands.service;

import ai.genesisbrands.agent.core.BrandNames;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BrandNamesTest {

    @Test
    void dropsTheLegalSuffix() {
        assertThat(BrandNames.tradingName("One Way Coffee LTD")).isEqualTo("One Way Coffee");
        assertThat(BrandNames.tradingName("Hearth Bakery Limited")).isEqualTo("Hearth Bakery");
        assertThat(BrandNames.tradingName("Rudnick Transports, LLC")).isEqualTo("Rudnick Transports");
        assertThat(BrandNames.tradingName("Acme Inc.")).isEqualTo("Acme");
        assertThat(BrandNames.tradingName("Kontor GmbH")).isEqualTo("Kontor");
    }

    @Test
    void neverRepeatsAWordOfTheNameInTheDescriptor() {
        assertThat(BrandNames.descriptorBeside("One Way Coffee", "Coffee Roasters")).isEqualTo("Roasters");
        assertThat(BrandNames.fullName("One Way Coffee", "Coffee Roasters")).isEqualTo("One Way Coffee Roasters");
        assertThat(BrandNames.descriptorBeside("Hearth Bakery", "Bakery & Coffee")).isEqualTo("Coffee");
        assertThat(BrandNames.fullName("Hearth Bakery", "Bakery & Coffee")).isEqualTo("Hearth Bakery & Coffee");
        assertThat(BrandNames.descriptorBeside("Hearth Bakeries", "Family bakery")).isEqualTo("Family");
        assertThat(BrandNames.descriptorBeside("Red Coffee House", "Coffee House")).isNull();
        assertThat(BrandNames.fullName("Red Coffee House", "Coffee House")).isEqualTo("Red Coffee House");
    }

    @Test
    void keepsADescriptorThatAddsNewWords() {
        assertThat(BrandNames.descriptorBeside("Hearth", "Family Bakery")).isEqualTo("Family Bakery");
        assertThat(BrandNames.fullName("Hearth", "Bread & Pastry")).isEqualTo("Hearth Bread & Pastry");
        assertThat(BrandNames.descriptorBeside("Hearth", null)).isNull();
        assertThat(BrandNames.fullName("Hearth", " ")).isEqualTo("Hearth");
    }

    @Test
    void leavesOrdinaryNamesAlone() {
        assertThat(BrandNames.tradingName("Limited Edition Studio")).isEqualTo("Limited Edition Studio");
        assertThat(BrandNames.tradingName("Saga")).isEqualTo("Saga");
        assertThat(BrandNames.tradingName("Ltd")).isEqualTo("Ltd");
        assertThat(BrandNames.tradingName(null)).isNull();
        assertThat(BrandNames.tradingName("[business name not on record]"))
            .isEqualTo("[business name not on record]");
    }

    @Test
    void theNameBlockCarriesMeaningAndVersionsWithoutSuffixes() {
        String block = PurposePlaybookBriefDerivation.nameBlock(Map.of(
            "meaning", "Named after the ONE WAY street sign: there is a right way to do things.",
            "versions", List.of("One Way", "One Way Coffee Roasters", "One Way Coffee Ltd")));

        assertThat(block).contains("ONE WAY street sign")
            .contains("- One Way\n")
            .contains("- One Way Coffee Roasters\n")
            .contains("- One Way Coffee")
            .doesNotContain("Ltd");
        assertThat(PurposePlaybookBriefDerivation.nameBlock(null)).isEmpty();
    }
}
