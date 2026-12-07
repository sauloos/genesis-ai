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

    @Test
    void aCatalogueKindNamesItsAgentsKindWhateverItsCase() {
        AssetKindCatalog c = new AssetKindCatalog(Map.of(
            "letterhead", kind("letterhead", "stationery", LayoutFamily.DOCUMENT),
            "business-card", kind("business-card", "stationery", LayoutFamily.CARD)));
        assertEquals(LayoutFamily.DOCUMENT, c.familyFor("LETTERHEAD", "stationery"));
        assertEquals(LayoutFamily.CARD, c.familyFor("BUSINESS_CARD", "stationery"));
        // Only the producing agent's own kinds count.
        assertEquals(LayoutFamily.POSTER, c.familyFor("LETTERHEAD", "marketing-print"));
    }

    @Test
    void aDigitalKitItemIsMadeOfThePiecesItsAgentDeclares() throws Exception {
        java.util.Map<String, AssetKindCatalog.AssetKind> out = new java.util.LinkedHashMap<>();
        Map<String, Object> spec = Map.of("trim", Map.of("w", 1080, "h", 1350, "unit", "px"));
        java.util.Map<String, Object> kinds = new java.util.LinkedHashMap<>();
        kinds.put("profile-avatar", Map.of("layout", "mark", "spec", spec, "kit", Map.of("SOCIAL_KIT", 1)));
        kinds.put("post-template", Map.of("layout", "poster", "spec", spec, "kit", Map.of("SOCIAL_POSTS", 4)));
        kinds.put("story-template", Map.of("layout", "poster", "spec", spec, "kit", Map.of("SOCIAL_POSTS", 2)));
        kinds.put("video-background", Map.of("layout", "poster", "spec", spec));
        AssetKindCatalog.parse(Map.of("agent", "social-kit", "kinds", kinds), new com.fasterxml.jackson.databind.ObjectMapper(), out);
        AssetKindCatalog c = new AssetKindCatalog(out);
        var posts = c.kitPieces("social-kit", "SOCIAL_POSTS");
        assertEquals(2, posts.size());
        assertEquals("post-template", posts.get(0).kind().id());
        assertEquals(6, posts.stream().mapToInt(AssetKindCatalog.KitPiece::count).sum());
        assertEquals(1, c.kitPieces("social-kit", "SOCIAL_KIT").size());
        assertEquals(0, c.kitPieces("office-templates", "SOCIAL_KIT").size());
    }
}
