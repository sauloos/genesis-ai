package ai.genesisbrands.agent.logo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LogoDescriptorSizeTest {

    @Test
    void descriptorStaysSmallAndFitsTheLogoWidth() {
        int shortWords = LogoFamilyRenderer.descriptorSize("Bakery", 2000);
        int longWords = LogoFamilyRenderer.descriptorSize("Neighbourhood Coffee Roasters", 600);
        assertThat(longWords).isLessThan(shortWords);
        assertThat(longWords * 0.9 * "Neighbourhood Coffee Roasters".length()).isLessThanOrEqualTo(600 + 30);
        assertThat(LogoFamilyRenderer.descriptorSize("x".repeat(40), 10)).isEqualTo(10);
    }
}
