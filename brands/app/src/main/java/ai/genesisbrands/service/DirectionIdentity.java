package ai.genesisbrands.service;

import ai.genesisbrands.agent.copy.CopyOutput;
import ai.genesisbrands.agent.logo.LogoFamily;
import ai.genesisbrands.agent.logo.LogoFamilyText;
import ai.genesisbrands.agent.visualidentity.VisualIdentityOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Translates one direction's Visual Identity and Copy output into the core brand kit
 * {@link ClientWorkItem.Identity}: colours with their print values, the typefaces, the voice and
 * every version of the logo.
 * Pure, so it is unit-testable; blank fields become null so the widget never shows empty rows.
 */
final class DirectionIdentity {

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    private DirectionIdentity() {}

    /** Without the logo family (an older version of a direction shows its files, not its family). */
    static ClientWorkItem.Identity of(DirectionOutput dir) {
        return of(dir, false, null);
    }

    /**
     * @param withLogo        include every version of the logo
     * @param logoDownloadUrl the logo package (every version in one ZIP), or null
     */
    static ClientWorkItem.Identity of(DirectionOutput dir, boolean withLogo, String logoDownloadUrl) {
        if (dir == null) return null;
        ClientWorkItem.Identity id = new ClientWorkItem.Identity(
            colours(dir.visualIdentity()), typography(dir.visualIdentity()), voice(dir.copy()),
            withLogo ? logo(dir.logoFamily(), logoDownloadUrl) : null);
        return id.isEmpty() ? null : id;
    }

    static ClientWorkItem.LogoFamily logo(LogoFamily family, String downloadUrl) {
        if (family == null || family.versions().isEmpty()) return null;
        List<ClientWorkItem.LogoVersion> versions = family.versions().stream()
            .filter(v -> v != null && v.key() != null && v.files() != null && !v.files().isEmpty())
            .map(v -> new ClientWorkItem.LogoVersion(v.key(), LogoFamilyText.label(v.key()),
                LogoFamilyText.note(v.key()), ways(v)))
            .filter(v -> !v.ways().isEmpty())
            .toList();
        if (versions.isEmpty()) return null;
        return new ClientWorkItem.LogoFamily(family.primary(), versions, downloadUrl,
            LogoFamilyText.CLEAR_SPACE, LogoFamilyText.MINIMUM_SIZE);
    }

    private static List<ClientWorkItem.LogoWay> ways(LogoFamily.Version v) {
        List<ClientWorkItem.LogoWay> out = new java.util.ArrayList<>();
        for (String key : WAY_ORDER) {
            String url = v.files().get(key);
            if (url == null || url.isBlank()) continue;
            out.add(new ClientWorkItem.LogoWay(key, wayLabel(v.key(), key), url, LogoFamily.REVERSED.equals(key)));
        }
        return out;
    }

    private static final List<String> WAY_ORDER =
        List.of(LogoFamily.FULL, LogoFamily.ONE_COLOUR, LogoFamily.REVERSED, LogoFamily.FAVICON);

    static String wayLabel(String version, String way) {
        if (LogoFamily.ICON.equals(version)) return LogoFamily.FAVICON.equals(way) ? "32 px" : "512 px";
        return switch (way) {
            case LogoFamily.ONE_COLOUR -> "One colour";
            case LogoFamily.REVERSED -> "Reversed (white)";
            default -> "Full colour";
        };
    }

    static List<ClientWorkItem.Colour> colours(VisualIdentityOutput visual) {
        if (visual == null || visual.colorPalette() == null) return List.of();
        return visual.colorPalette().stream()
            .filter(s -> s != null && s.hex() != null && HEX.matcher(s.hex().trim()).matches())
            .map(s -> new ClientWorkItem.Colour(
                clean(s.name()),
                s.hex().trim().toUpperCase(),
                role(s.role()),
                clean(s.rationale()),
                s.rgb() == null ? null : s.rgb().red() + " " + s.rgb().green() + " " + s.rgb().blue(),
                s.cmyk() == null ? null
                    : s.cmyk().cyan() + " " + s.cmyk().magenta() + " " + s.cmyk().yellow() + " " + s.cmyk().black(),
                clean(s.pantone())))
            .toList();
    }

    static ClientWorkItem.Typography typography(VisualIdentityOutput visual) {
        if (visual == null || visual.typography() == null) return null;
        var t = visual.typography();
        var out = new ClientWorkItem.Typography(clean(t.headlineFont()), clean(t.bodyFont()), clean(t.pairingRationale()));
        return out.isEmpty() ? null : out;
    }

    static ClientWorkItem.Voice voice(CopyOutput copy) {
        if (copy == null) return null;
        List<ClientWorkItem.Principle> principles = new java.util.ArrayList<>();
        var tone = copy.toneGuide();
        if (tone != null) {
            List<CopyOutput.ToneExample> examples = tone.examples() == null ? List.of() : tone.examples();
            List<String> named = tone.principles() == null ? List.of() : tone.principles();
            // Each principle with its example when one names it; examples with no listed principle follow.
            java.util.Set<CopyOutput.ToneExample> used = new java.util.HashSet<>();
            for (String p : named) {
                String name = clean(p);
                if (name == null) continue;
                CopyOutput.ToneExample ex = examples.stream()
                    .filter(e -> e != null && e.principle() != null && same(e.principle(), name))
                    .findFirst().orElse(null);
                if (ex != null) used.add(ex);
                principles.add(new ClientWorkItem.Principle(name,
                    ex == null ? null : clean(ex.doThis()), ex == null ? null : clean(ex.notThis())));
            }
            for (CopyOutput.ToneExample ex : examples) {
                if (ex == null || used.contains(ex) || clean(ex.principle()) == null) continue;
                principles.add(new ClientWorkItem.Principle(clean(ex.principle()), clean(ex.doThis()), clean(ex.notThis())));
            }
        }
        List<ClientWorkItem.NamedText> values = copy.values() == null ? List.of() : copy.values().stream()
            .filter(Objects::nonNull)
            .filter(v -> clean(v.name()) != null)
            .map(v -> new ClientWorkItem.NamedText(clean(v.name()), clean(v.description())))
            .toList();
        List<ClientWorkItem.NamedText> words = copy.vocabulary() == null ? List.of() : copy.vocabulary().stream()
            .filter(Objects::nonNull)
            .filter(v -> clean(v.word()) != null)
            .map(v -> new ClientWorkItem.NamedText(clean(v.word()), clean(v.meaning())))
            .toList();
        var out = new ClientWorkItem.Voice(clean(copy.tagline()), clean(copy.elevatorPitch()),
            clean(copy.missionStatement()), clean(copy.brandStory()), principles, values, words);
        return out.isEmpty() ? null : out;
    }

    /** "primary" → "Primary"; the agent writes roles in lower case. */
    static String role(String role) {
        String r = clean(role);
        if (r == null) return null;
        return Character.toUpperCase(r.charAt(0)) + r.substring(1);
    }

    private static boolean same(String a, String b) {
        String x = a.trim().toLowerCase();
        String y = b.trim().toLowerCase();
        return x.equals(y) || x.startsWith(y) || y.startsWith(x);
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
