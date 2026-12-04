package ai.genesisbrands.agent.core;

import java.util.regex.Pattern;

/**
 * The brand name as the brand uses it, not as it is registered. Clients often type the registered
 * name ("One Way Coffee LTD"); a legal suffix belongs in legal lines only, never in a wordmark, a
 * headline or the brand book's running text. The direction-brief prompt already asks for the
 * trading name; this makes it hold even when the model copies the registered form.
 */
public final class BrandNames {

    private static final Pattern LEGAL_SUFFIX = Pattern.compile(
        "(?i)[\\s,]+(ltd\\.?|limited|llc|l\\.l\\.c\\.|inc\\.?|incorporated|plc|gmbh|s\\.?a\\.?|"
            + "pty\\.? ltd\\.?|co\\.? ltd\\.?|corp\\.?|ltda\\.?|b\\.?v\\.?|ag)\\s*$");

    /** Joining words that cannot start or end what is left once a repeated word is dropped. */
    private static final java.util.Set<String> JOINERS = java.util.Set.of("&", "+", "and", "of", "the", "-", "/", "for");

    private BrandNames() {}

    /**
     * The descriptor as it sits on its own line under the brand name. That line is read by itself,
     * so it stays whole even when it shares a word with the name: "One Way Coffee" over
     * "COFFEE ROASTERS". Null only when it merely echoes the name and adds nothing ("Coffee" under
     * "One Way Coffee"), or when either is blank.
     */
    public static String descriptorUnder(String brandName, String descriptor) {
        if (descriptor == null || descriptor.isBlank()) return null;
        if (brandName == null || brandName.isBlank()) return descriptor.strip();
        String rest = unrepeated(brandName, descriptor);
        return rest == null || trimJoiners(rest, true) == null ? null : descriptor.strip();
    }

    /**
     * The brand name as it sits over {@link #descriptorUnder} in a stacked lockup. The pair is read
     * together, so a word the line under it starts with is not said above it too: "One Way" over
     * "COFFEE ROASTERS", not "One Way Coffee" over it. Only the name's last words that open the
     * descriptor are dropped, and never all of the name; otherwise the name stays as it is.
     */
    public static String nameOver(String brandName, String descriptor) {
        if (brandName == null || brandName.isBlank()) return brandName;
        String under = descriptorUnder(brandName, descriptor);
        if (under == null) return brandName.strip();
        String[] name = brandName.strip().split("\\s+");
        String[] desc = under.split("\\s+");
        for (int n = Math.min(name.length - 1, desc.length); n >= 1; n--) {
            boolean same = true;
            for (int i = 0; i < n && same; i++) same = key(name[name.length - n + i]).equals(key(desc[i]));
            if (!same) continue;
            String left = trimJoiners(String.join(" ", java.util.Arrays.copyOf(name, name.length - n)), false);
            return left == null ? brandName.strip() : left;
        }
        return brandName.strip();
    }

    /**
     * The full name as the Copy agent decided it when it is usable (it keeps the brand name),
     * else {@link #fullName(String, String)}.
     */
    public static String fullName(String brandName, String descriptor, String decided) {
        if (decided != null && !decided.isBlank() && brandName != null && !brandName.isBlank()
            && decided.toLowerCase(java.util.Locale.ROOT).contains(brandName.strip().toLowerCase(java.util.Locale.ROOT))) {
            return decided.strip();
        }
        return fullName(brandName, descriptor);
    }

    /**
     * The brand name and descriptor written as one name in running text, without saying a word
     * twice: "One Way Coffee Roasters", "Hearth Bakery & Coffee". The brand name alone when the
     * descriptor adds nothing. The fallback when the Copy agent has not decided the full name.
     */
    public static String fullName(String brandName, String descriptor) {
        if (brandName == null || brandName.isBlank()) return brandName;
        String rest = unrepeated(brandName, descriptor);
        rest = rest == null ? null : trimJoiners(rest, false);
        return rest == null ? brandName.strip() : brandName.strip() + " " + rest;
    }

    private static String unrepeated(String brandName, String descriptor) {
        if (brandName == null || brandName.isBlank() || descriptor == null || descriptor.isBlank()) return null;
        java.util.Set<String> said = new java.util.HashSet<>();
        for (String w : brandName.strip().split("\\s+")) said.add(key(w));
        StringBuilder sb = new StringBuilder();
        for (String w : descriptor.strip().split("\\s+")) {
            if (!JOINERS.contains(w.toLowerCase(java.util.Locale.ROOT)) && said.contains(key(w))) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(w);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** Drops joining words at the end, and at the start too when {@code start}; null when only joiners are left. */
    private static String trimJoiners(String words, boolean start) {
        java.util.List<String> ws = new java.util.ArrayList<>(java.util.List.of(words.split(" ")));
        while (!ws.isEmpty() && JOINERS.contains(ws.get(ws.size() - 1).toLowerCase(java.util.Locale.ROOT))) ws.remove(ws.size() - 1);
        while (start && !ws.isEmpty() && JOINERS.contains(ws.get(0).toLowerCase(java.util.Locale.ROOT))) ws.remove(0);
        if (ws.stream().allMatch(w -> JOINERS.contains(w.toLowerCase(java.util.Locale.ROOT)))) return null;
        return String.join(" ", ws);
    }

    /** A word compared without case, punctuation or a plural or possessive s: "Coffee's" = "coffees" = "coffee". */
    private static String key(String word) {
        String k = word.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
        if (k.endsWith("ies") && k.length() > 4) return k.substring(0, k.length() - 3) + "y";
        if (k.endsWith("s") && k.length() > 3) k = k.substring(0, k.length() - 1);
        return k;
    }

    /** The name without a trailing legal suffix; null and blank pass through unchanged. */
    public static String tradingName(String name) {
        if (name == null || name.isBlank()) {
            return name;
        }
        String out = name.strip();
        String previous;
        do {
            previous = out;
            out = LEGAL_SUFFIX.matcher(out).replaceFirst("").strip();
        } while (!out.equals(previous) && !out.isEmpty());
        return out.isEmpty() ? name.strip() : out;
    }
}
