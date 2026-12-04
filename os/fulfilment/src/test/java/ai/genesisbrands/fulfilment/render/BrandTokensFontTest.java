package ai.genesisbrands.fulfilment.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BrandTokensFontTest {

    @Test
    void aBriefsFontNoteBecomesAGoogleFontsFamily() {
        assertEquals("Archivo", BrandTokens.fontFamily("Archivo (Black/Expanded)"));
        assertEquals("Archivo", BrandTokens.fontFamily("'Archivo Black', sans-serif"));
        assertEquals("Inter", BrandTokens.fontFamily("Inter Semi Bold Italic"));
        assertEquals("Playfair Display", BrandTokens.fontFamily("Playfair Display"));
        assertEquals("Space Grotesk", BrandTokens.fontFamily("Space Grotesk (700)"));
        assertNull(BrandTokens.fontFamily("(bold)"));
        assertNull(BrandTokens.fontFamily(null));
    }

    @Test
    void theLegalFormIsNotPartOfTheName() {
        assertEquals("One Way Coffee", BrandTokens.displayName("One Way Coffee LTD"));
        assertEquals("One Way Coffee Roasters", BrandTokens.displayName("One Way Coffee Roasters"));
    }
}
