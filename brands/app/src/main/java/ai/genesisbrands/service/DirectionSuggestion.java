package ai.genesisbrands.service;

import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.agent.core.DirectionBrief.CreativeDirection;

import java.util.List;
import java.util.Optional;

/**
 * Picks the direction we suggest to the client, and one plain sentence on why, from output the run
 * has already produced (the client's logo decision and each direction's own summary). No model call,
 * so it can never fail a run or cost anything. The wording is for the client: it never quotes the
 * internal playbook.
 */
final class DirectionSuggestion {

    record Result(String direction, String reason) {}

    private DirectionSuggestion() {}

    /**
     * @param briefs      the three derived briefs
     * @param logoDecision the client's choice about their current logo ("keep", "evolve", "fresh") or null
     * @param defaultKey  the configured default direction (any case); blank turns suggesting off
     */
    static Optional<Result> suggest(List<DirectionBrief> briefs, String logoDecision, String defaultKey) {
        if (defaultKey == null || defaultKey.isBlank() || briefs == null || briefs.isEmpty()) return Optional.empty();
        CreativeDirection dir;
        String reason = null;
        if ("keep".equals(logoDecision)) {
            dir = CreativeDirection.ANCHORED;
            reason = "You wanted to keep your logo, and this direction stays closest to who you are today.";
        } else if ("evolve".equals(logoDecision)) {
            dir = CreativeDirection.EVOLVED;
            reason = "You wanted to develop your logo, not replace it, and this direction takes it a confident step forward.";
        } else {
            try {
                dir = CreativeDirection.valueOf(defaultKey.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
        final CreativeDirection chosen = dir;
        if (reason == null) {
            reason = briefs.stream().filter(b -> b.direction() == chosen).findFirst()
                .map(DirectionBrief::purpose).map(DirectionBrief.PurposeDerivation::summary)
                .map(DirectionSuggestion::oneSentence).orElse(null);
        }
        return Optional.of(new Result(chosen.name(), reason));
    }

    /** The first sentence, trimmed to fit the 400-character column; null when there is nothing usable. */
    static String oneSentence(String text) {
        if (text == null) return null;
        String t = text.replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return null;
        int end = t.indexOf(". ");
        if (end > 0) t = t.substring(0, end + 1);
        if (t.length() > 300) t = t.substring(0, 297).trim() + "...";
        return t;
    }
}
