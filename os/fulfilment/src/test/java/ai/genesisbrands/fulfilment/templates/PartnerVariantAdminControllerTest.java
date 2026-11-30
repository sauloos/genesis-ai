package ai.genesisbrands.fulfilment.templates;

import ai.genesisbrands.fulfilment.routing.PartnerVariants.Variant;
import ai.genesisbrands.fulfilment.templates.PartnerVariantAdminController.Choice;
import ai.genesisbrands.fulfilment.templates.PartnerVariantAdminController.SaveBody;
import ai.genesisbrands.platform.print.PartnerVariant;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PartnerVariantAdminControllerTest {

    @Test
    void partnerColoursMapOntoOurKeysWithSuggestedSwatches() throws Exception {
        var schema = new ObjectMapper().readTree(
            "{\"colours\":[{\"key\":\"navy\",\"label\":\"Navy\",\"hex\":\"#102030\"}],\"sizes\":[{\"key\":\"M\",\"label\":\"Medium\"}]}");
        var found = List.of(
            new PartnerVariant("a_navy_m", "navy", "Navy", "m", "M", Map.of(), List.of("GB", "US")),
            new PartnerVariant("a_navy_l", "navy", "Navy", "l", "L", Map.of(), List.of("GB")),
            new PartnerVariant("a_hg_m", "heather-grey", "Heather Grey", "m", "M", Map.of(), List.of("GB")),
            new PartnerVariant("a_odd_m", "odd", "Moonbeam", "m", "M", Map.of(), List.of()));
        var f = PartnerVariantAdminController.map("gelato", "a_navy_m", found, schema);

        assertThat(f.colours()).extracting(c -> c.key()).containsExactly("navy", "heather-grey", "moonbeam");
        var navy = f.colours().get(0);
        assertThat(navy.hex()).isEqualTo("#102030");          // our own swatch wins
        assertThat(navy.label()).isEqualTo("Navy");
        assertThat(navy.sizes()).containsExactly("M", "l");    // "M" matched our size key by label
        assertThat(navy.countries()).isEqualTo(2);
        assertThat(f.colours().get(1).hex()).isEqualTo("#a7a9ab"); // suggested from the name
        assertThat(f.colours().get(2).hex()).isNull();             // unknown: the admin picks one
        assertThat(f.variants()).hasSize(4);
        assertThat(f.sizes()).extracting(Choice::key).containsExactly("M", "l");
    }

    @Test
    void savingChecksColoursAndKeepsOnlySoldVariants() {
        var ok = new SaveBody("gelato", List.of(new Variant("s", "navy", null, null, List.of("GB"))),
            List.of(new Choice("navy", "Navy", "#102030")), null);
        assertThat(PartnerVariantAdminController.validate(ok)).isEmpty();
        var bad = new SaveBody("gelato", List.of(new Variant(" ", "navy", null, null, List.of("gb"))),
            List.of(new Choice("navy", "", "blue"), new Choice("navy", "Navy", "#102030")), null);
        assertThat(PartnerVariantAdminController.validate(bad))
            .anyMatch(e -> e.contains("needs a name")).anyMatch(e -> e.contains("swatch"))
            .anyMatch(e -> e.contains("twice")).anyMatch(e -> e.contains("SKU"));

        var variants = List.of(new Variant("a", "navy", "m", null, null), new Variant("b", "red", "m", null, null),
            new Variant("c", "navy", "xxl", null, null), new Variant("d", "navy", null, null, null));
        assertThat(PartnerVariantAdminController.keep(variants, Set.of("navy"), Set.of("m", "l")))
            .extracting(Variant::sku).containsExactly("a", "d");
        assertThat(PartnerVariantAdminController.keep(variants, Set.of("navy"), Set.of()))
            .extracting(Variant::sku).containsExactly("a", "c", "d");
    }

    @Test
    void swatchesComeFromTheColourName() {
        assertThat(ColourSwatches.hex("Black")).isEqualTo("#111111");
        assertThat(ColourSwatches.hex("Solid Royal Blue")).isEqualTo("#2b4fa8");
        assertThat(ColourSwatches.hex("Moonbeam")).isNull();
        assertThat(ColourSwatches.key("Heather Grey / Navy")).isEqualTo("heather-grey-navy");
    }
}
