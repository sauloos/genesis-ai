package ai.genesisbrands.fulfilment.generation;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductPipelineHelpersTest {

    @Test
    void assetModulesMatchKindsWhateverTheirSpelling() {
        String module = "id: business-cards\nkinds: [BUSINESS_CARD, \"business-card-premium\", 'Postcard']\nrules: []\n";
        assertEquals(Set.of("business-card", "business-card-premium", "postcard"), ProductArtDirector.kindsOf(module));
        assertTrue(ProductArtDirector.kindsOf("rules: []").isEmpty());
        assertEquals("business-card", ProductArtDirector.norm(" BUSINESS_CARD "));
    }

    @Test
    void productTypeTagsReadLikeWords() {
        assertEquals("Business card premium", ProductTrainingTags.label("BUSINESS_CARD_PREMIUM"));
        assertEquals("Tshirt", ProductTrainingTags.label("tshirt"));
    }

    @Test
    void anArtDirectionDefaultsToTheShopAndNormalisesWhatWasPinned() {
        ArtDirection d = new ArtDirection(" logo_version ", " Symbol ", "  ");
        assertEquals("LOGO_VERSION", d.origin());
        assertEquals("symbol", d.logoVersion());
        assertNull(d.colourway());
        assertTrue(d.pinnedLogo());
        assertEquals(ArtDirection.SHOP, new ArtDirection(null, null, null).origin());
    }

    @Test
    void aRevisionShowsTheDirectorTheBriefTheChangeAndTheCurrentDesign() {
        ProductArtDirector.Ask ask = new ProductArtDirector.Ask("LABEL", "Product label", "packaging", null, "poster",
            null, null, "c1", ArtDirection.SHOP_DEFAULT, "A label for our Brazil, Cerrado Mineiro", "add flavour notes",
            null, "{\"headline\":\"Brazil\"}");
        String r = ProductArtDirector.request(ask);
        assertTrue(r.contains("The client wrote: \"A label for our Brazil, Cerrado Mineiro\""), r);
        assertTrue(r.contains("Change asked: \"add flavour notes\""), r);
        assertTrue(r.contains("# The current design (this is a revision)\n{\"headline\":\"Brazil\"}"), r);

        ProductArtDirector.Ask fresh = new ProductArtDirector.Ask("LABEL", "Product label", "packaging", null, "poster",
            null, null, "c1", ArtDirection.SHOP_DEFAULT, null, null, null);
        assertTrue(!ProductArtDirector.request(fresh).contains("current design"));
    }
}
