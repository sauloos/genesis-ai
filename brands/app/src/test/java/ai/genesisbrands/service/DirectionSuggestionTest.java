package ai.genesisbrands.service;

import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.agent.core.DirectionBrief.CreativeDirection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DirectionSuggestionTest {

    private static DirectionBrief brief(CreativeDirection d, String summary) {
        var purpose = new DirectionBrief.PurposeDerivation(summary, null, null, null, null, null, null, null, null, null, null, null);
        return new DirectionBrief("e", null, null, d, null, null, purpose);
    }

    private final List<DirectionBrief> briefs = List.of(
        brief(CreativeDirection.ANCHORED, "Stays close."),
        brief(CreativeDirection.EVOLVED, "A warmer, braver you. It keeps your regulars."),
        brief(CreativeDirection.DISRUPTIVE, "Bold."));

    @Test
    void defaultDirectionUsesItsOwnSummaryAsOneSentence() {
        var r = DirectionSuggestion.suggest(briefs, null, "evolved").orElseThrow();
        assertEquals("EVOLVED", r.direction());
        assertEquals("A warmer, braver you.", r.reason());
    }

    @Test
    void keepingTheLogoSuggestsAnchored() {
        assertEquals("ANCHORED", DirectionSuggestion.suggest(briefs, "keep", "evolved").orElseThrow().direction());
    }

    @Test
    void blankConfigOrBadKeySuggestsNothing() {
        assertTrue(DirectionSuggestion.suggest(briefs, "keep", " ").isEmpty());
        assertTrue(DirectionSuggestion.suggest(briefs, null, "nope").isEmpty());
    }
}
