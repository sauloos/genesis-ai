package ai.genesisbrands.controller;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BrandNameControllerTidyTest {

    @Test
    void tidyKeepsPlainWordsOnly() {
        assertThat(BrandNameController.tidy("  “Coffee  Roasters.”  ")).isEqualTo("Coffee Roasters");
        assertThat(BrandNameController.tidy("Null")).isNull();
        assertThat(BrandNameController.tidy("42")).isNull();
        assertThat(BrandNameController.tidy("<script>")).isNull();
        assertThat(BrandNameController.tidy("x".repeat(41))).isNull();
        assertThat(BrandNameController.tidy("   ")).isNull();
    }
}
