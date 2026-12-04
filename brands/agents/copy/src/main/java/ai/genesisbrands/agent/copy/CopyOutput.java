package ai.genesisbrands.agent.copy;

import java.util.List;

public record CopyOutput(
    String engagementId,
    String tagline,
    String missionStatement,
    String brandStory,
    String elevatorPitch,
    ToneGuide toneGuide,
    VisionPillars vision,
    List<BrandValue> values,
    List<VocabularyEntry> vocabulary,
    String reasoning,
    int iteration,
    NameSystem names
) {
    /** Copy made before names existed, or by callers that have none. */
    public CopyOutput(String engagementId, String tagline, String missionStatement, String brandStory,
                      String elevatorPitch, ToneGuide toneGuide, VisionPillars vision, List<BrandValue> values,
                      List<VocabularyEntry> vocabulary, String reasoning, int iteration) {
        this(engagementId, tagline, missionStatement, brandStory, elevatorPitch, toneGuide, vision, values,
            vocabulary, reasoning, iteration, null);
    }

    public CopyOutput withNames(NameSystem names) {
        return new CopyOutput(engagementId, tagline, missionStatement, brandStory, elevatorPitch, toneGuide,
            vision, values, vocabulary, reasoning, iteration, names);
    }

    /**
     * How the brand is named: descriptor options (what the business does, in two or three words)
     * with a recommendation, the one in use and who chose it, and the registered name for legal
     * lines only.
     *
     * @param chosenBy "recommended" (nobody picked yet), "client" (the client picked or wrote it)
     *                 or "suggested" (filled in for an older brand, not yet confirmed)
     */
    public record NameSystem(List<Descriptor> descriptors, String recommended, String chosen,
                             String chosenBy, String legalName, String chosenFullName) {
        public static final int MAX_DESCRIPTOR = 40;

        public NameSystem(List<Descriptor> descriptors, String recommended, String chosen, String chosenBy, String legalName) {
            this(descriptors, recommended, chosen, chosenBy, legalName, null);
        }

        /** The descriptor in use: the chosen one, else the recommended one; null when there is none. */
        public String descriptor() {
            if (chosen != null && !chosen.isBlank()) return chosen;
            return recommended != null && !recommended.isBlank() ? recommended : null;
        }

        /**
         * The name and the descriptor in use written as one name in running text, as the Copy agent
         * decided it ("One Way Coffee Roasters", never "One Way Coffee Coffee Roasters"); null when it
         * has not decided one, and callers then fall back to {@code BrandNames.fullName}.
         */
        public String fullName() {
            String d = descriptor();
            if (d == null) return null;
            if (d.equals(chosen) && chosenFullName != null && !chosenFullName.isBlank()) return chosenFullName;
            if (descriptors == null) return null;
            return descriptors.stream().filter(o -> o != null && d.equalsIgnoreCase(o.text()))
                .map(Descriptor::fullName).filter(f -> f != null && !f.isBlank()).findFirst().orElse(null);
        }

        /** The option the agent proposed with this text, or null when the client wrote their own. */
        public Descriptor option(String text) {
            if (text == null || descriptors == null) return null;
            return descriptors.stream().filter(o -> o != null && text.equalsIgnoreCase(o.text())).findFirst().orElse(null);
        }

        public NameSystem withChosen(String text, String by) {
            return withChosen(text, by, null);
        }

        public NameSystem withChosen(String text, String by, String fullName) {
            return new NameSystem(descriptors, recommended, text, by, legalName, fullName);
        }

        public NameSystem withLegalName(String legal) {
            return new NameSystem(descriptors, recommended, chosen, chosenBy, legal, chosenFullName);
        }
    }

    /**
     * @param text     the descriptor as it sits under the name, a phrase of its own ("Coffee Roasters")
     * @param fullName the name and this descriptor written as one name, without a word said twice
     */
    public record Descriptor(String text, String reason, String fullName) {
        public Descriptor(String text, String reason) {
            this(text, reason, null);
        }
    }

    public record ToneGuide(
        List<String> principles,
        List<ToneExample> examples
    ) {}

    public record ToneExample(
        String principle,
        String doThis,
        String notThis
    ) {}

    public record VisionPillars(
        String growth,
        String environment,
        String philanthropy,
        String fame,
        String productivity,
        String location
    ) {}

    public enum IconCategory {
        ACHIEVEMENT, PERSON, SOCIAL, PLAYFUL, FORMAL, NATURE, STRUCTURE, INNOVATION
    }

    public record BrandValue(
        String name,
        String description,
        IconCategory iconCategory
    ) {}

    public record VocabularyEntry(
        String word,
        String meaning
    ) {}
}
