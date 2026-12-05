package ai.genesisbrands.agent.brandbook;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The TrueType file of a Google Fonts family, for setting the brand name on a book's spine in the
 * brand book's own heading face. Google's CSS API serves TrueType URLs to a client that is not a
 * browser; both the CSS and the font come from Google's own hosts only. Cached per family for the
 * life of the process, misses included, so a family Google does not have is asked for once.
 */
final class SpineFonts {

    /** The face used when the cover's own face cannot be found on Google Fonts. */
    static final String FALLBACK_FAMILY = "Fraunces";

    private static final Pattern TTF = Pattern.compile("url\\((https://fonts\\.gstatic\\.com/[^)\\s]+\\.ttf)\\)");
    private static final Pattern FAMILY = Pattern.compile("^[A-Za-z0-9 ]{1,60}$");
    private static final Map<String, Optional<byte[]>> CACHE = new ConcurrentHashMap<>();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NORMAL).build();

    private SpineFonts() {
    }

    /** Fetches from Google Fonts: the family at weight 600, then at its default weight. */
    static final Function<String, byte[]> GOOGLE = family -> {
        if (family == null || !FAMILY.matcher(family).matches()) return null;
        return CACHE.computeIfAbsent(family, f -> Optional.ofNullable(fetch(f + ":wght@600")).or(() -> Optional.ofNullable(fetch(f))))
            .orElse(null);
    };

    private static byte[] fetch(String spec) {
        try {
            String css = HTTP.send(HttpRequest.newBuilder(URI.create("https://fonts.googleapis.com/css2?family="
                        + URLEncoder.encode(spec, StandardCharsets.UTF_8).replace("%3A", ":").replace("%40", "@")))
                    .timeout(Duration.ofSeconds(8)).header("User-Agent", "genesis-print/1").GET().build(),
                HttpResponse.BodyHandlers.ofString()).body();
            Matcher m = TTF.matcher(css == null ? "" : css);
            if (!m.find()) return null;
            HttpResponse<byte[]> font = HTTP.send(HttpRequest.newBuilder(URI.create(m.group(1)))
                .timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            return font.statusCode() == 200 && font.body().length > 0 && font.body().length < 5_000_000 ? font.body() : null;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return null;
        }
    }

    /**
     * The family name in a PDF font name: "ABCDEF+PlayfairDisplay-Bold" is "Playfair Display",
     * "Fraunces_144pt-SemiBold" is "Fraunces". Null when nothing usable is left.
     */
    static String familyOf(String pdfFontName) {
        if (pdfFontName == null) return null;
        String n = pdfFontName.contains("+") ? pdfFontName.substring(pdfFontName.indexOf('+') + 1) : pdfFontName;
        n = n.split("[-_,]", 2)[0];
        n = n.replaceAll("([a-z])([A-Z])", "$1 $2").replaceAll("([A-Z])([A-Z][a-z])", "$1 $2").trim();
        return n.isEmpty() || !FAMILY.matcher(n).matches() ? null : n;
    }
}
