package ai.genesisbrands.fulfilment.templates;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateSpecValidatorTest {

    @Test
    void acceptsAGoodPrintSpec() {
        assertEquals(0, TemplateSpecValidator.validatePrintSpec("""
            {"trim":{"w":85,"h":55,"unit":"mm"},"bleed":3,"dpi":300,"colourMode":"CMYK",
             "printAreas":[{"key":"front","x":0,"y":0,"w":85,"h":55}]}""", true).size());
    }

    @Test
    void reportsEveryProblemWithItsPath() {
        var errs = TemplateSpecValidator.validatePrintSpec("""
            {"trim":{"w":0,"h":55,"unit":"cm"},"bleed":-1,"dpi":10,"colourMode":"X",
             "printAreas":[{"key":"a","x":0,"y":0,"w":1,"h":1},{"key":"a","x":-1,"y":0,"w":0,"h":1}]}""", true);
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.trim.w")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.trim.unit")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.bleed")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.dpi")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.colourMode")));
        assertTrue(errs.stream().anyMatch(e -> e.contains("duplicate")));
        assertTrue(errs.stream().anyMatch(e -> e.contains("printAreas[1].x")));
    }

    @Test
    void requiredOnlyWhenPrinted() {
        assertEquals(1, TemplateSpecValidator.validatePrintSpec(null, true).size());
        assertEquals(0, TemplateSpecValidator.validatePrintSpec("", false).size());
        assertTrue(TemplateSpecValidator.validatePrintSpec("{nope", true).get(0).contains("not valid JSON"));
    }

    @Test
    void decorations() {
        assertEquals(0, TemplateSpecValidator.validatePrintSpec(
            ai.genesisbrands.fulfilment.render.DecorationsTest.HAT, true).size());
        var errs = TemplateSpecValidator.validatePrintSpec("""
            {"trim":{"w":120,"h":55,"unit":"mm"},"bleed":0,"dpi":300,
             "printAreas":[{"key":"front","x":0,"y":0,"w":120,"h":55}],
             "decorations":[{"method":"embroidery","label":"A","threads":40},
                            {"method":"embroidery","label":"B"},
                            {"key":"dtf","method":"glue","partnerSkus":{"printify":""},"baseCost":{"usd":-1}}]}""", true);
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.decorations[0].threads")));
        assertTrue(errs.stream().anyMatch(e -> e.contains("decorations[1].key: duplicate")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.decorations[2].method")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.decorations[2].label")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.decorations[2].partnerSkus.printify")));
        assertTrue(errs.stream().anyMatch(e -> e.contains("decorations[2].baseCost")));
        var specErr = TemplateSpecValidator.validatePrintSpec("""
            {"trim":{"w":120,"h":55,"unit":"mm"},"bleed":0,"dpi":300,
             "printAreas":[{"key":"front","x":0,"y":0,"w":120,"h":55}],
             "decorations":[{"method":"embroidery","label":"A"},
                            {"key":"dtf","method":"print","label":"B","spec":{"dpi":10}}]}""", true);
        assertTrue(specErr.stream().anyMatch(e -> e.startsWith("printSpec.decorations[1].spec") && e.contains("dpi")), specErr.toString());
    }

    @Test
    void optionsSchema() {
        assertEquals(0, TemplateSpecValidator.validateOptionsSchema("""
            {"sizes":[{"key":"A4"}],"stocks":[{"key":"s"}],"quantityTiers":[50,100]}""").size());
        var errs = TemplateSpecValidator.validateOptionsSchema("""
            {"sizes":[{"key":"A4"},{"key":"A4"},{}],"quantityTiers":[100,50,0]}""");
        assertEquals(4, errs.size());
    }

    @Test
    void currencyMap() {
        assertEquals(0, TemplateSpecValidator.validateCurrencyMap("{\"USD\":4.5,\"GBP\":3}", "baseCost").size());
        assertEquals(2, TemplateSpecValidator.validateCurrencyMap("{\"usd\":-1}", "baseCost").size());
    }

    @Test
    void aBookListsWhatItAcceptsAndSaneFigures() {
        assertEquals(0, TemplateSpecValidator.validatePrintSpec("""
            {"trim":{"w":210,"h":280,"unit":"mm"},"accepts":["brand-book"],
             "book":{"minPages":24,"maxPages":200,"pageStep":2,"coverWrapMm":17}}""", true).size());
        var errs = TemplateSpecValidator.validatePrintSpec("""
            {"trim":{"w":210,"h":280,"unit":"mm"},"accepts":[""],
             "book":{"minPages":50,"maxPages":20,"pageStep":0,"coverWrapMm":-1}}""", true);
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.accepts[0]")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.book.maxPages")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.book.pageStep")));
        assertTrue(errs.stream().anyMatch(e -> e.startsWith("printSpec.book.coverWrapMm")));
        var noAccepts = TemplateSpecValidator.validatePrintSpec("""
            {"trim":{"w":210,"h":280,"unit":"mm"},"book":{"minPages":24}}""", true);
        assertTrue(noAccepts.stream().anyMatch(e -> e.contains("printSpec.accepts")));
    }
}
