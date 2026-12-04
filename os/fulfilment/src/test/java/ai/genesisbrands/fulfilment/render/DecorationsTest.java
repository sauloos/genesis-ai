package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.PrintTemplate;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class DecorationsTest {

    public static final String HAT = """
        {"trim":{"w":120,"h":55,"unit":"mm"},"bleed":0,"dpi":300,"decoration":"embroidery","threads":6,
         "printAreas":[{"key":"front","x":0,"y":0,"w":120,"h":55}],
         "decorations":[
           {"key":"embroidery","label":"Embroidered","method":"embroidery","threads":6},
           {"key":"dtf","label":"Printed transfer (DTF)","method":"print",
            "partnerSkus":{"printify":"1446/99/front_dtf"},"baseCost":{"USD":14.5},
            "spec":{"printAreas":[{"key":"front","x":0,"y":0,"w":110,"h":50}]}}]}""";

    public static PrintTemplate hat() {
        PrintTemplate t = new PrintTemplate();
        t.setId("dad-hat");
        t.setName("Dad hat");
        t.setPrintSpecJson(HAT);
        t.setPartnerSkusJson("{\"printify\":\"1446/99/front\"}");
        return t;
    }

    @Test
    void theFirstOfferedDecorationIsTheDefault() {
        assertThat(Decorations.offered(HAT)).extracting(Decorations.Option::key).containsExactly("embroidery", "dtf");
        assertThat(Decorations.defaultKey(HAT)).isEqualTo("embroidery");
        assertThat(Decorations.isDefault(HAT, null)).isTrue();
        assertThat(Decorations.isDefault(HAT, "embroidery")).isTrue();
        assertThat(Decorations.isDefault(HAT, "dtf")).isFalse();
        assertThat(Decorations.find(HAT, "").orElseThrow().key()).isEqualTo("embroidery");
        assertThat(Decorations.find(HAT, "laser")).isEmpty();
        assertThat(Decoration.of(HAT).embroidery()).isTrue();
    }

    @Test
    void keysDefaultToTheMethodAndDuplicatesAreDropped() {
        String spec = """
            {"decorations":[{"method":"print"},{"method":"print","label":"Again"},{"method":"bogus","key":"x"}]}""";
        assertThat(Decorations.offered(spec)).extracting(Decorations.Option::key).containsExactly("print", "x");
        assertThat(Decorations.offered(spec).get(0).label()).isEqualTo("print");
        assertThat(Decorations.offered(spec).get(1).method()).isEqualTo("print");
        assertThat(Decorations.offered("{}")).isEmpty();
        assertThat(Decorations.offered(null)).isEmpty();
    }

    @Test
    void aChoiceIsOfferedOnlyWithMoreThanOneDecoration() {
        assertThat(Decorations.choosable(HAT)).isTrue();
        assertThat(Decorations.choices(HAT)).extracting(m -> m.get("key")).containsExactly("embroidery", "dtf");
        String one = "{\"decorations\":[{\"method\":\"embroidery\",\"label\":\"Embroidered\"}]}";
        assertThat(Decorations.choosable(one)).isFalse();
        assertThat(Decorations.choices(one)).isEmpty();
    }

    @Test
    void dtfResolvesToAFlatPrintWithItsOwnAreas() {
        String dtf = Decorations.applyTo(HAT, "dtf");
        assertThat(dtf).doesNotContain("decorations").doesNotContain("threads");
        assertThat(Decoration.of(dtf)).isEqualTo(Decoration.PRINT);
        assertThat(dtf).contains("\"w\":110");
        assertThat(Decorations.of(HAT, "embroidery").embroidery()).isTrue();
        assertThat(Decorations.of(HAT, "embroidery").threads()).isEqualTo(6);
        assertThat(Decorations.applyTo(HAT, "unknown")).isEqualTo(HAT);
    }

    @Test
    void effectiveIsADetachedCopyWithTheChoiceResolved() {
        PrintTemplate t = hat();
        PrintTemplate e = Decorations.effective(t, Map.of(Decorations.OPTION, "dtf"));
        assertThat(e).isNotSameAs(t);
        assertThat(e.getId()).isEqualTo("dad-hat");
        assertThat(e.getPartnerSkusJson()).isEqualTo(t.getPartnerSkusJson());
        assertThat(Decoration.of(e.getPrintSpecJson()).method()).isEqualTo("print");
        assertThat(t.getPrintSpecJson()).isEqualTo(HAT);
        assertThat(Decoration.of(Decorations.effective(t, Map.of()).getPrintSpecJson()).embroidery()).isTrue();

        PrintTemplate plain = new PrintTemplate();
        plain.setPrintSpecJson("{\"decoration\":\"embroidery\"}");
        assertThat(Decorations.effective(plain, Map.of(Decorations.OPTION, "dtf"))).isSameAs(plain);
    }

    @Test
    void limitsDifferBetweenStitchesAndPrintButNotForTheSameChoice() {
        assertThat(Decorations.limitsDiffer(HAT, "embroidery", "dtf")).isTrue();
        assertThat(Decorations.limitsDiffer(HAT, null, "embroidery")).isFalse();
        assertThat(Decorations.limitsDiffer(HAT, "dtf", "dtf")).isFalse();
        String twoThreads = """
            {"decorations":[{"key":"a","label":"A","method":"embroidery","threads":6},
                            {"key":"b","label":"B","method":"embroidery","threads":6}]}""";
        assertThat(Decorations.limitsDiffer(twoThreads, "a", "b")).isFalse();
    }

    @Test
    void theChoiceCanCarryItsOwnCostEstimate() {
        assertThat(Decorations.baseCost(HAT, "dtf", "usd")).contains(14.5);
        assertThat(Decorations.baseCost(HAT, "embroidery", "USD")).isEmpty();
    }
}
