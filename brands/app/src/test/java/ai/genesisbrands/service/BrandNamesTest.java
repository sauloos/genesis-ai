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
    void keepsTheLineUnderTheNameWholeButNeverSaysAWordTwiceInTheFullName() {
        assertThat(BrandNames.descriptorUnder("One Way Coffee", "Coffee Roasters")).isEqualTo("Coffee Roasters");
        assertThat(BrandNames.fullName("One Way Coffee", "Coffee Roasters")).isEqualTo("One Way Coffee Roasters");
        assertThat(BrandNames.descriptorUnder("Hearth Bakery", "Bakery & Coffee")).isEqualTo("Bakery & Coffee");
        assertThat(BrandNames.fullName("Hearth Bakery", "Bakery & Coffee")).isEqualTo("Hearth Bakery & Coffee");
        assertThat(BrandNames.descriptorUnder("Red Coffee House", "Coffee House")).isNull();
        assertThat(BrandNames.descriptorUnder("Hearth Bakeries", "Bakery")).isNull();
        assertThat(BrandNames.fullName("Red Coffee House", "Coffee House")).isEqualTo("Red Coffee House");
    }

    @Test
    void theNameOverTheLineDoesNotSayItsFirstWordsAgain() {
        assertThat(BrandNames.nameOver("One Way Coffee", "Coffee Roasters")).isEqualTo("One Way");
        assertThat(BrandNames.nameOver("Hearth Bakery", "Bakery & Coffee")).isEqualTo("Hearth");
        assertThat(BrandNames.nameOver("Red Coffee House", "Coffee House Roasters")).isEqualTo("Red");
        // Only words the line opens with, never all of the name, never a word in the middle.
        assertThat(BrandNames.nameOver("Coffee", "Coffee Roasters")).isEqualTo("Coffee");
        assertThat(BrandNames.nameOver("Hearth Bakery", "Family Bakery")).isEqualTo("Hearth Bakery");
        assertThat(BrandNames.nameOver("Bread & Co", "Coffee Roasters")).isEqualTo("Bread & Co");
        assertThat(BrandNames.nameOver("One Way Coffee", null)).isEqualTo("One Way Coffee");
        assertThat(BrandNames.nameOver("Red Coffee House", "Coffee House")).isEqualTo("Red Coffee House");
    }

    @Test
    void prefersTheFullNameTheAgentDecided() {
        assertThat(BrandNames.fullName("One Way Coffee", "Coffee Roasters", "One Way Coffee Roasters & Bar"))
            .isEqualTo("One Way Coffee Roasters & Bar");
        assertThat(BrandNames.fullName("One Way Coffee", "Coffee Roasters", "Roasters of One Way"))
            .isEqualTo("One Way Coffee Roasters");
        assertThat(BrandNames.fullName("One Way Coffee", "Coffee Roasters", null)).isEqualTo("One Way Coffee Roasters");
    }

    @Test
    void keepsADescriptorThatAddsNewWords() {
        assertThat(BrandNames.descriptorUnder("Hearth", "Family Bakery")).isEqualTo("Family Bakery");
        assertThat(BrandNames.fullName("Hearth", "Bread & Pastry")).isEqualTo("Hearth Bread & Pastry");
        assertThat(BrandNames.descriptorUnder("Hearth", null)).isNull();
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
