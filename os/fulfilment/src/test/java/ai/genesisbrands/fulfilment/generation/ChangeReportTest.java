package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.render.FaceContent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChangeReportTest {

    @Test
    void collectsLeftOutDetailsOnceEachAndKeepsTheLastWordOnTheChange() {
        AssetGenerationService.ChangeReport r = new AssetGenerationService.ChangeReport();
        r.add(Map.of("headline", "Brazil", "needsFromClient", List.of("flavour notes", " the  price "), "changeMade", "None"));
        r.add(Map.of("headline", "Brazil", "needsFromClient", List.of("Flavour notes"), "changeMade", "some"));

        assertEquals(List.of("flavour notes", "the price"), r.leftOut());
        assertEquals("some", r.changeMade());
    }

    @Test
    void ignoresAnythingThatIsNotAPlainShortDetailOrAKnownAmount() {
        AssetGenerationService.ChangeReport r = new AssetGenerationService.ChangeReport();
        r.add(Map.of("needsFromClient", List.of(3, "", "x".repeat(81)), "changeMade", "mostly"));
        r.add(null);

        assertTrue(r.leftOut().isEmpty());
        assertNull(r.changeMade());
    }

    @Test
    void theReportNeverReachesTheLayout() {
        Map<String, Object> clean = FaceContent.clean(Map.of("headline", "Brazil",
            "needsFromClient", List.of("flavour notes"), "changeMade", "none"));
        assertFalse(clean.containsKey("needsFromClient"));
        assertFalse(clean.containsKey("changeMade"));
    }

    @Test
    void theReportIsAskedForInPlainClientWords() {
        assertTrue(AssetGenerationService.CHANGE_REPORT.contains("\"needsFromClient\""));
        assertTrue(AssetGenerationService.CHANGE_REPORT.contains("Never invent"));
    }
}
