package ai.genesisbrands.agent;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Widget stylesheets style themselves only through --theme-* tokens, so the active theme
 * decides the look (vendored third-party sheets under a widget's vendor/ folder are exempt): no hex, rgb()/rgba()/hsl() or named colour literals. Defaults live in
 * /widgets/tokens.css (the one file allowed literals); tints use color-mix() over a token.
 * This app adopts every widget module, so its classpath sees every widget stylesheet.
 */
class WidgetCssTokensTest {

    private static final Pattern COLOUR_LITERAL = Pattern.compile(
        "#[0-9a-fA-F]{3,8}\\b|\\b(?:rgba?|hsla?)\\s*\\("
        + "|:\\s*(?:white|black|red|green|blue|gray|grey|orange|yellow|purple|pink|silver)\\b");

    @Test
    void widgetStylesheetsUseOnlyThemeTokens() throws Exception {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:static/widgets/**/*.css");
        assertThat(files).isNotEmpty();
        List<String> violations = new ArrayList<>();
        for (Resource r : files) {
            String url = r.getURL().toString();
            if (url.endsWith("/static/widgets/tokens.css")) continue;
            if (url.contains("/static/widgets/") && url.contains("/vendor/")) continue;  // third-party sheets, shipped as published
            String css = new String(r.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .replaceAll("(?s)/\\*.*?\\*/", "");
            Matcher m = COLOUR_LITERAL.matcher(css);
            while (m.find()) {
                violations.add(url.substring(url.lastIndexOf("static/widgets/")) + ": " + m.group());
            }
        }
        assertThat(violations).isEmpty();
    }

    private static final Pattern TOKEN_DEF = Pattern.compile("(--theme-[a-z0-9-]+)\\s*:");
    private static final Pattern TOKEN_USE = Pattern.compile("var\\(\\s*(--theme-[a-z0-9-]+)");

    private static String css(Resource r) throws Exception {
        return new String(r.getInputStream().readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "");
    }

    /** A var(--theme-x) naming a token no theme and not tokens.css defines silently resolves to nothing. */
    @Test
    void everyThemeTokenUsedIsDefined() throws Exception {
        PathMatchingResourcePatternResolver rp = new PathMatchingResourcePatternResolver();
        java.util.Set<String> defined = new java.util.HashSet<>();
        // Themes live at the repo root (themes/<name>/theme.css); the classpath may or may not carry them.
        java.nio.file.Path dir = java.nio.file.Path.of("").toAbsolutePath();
        while (dir != null && !java.nio.file.Files.isDirectory(dir.resolve("themes"))) dir = dir.getParent();
        assertThat(dir).as("repo root with themes/").isNotNull();
        try (var s = java.nio.file.Files.walk(dir.resolve("themes"))) {
            for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) s.filter(f -> f.toString().endsWith(".css"))::iterator) {
                Matcher m = TOKEN_DEF.matcher(java.nio.file.Files.readString(p));
                while (m.find()) defined.add(m.group(1));
            }
        }
        for (Resource r : rp.getResources("classpath*:static/widgets/tokens.css")) {
            Matcher m = TOKEN_DEF.matcher(css(r));
            while (m.find()) defined.add(m.group(1));
        }
        assertThat(defined).contains("--theme-body-bg", "--theme-bg");
        List<String> undefined = new ArrayList<>();
        for (String pattern : new String[] {"classpath*:static/widgets/**/*.css", "classpath*:static/agent-views/**/*.css"}) {
            for (Resource r : rp.getResources(pattern)) {
                String url = r.getURL().toString();
                if (url.contains("/vendor/")) continue;
                Matcher m = TOKEN_USE.matcher(css(r));
                while (m.find()) {
                    if (!defined.contains(m.group(1))) undefined.add(url.substring(url.indexOf("static/")) + ": " + m.group(1));
                }
            }
        }
        assertThat(undefined).isEmpty();
    }
}
