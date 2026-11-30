package ai.genesisbrands.controller;

import ai.genesisbrands.service.ClientBrand;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ClientBrandControllerTest {

    @Test
    void noBrandIsAnEmptyObject() {
        assertThat(ClientBrandController.view(null)).isEmpty();
    }

    @Test
    void inlineSvgLogoIsServedFromTheLogoRoute() {
        var b = new ClientBrand("One Way", "Go", List.of(new ClientBrand.Swatch("#112233", "primary")),
            "Lora", "Inter", "<svg/>", "https://x/y.png", "v1");
        var v = ClientBrandController.view(b);
        assertThat(v.get("logoUrl")).isEqualTo("/api/client/brand/logo");
        assertThat(v.get("name")).isEqualTo("One Way");
        assertThat(v).containsKeys("palette", "headingFont", "bodyFont", "tagline");
    }

    @Test
    void imageLogoKeepsItsOwnUrl() {
        var b = new ClientBrand("A", null, null, null, null, null, "/api/assets/1", "v");
        assertThat(ClientBrandController.view(b).get("logoUrl")).isEqualTo("/api/assets/1");
    }
}
