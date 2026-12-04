package ai.genesisbrands.agent.logo;

/** The words a client reads about the logo family, in the brand kit and in the ZIP's README. */
public final class LogoFamilyText {

    public static final String CLEAR_SPACE =
        "Clear space: leave at least half the symbol's height empty on every side.";
    public static final String MINIMUM_SIZE =
        "Smallest size: 25 mm (100 px) wide for the full logo, 6 mm (24 px) for the symbol.";

    private LogoFamilyText() {}

    public static String label(String key) {
        return switch (key) {
            case LogoFamily.LOCKUP -> "Original logo";
            case LogoFamily.HORIZONTAL -> "Full logo, horizontal";
            case LogoFamily.STACKED -> "Stacked";
            case LogoFamily.SYMBOL -> "Symbol";
            case LogoFamily.WORDMARK -> "Wordmark";
            case LogoFamily.DESCRIPTOR -> "With descriptor";
            case LogoFamily.ICON -> "App icon and favicon";
            default -> key;
        };
    }

    public static String note(String key) {
        return switch (key) {
            case LogoFamily.LOCKUP -> "the approved logo as it was drawn";
            case LogoFamily.HORIZONTAL -> "symbol beside the name, for headers, signs and wide spaces";
            case LogoFamily.STACKED -> "symbol above the name, for square and tall spaces";
            case LogoFamily.SYMBOL -> "the mark alone, for small spaces and social avatars";
            case LogoFamily.WORDMARK -> "the name alone, when the symbol is already nearby";
            case LogoFamily.DESCRIPTOR -> "the logo with what you do beneath it, for signs, labels and first meetings";
            case LogoFamily.ICON -> "for apps, browser tabs and profile pictures";
            default -> "";
        };
    }
}
