package ai.genesisbrands.fulfilment.templates;

import java.util.Locale;
import java.util.Map;

/**
 * Starting swatches for colour names partners use. Partners send names only, so the admin page
 * suggests a hex from here and the admin can correct it; whatever they save is what clients see.
 */
public final class ColourSwatches {

    private static final Map<String, String> HEX = Map.ofEntries(
        Map.entry("white", "#ffffff"), Map.entry("black", "#111111"), Map.entry("navy", "#1f2a44"),
        Map.entry("navy blue", "#1f2a44"), Map.entry("french navy", "#1b2a4a"), Map.entry("royal", "#2b4fa8"),
        Map.entry("royal blue", "#2b4fa8"), Map.entry("blue", "#2f6db5"), Map.entry("light blue", "#a9c8e8"),
        Map.entry("sky blue", "#8ec1e6"), Map.entry("baby blue", "#bcd6ee"), Map.entry("denim", "#4a6789"),
        Map.entry("indigo", "#3b4a7a"), Map.entry("teal", "#1f7a7a"), Map.entry("turquoise", "#2fb8b0"),
        Map.entry("aqua", "#57c4c8"), Map.entry("mint", "#a8e0c5"), Map.entry("green", "#2e8b57"),
        Map.entry("kelly green", "#1f8f4e"), Map.entry("irish green", "#1f9a52"), Map.entry("forest green", "#24412f"),
        Map.entry("forest", "#24412f"), Map.entry("bottle green", "#1d3b2a"), Map.entry("military green", "#575b3c"),
        Map.entry("olive", "#5f6236"), Map.entry("khaki", "#b5a37b"), Map.entry("sage", "#a3b18a"),
        Map.entry("lime", "#a4cf3c"), Map.entry("yellow", "#f4d03f"), Map.entry("daisy", "#f6d54a"),
        Map.entry("gold", "#e0a526"), Map.entry("mustard", "#c9a227"), Map.entry("orange", "#ef7d2d"),
        Map.entry("burnt orange", "#c4561f"), Map.entry("red", "#c8102e"), Map.entry("cherry red", "#b0182e"),
        Map.entry("cardinal", "#8c1d2c"), Map.entry("burgundy", "#6d1f2e"), Map.entry("maroon", "#5b1f2a"),
        Map.entry("wine", "#5e2131"), Map.entry("pink", "#f2a7c3"), Map.entry("light pink", "#f6c9d6"),
        Map.entry("azalea", "#ee7fb0"), Map.entry("heliconia", "#d9488f"), Map.entry("fuchsia", "#c2307e"),
        Map.entry("purple", "#5b3a8e"), Map.entry("lavender", "#b9a7d6"), Map.entry("lilac", "#c3a9d4"),
        Map.entry("brown", "#5a3d2b"), Map.entry("chocolate", "#4a2f24"), Map.entry("tan", "#c4a27a"),
        Map.entry("sand", "#d8c8a8"), Map.entry("beige", "#e3d5b8"), Map.entry("natural", "#efe6d2"),
        Map.entry("cream", "#f3ead2"), Map.entry("ivory", "#f6f0dc"), Map.entry("off white", "#f4f1e8"),
        Map.entry("grey", "#8f9396"), Map.entry("gray", "#8f9396"), Map.entry("light grey", "#c9cbcd"),
        Map.entry("dark grey", "#4b4f54"), Map.entry("charcoal", "#3e4247"), Map.entry("graphite", "#45484c"),
        Map.entry("ash", "#d3d4d2"), Map.entry("ash grey", "#d3d4d2"), Map.entry("silver", "#bfc1c2"),
        Map.entry("sport grey", "#a3a5a6"), Map.entry("heather grey", "#a7a9ab"), Map.entry("athletic heather", "#b0b2b3"),
        Map.entry("dark heather", "#474a4f"), Map.entry("heather navy", "#3c4459"), Map.entry("heather", "#a7a9ab"),
        Map.entry("asphalt", "#505357"), Map.entry("stone", "#c9c1b1"), Map.entry("transparent", "#f5f5f5"),
        Map.entry("clear", "#f5f5f5"));

    private ColourSwatches() {}

    /** A suggested hex for a partner's colour name, or null when the name is unknown. */
    public static String hex(String name) {
        if (name == null) return null;
        String n = name.toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ').replaceAll("\\s+", " ").trim();
        if (HEX.containsKey(n)) return HEX.get(n);
        // "Heather Royal", "Solid Black Triblend": try the last words, then each word.
        String[] w = n.split(" ");
        for (int i = 1; i < w.length; i++) {
            String tail = String.join(" ", java.util.Arrays.copyOfRange(w, i, w.length));
            if (HEX.containsKey(tail)) return HEX.get(tail);
        }
        for (String part : w) if (HEX.containsKey(part)) return HEX.get(part);
        return null;
    }

    /** A template option key from a partner's name: "Heather Grey" to {@code heather-grey}. */
    public static String key(String name) {
        if (name == null) return null;
        String k = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (k.length() > 60) k = k.substring(0, 60);
        return k.isBlank() ? null : k;
    }
}
