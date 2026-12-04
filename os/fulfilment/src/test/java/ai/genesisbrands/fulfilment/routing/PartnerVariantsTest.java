package ai.genesisbrands.fulfilment.routing;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.routing.PartnerVariants.Variant;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PartnerVariantsTest {

    private static PrintTemplate template() {
        PrintTemplate t = new PrintTemplate();
        t.setId("tee");
        t.setPartnerSkusJson("{\"gelato\":\"apparel_white_m\",\"cloudprinter\":\"tshirt_basic\"}");
        t.setPartnerVariantsJson(PartnerVariants.write(Map.of("gelato", List.of(
            new Variant("apparel_white_m", "white", "m", Map.of(), List.of("GB", "US")),
            new Variant("apparel_navy_m", "navy", "m", Map.of(), List.of("GB")),
            new Variant("apparel_navy_l", "navy", "l", Map.of(), List.of())))));
        return t;
    }

    @Test
    void theChosenColourSizeAndCountryPickThePartnersSku() {
        PrintTemplate t = template();
        assertThat(PartnerVariants.resolve(t, "gelato", Map.of("colour", "navy", "size", "l"), "US"))
            .hasValueSatisfying(r -> assertThat(r.sku()).isEqualTo("apparel_navy_l"));
        assertThat(PartnerVariants.resolve(t, "gelato", Map.of("colour", "navy", "size", "m"), "GB"))
            .hasValueSatisfying(r -> assertThat(r.sku()).isEqualTo("apparel_navy_m"));
        assertThat(PartnerVariants.resolve(t, "gelato", Map.of("colour", "navy", "size", "m"), "US")).isEmpty();
        assertThat(PartnerVariants.resolve(t, "gelato", Map.of("colour", "red"), "GB")).isEmpty();
        assertThat(PartnerVariants.resolve(t, "gelato", Map.of(), null))
            .hasValueSatisfying(r -> assertThat(r.sku()).isEqualTo("apparel_white_m"));
    }

    @Test
    void aPartnerWithoutVariantsKeepsItsSkuAndTheClientsOptions() {
        var r = PartnerVariants.resolve(template(), "cloudprinter", Map.of("colour", "red"), "GB").orElseThrow();
        assertThat(r.sku()).isEqualTo("tshirt_basic");
        assertThat(r.options()).containsEntry("colour", "red");
        assertThat(PartnerVariants.resolve(template(), "printful", Map.of(), "GB")).isEmpty();
    }

    @Test
    void offeredColoursAreThoseSomeListedPartnerMakes() {
        PrintTemplate t = template();
        assertThat(PartnerVariants.offeredColours(t, List.of("gelato", "cloudprinter")))
            .hasValueSatisfying(c -> assertThat(c).containsExactly("white", "navy"));
        assertThat(PartnerVariants.offeredColours(t, List.of("cloudprinter"))).isEmpty();
    }

    private static PrintTemplate hat() {
        PrintTemplate t = ai.genesisbrands.fulfilment.render.DecorationsTest.hat();
        t.setPartnerSkusJson("{\"printify\":\"1446/99/front\",\"gelato\":\"cap_emb\"}");
        t.setPartnerVariantsJson(PartnerVariants.write(Map.of(
            "printify", List.of(new Variant("1446/99/111/front", "black", null, Map.of(), List.of())),
            PartnerVariants.key("printify", "dtf"), List.of(new Variant("1446/99/111/front_dtf", "black", null, Map.of(), List.of())))));
        return t;
    }

    @Test
    void theDefaultDecorationRoutesToTheTemplatesOwnPositions() {
        PrintTemplate t = hat();
        var r = PartnerVariants.resolve(t, "printify", Map.of("colour", "black", "decoration", "embroidery"), "US").orElseThrow();
        assertThat(r.sku()).isEqualTo("1446/99/111/front");
        assertThat(PartnerVariants.resolve(t, "printify", Map.of("colour", "black"), "US").orElseThrow().sku())
            .isEqualTo("1446/99/111/front");
        // every partner of the template makes the default
        var g = PartnerVariants.resolve(t, "gelato", Map.of("colour", "black", "decoration", "embroidery"), "US").orElseThrow();
        assertThat(g.sku()).isEqualTo("cap_emb");
        assertThat(g.options()).doesNotContainKey("decoration").containsEntry("colour", "black");
    }

    @Test
    void anotherDecorationRoutesOnlyToThePartnersItNamesAndTheirVariants() {
        PrintTemplate t = hat();
        assertThat(PartnerVariants.resolve(t, "printify", Map.of("colour", "black", "decoration", "dtf"), "US").orElseThrow().sku())
            .isEqualTo("1446/99/111/front_dtf");
        assertThat(PartnerVariants.resolve(t, "printify", Map.of("colour", "white", "decoration", "dtf"), "US")).isEmpty();
        assertThat(PartnerVariants.resolve(t, "gelato", Map.of("colour", "black", "decoration", "dtf"), "US")).isEmpty();
        assertThat(PartnerVariants.resolve(t, "printify", Map.of("decoration", "laser"), "US")).isEmpty();
    }

    @Test
    void withoutSyncedVariantsTheDecorationsOwnSkuIsUsedAndTheDecorationIsNotAPartnerOption() {
        PrintTemplate t = hat();
        t.setPartnerVariantsJson(null);
        var r = PartnerVariants.resolve(t, "printify", Map.of("colour", "black", "decoration", "dtf"), "US").orElseThrow();
        assertThat(r.sku()).isEqualTo("1446/99/front_dtf");
        assertThat(r.options()).doesNotContainKey("decoration").containsEntry("colour", "black");
        assertThat(PartnerVariants.key("printify", null)).isEqualTo("printify");
        assertThat(PartnerVariants.key("printify", "dtf")).isEqualTo("printify@dtf");
    }

    @Test
    void withReplacesOnePartnerAndKeepsTheOthers() {
        PrintTemplate t = template();
        t.setPartnerVariantsJson(PartnerVariants.with(t, "cloudprinter",
            List.of(new Variant("tshirt_basic", "black", null, Map.of("colour", "tshirt_color_black"), null))));
        assertThat(PartnerVariants.read(t)).containsKeys("gelato", "cloudprinter");
        t.setPartnerVariantsJson(PartnerVariants.with(t, "gelato", List.of()));
        assertThat(PartnerVariants.read(t)).containsOnlyKeys("cloudprinter");
        assertThat(PartnerVariants.resolve(t, "cloudprinter", Map.of("colour", "black"), "GB").orElseThrow().options())
            .containsEntry("colour", "tshirt_color_black");
    }
}
