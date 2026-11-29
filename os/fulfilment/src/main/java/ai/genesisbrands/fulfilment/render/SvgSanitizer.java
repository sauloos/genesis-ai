package ai.genesisbrands.fulfilment.render;

import java.util.regex.Pattern;

/**
 * Strips the active parts of an SVG before it is inlined into a layout: scripts, foreign objects,
 * event handlers, external references and anything outside the root {@code <svg>} element. The
 * render browser also runs with JavaScript off and every network request blocked, so this is a
 * second layer, not the only one.
 */
public final class SvgSanitizer {

    private static final int MAX_LENGTH = 400_000;
    private static final Pattern SCRIPT = Pattern.compile("(?is)<script\\b.*?(</script\\s*>|$)");
    private static final Pattern FOREIGN = Pattern.compile("(?is)<foreignObject\\b.*?(</foreignObject\\s*>|$)");
    private static final Pattern STYLE_IMPORT = Pattern.compile("(?i)@import[^;]*;?");
    private static final Pattern HANDLER = Pattern.compile("(?i)\\s+on[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)");
    private static final Pattern EXTERNAL_HREF = Pattern.compile(
        "(?i)\\s+(xlink:)?href\\s*=\\s*(\"(?!#|data:image/)[^\"]*\"|'(?!#|data:image/)[^']*')");
    private static final Pattern JS_URL = Pattern.compile("(?i)javascript:");
    private static final Pattern CSS_URL = Pattern.compile("(?i)url\\(\\s*['\"]?(?!#)[^)]*\\)");

    private SvgSanitizer() {}

    /** The cleaned SVG, or null when the input holds no {@code <svg>} element. */
    public static String sanitize(String svg) {
        if (svg == null) return null;
        String s = svg.length() > MAX_LENGTH ? svg.substring(0, MAX_LENGTH) : svg;
        int start = s.toLowerCase().indexOf("<svg");
        int end = s.toLowerCase().lastIndexOf("</svg>");
        if (start < 0 || end < start) return null;
        s = s.substring(start, end + "</svg>".length());
        s = SCRIPT.matcher(s).replaceAll("");
        s = FOREIGN.matcher(s).replaceAll("");
        s = STYLE_IMPORT.matcher(s).replaceAll("");
        s = HANDLER.matcher(s).replaceAll("");
        s = EXTERNAL_HREF.matcher(s).replaceAll("");
        s = JS_URL.matcher(s).replaceAll("");
        s = CSS_URL.matcher(s).replaceAll("none");
        return s;
    }
}
