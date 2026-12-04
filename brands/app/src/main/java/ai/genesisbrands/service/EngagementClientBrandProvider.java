package ai.genesisbrands.service;

import ai.genesisbrands.agent.logo.LogoFamily;
import ai.genesisbrands.agent.logo.LogoFamilyText;
import ai.genesisbrands.agent.logo.LogoOutput;
import ai.genesisbrands.agent.visualidentity.VisualIdentityOutput;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Genesis Brands' {@link ClientBrandProvider}: the brand of the client's chosen direction in their
 * latest finished Engagement (palette, fonts, logo, name, tagline). Read from the database on every
 * call, never from anything the caller supplies.
 */
@Component
@RequiredArgsConstructor
public class EngagementClientBrandProvider implements ClientBrandProvider {

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final List<String> ROLES = List.of("primary", "secondary", "accent", "neutral");

    private final ClientBrands brands;
    private final ObjectMapper objectMapper;

    @Override
    public Optional<ClientBrand> brandFor(String clientUserId) {
        for (Engagement e : brands.activeEngagements(clientUserId)) {
            if (e.getStatus() != Engagement.Status.DONE) continue;
            Optional<ClientBrand> brand = brandOf(e);
            if (brand.isPresent()) return brand;
        }
        return Optional.empty();
    }

    Optional<ClientBrand> brandOf(Engagement e) {
        EngagementResults results = parse(e.getResultsJson());
        if (results == null || results.directions() == null) return Optional.empty();
        List<DirectionOutput> dirs = results.directions();
        DirectionOutput dir = dirs.stream()
            .filter(d -> d.direction().equalsIgnoreCase(e.getChosenDirection())).findFirst()
            .orElse(dirs.size() == 1 ? dirs.get(0) : null);
        if (dir == null) return Optional.empty();
        return Optional.of(brandOf(e, dir));
    }

    /** The brand one direction of an engagement would give, whether or not it is the chosen one. */
    public ClientBrand brandOf(Engagement e, DirectionOutput dir) {
        VisualIdentityOutput visual = dir.visualIdentity();
        List<ClientBrand.Swatch> palette = swatches(visual);
        String heading = visual == null || visual.typography() == null ? null : visual.typography().headlineFont();
        String body = visual == null || visual.typography() == null ? null : visual.typography().bodyFont();
        LogoOutput logo = dir.logo();
        String svg = logo != null && logo.method() == LogoOutput.Method.SVG_CONCEPT ? logo.svgMarkup() : null;
        String url = logo == null ? null : logo.imageUrl();
        String name = dir.brief() == null || dir.brief().brand() == null ? null : dir.brief().brand().name();
        String tagline = dir.copy() == null ? null : dir.copy().tagline();
        String version = e.getId() + ":" + dir.direction() + ":"
            + (e.getUpdatedAt() == null ? 0 : e.getUpdatedAt().toEpochMilli());
        List<ClientBrand.LogoVersion> logos = new ArrayList<>();
        if (dir.logoFamily() != null) {
            String primary = dir.logoFamily().primary();
            for (var v : dir.logoFamily().versions()) {
                if (v != null && v.key() != null && v.files() != null && !v.files().isEmpty()) {
                    logos.add(new ClientBrand.LogoVersion(v.key(), v.files(), v.key().equals(primary),
                        describe(v.key(), logo)));
                }
            }
        }
        return new ClientBrand(name, tagline, palette, heading, body, svg, url, version, logos);
    }

    /** What a logo version shows, in words a designer can place without seeing it. */
    static String describe(String key, LogoOutput logo) {
        boolean wordmark = logo != null && logo.isWordmark();
        String symbol = logo == null || logo.symbolDescription() == null || logo.symbolDescription().isBlank()
            ? null : logo.symbolDescription().strip();
        return switch (key) {
            case LogoFamily.LOCKUP -> wordmark
                ? "the logo as drawn: the name set as a wordmark, any device inside the letters, no separate symbol"
                : LogoOutput.SYMBOL.equals(logo == null ? null : logo.form())
                    ? "the logo as drawn: a symbol with no name"
                    : "the logo as drawn: symbol and name together" + (symbol == null ? "" : " (symbol: " + symbol + ")");
            case LogoFamily.SYMBOL -> "the symbol alone, no name" + (symbol == null ? "" : ": " + symbol);
            case LogoFamily.ICON -> wordmark
                ? "a square app icon of the wordmark's device on the brand colour; not the logo itself"
                : "a square app icon: the symbol on the brand colour";
            default -> LogoFamilyText.label(key) + ": " + LogoFamilyText.note(key);
        };
    }

    private static List<ClientBrand.Swatch> swatches(VisualIdentityOutput visual) {
        if (visual == null || visual.colorPalette() == null) return List.of();
        List<ClientBrand.Swatch> out = new ArrayList<>();
        for (VisualIdentityOutput.ColorSwatch c : visual.colorPalette()) {
            if (c == null || c.hex() == null || !HEX.matcher(c.hex()).matches()) continue;
            out.add(new ClientBrand.Swatch(c.hex().toLowerCase(Locale.ROOT), roleOf(c.role())));
        }
        // No recognisable roles at all: lead with position, so the theme still gets a primary.
        if (!out.isEmpty() && out.stream().allMatch(s -> s.role() == null)) {
            List<ClientBrand.Swatch> positional = new ArrayList<>();
            for (int i = 0; i < out.size(); i++) {
                positional.add(new ClientBrand.Swatch(out.get(i).hex(), i < 3 ? ROLES.get(i) : null));
            }
            return positional;
        }
        return out;
    }

    private static String roleOf(String role) {
        if (role == null) return null;
        String r = role.toLowerCase(Locale.ROOT);
        return ROLES.stream().filter(r::contains).findFirst().orElse(null);
    }

    private EngagementResults parse(String json) {
        if (json == null) return null;
        try {
            return objectMapper.readValue(json, EngagementResults.class);
        } catch (Exception ex) {
            return null;
        }
    }
}
