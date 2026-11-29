package ai.genesisbrands.fulfilment.render;

/** Colour arithmetic for {@code #rrggbb} values: WCAG luminance and contrast, and ink picking. */
public final class Colours {

    private Colours() {}

    /** WCAG relative luminance, 0 (black) to 1 (white). */
    public static double luminance(String hex) {
        int rgb = Integer.parseInt(hex.substring(1), 16);
        return 0.2126 * channel((rgb >> 16) & 0xff) + 0.7152 * channel((rgb >> 8) & 0xff) + 0.0722 * channel(rgb & 0xff);
    }

    /** WCAG contrast ratio between two colours, 1 to 21. */
    public static double contrast(String a, String b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /**
     * The text colour for a background: the brand's preferred ink when it reaches 4.5:1 there,
     * else near-black or white, whichever contrasts more.
     */
    public static String inkOn(String background, String preferred) {
        if (preferred != null && contrast(background, preferred) >= 4.5) return preferred;
        return contrast(background, "#141414") >= contrast(background, "#ffffff") ? "#141414" : "#ffffff";
    }

    private static double channel(int c) {
        double s = c / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
