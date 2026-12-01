package ai.genesisbrands.service;

/** What the help drawer shows: a plain explanation and, when there is one, an example answer. */
public record QuestionHelp(String explanation, String example) {

    public static final QuestionHelp NONE = new QuestionHelp(null, null);

    public boolean isEmpty() {
        return (explanation == null || explanation.isBlank()) && (example == null || example.isBlank());
    }
}
