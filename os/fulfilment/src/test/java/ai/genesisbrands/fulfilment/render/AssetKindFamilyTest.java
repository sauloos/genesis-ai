package ai.genesisbrands.fulfilment.render;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AssetKindFamilyTest {

    private static AssetKindCatalog.AssetKind kind(String id, String agent, LayoutFamily f) {
        return new AssetKindCatalog.AssetKind(id, agent, id, agent, f, false, "{}", "");
    }

    @Test
    void aCatalogueProductTypeTakesTheFamilyItsAgentAlwaysUses() {
        AssetKindCatalog c = new AssetKindCatalog(Map.of(
            "apparel-front", kind("apparel-front", "merch-graphics", LayoutFamily.MARK),
            "mug-wrap", kind("mug-wrap", "merch-graphics", LayoutFamily.MARK),
            "flyer", kind("flyer", "marketing-print", LayoutFamily.POSTER),
            "postcard", kind("postcard", "marketing-print", LayoutFamily.MARK)));
        // A keyring is not a merch design kind, but every merch kind is a mark: not a text poster.
        assertEquals(LayoutFamily.MARK, c.familyFor("KEYCHAIN", "merch-graphics"));
        assertEquals(LayoutFamily.MARK, c.familyFor("mug-wrap", "anything"));
        // An agent with mixed families, or none, keeps the poster fallback.
        assertEquals(LayoutFamily.POSTER, c.familyFor("VOUCHER", "marketing-print"));
        assertEquals(LayoutFamily.POSTER, c.familyFor("X", null));
    }
}
