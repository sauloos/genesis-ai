package ai.genesisbrands.service;

import ai.genesisbrands.agent.logo.LogoFamily;
import ai.genesisbrands.agent.logo.LogoFamilyRenderer;
import ai.genesisbrands.agent.logo.LogoOutput;
import ai.genesisbrands.agent.visualidentity.VisualIdentityOutput;
import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.fulfilment.render.Colours;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;

import java.util.List;
import java.util.regex.Pattern;

/**
 * What a direction gives the logo family: its brand name, headline font, the one ink and the icon
 * ground. Shared by the first pipeline run and every regeneration, so both draw the family alike.
 */
final class LogoFamilyInputs {

    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final String FALLBACK_INK = "#141414";

    private LogoFamilyInputs() {}

    /** The colour every pixel takes in the one-colour way; it must read on white. */
    static final double INK_CONTRAST = 3.0;

    /**
     * @param primary the version to make primary; see {@link #primaryFor}
     */
    static LogoFamilyRenderer.Input of(DirectionOutput dir, String primary) {
        return of(dir, dir.logo(), primary);
    }

    /**
     * The family's inputs for {@code logo}, which may be newer than {@code dir.logo()}. The name is
     * the one the logo concept set, else the brief's name, never with its legal form; a wordmark
     * logo is its own primary, because nothing else is composed beside it.
     */
    static LogoFamilyRenderer.Input of(DirectionOutput dir, LogoOutput logo, String primary) {
        String briefName = dir.brief() != null && dir.brief().brand() != null ? dir.brief().brand().name() : null;
        String set = logo != null && logo.nameVersion() != null && !logo.nameVersion().isBlank() ? logo.nameVersion() : briefName;
        String name = BrandTokens.displayName(set);
        boolean wordmark = logo != null && logo.isWordmark();
        VisualIdentityOutput visual = dir.visualIdentity();
        String font = BrandTokens.fontFamily(visual != null && visual.typography() != null ? visual.typography().headlineFont() : null);
        List<String> palette = visual == null || visual.colorPalette() == null ? List.of()
            : visual.colorPalette().stream().map(VisualIdentityOutput.ColorSwatch::hex)
                .filter(h -> h != null && HEX.matcher(h).matches()).toList();
        String ink = ink(palette);
        String first = palette.isEmpty() ? null : palette.get(0);
        String icon = first != null && Colours.contrast(first, "#ffffff") >= INK_CONTRAST ? first : ink;
        // Under the logo, without the words the name already says ("Roasters" under "One Way Coffee").
        String descriptor = dir.copy() != null && dir.copy().names() != null
            ? ai.genesisbrands.agent.core.BrandNames.descriptorBeside(name, dir.copy().names().descriptor()) : null;
        return new LogoFamilyRenderer.Input(name, font, ink, icon, wordmark ? LogoFamily.LOCKUP : primary, wordmark,
            descriptor);
    }

    /** The first palette colour that reads on white, else the darkest, else near-black. */
    static String ink(List<String> palette) {
        for (String h : palette) {
            if (Colours.contrast(h, "#ffffff") >= INK_CONTRAST) return h;
        }
        String darkest = null;
        for (String h : palette) {
            if (darkest == null || Colours.luminance(h) < Colours.luminance(darkest)) darkest = h;
        }
        return darkest != null && Colours.contrast(darkest, "#ffffff") >= INK_CONTRAST ? darkest : FALLBACK_INK;
    }

    /**
     * Which version is "the" logo. A regeneration keeps what the direction had; a direction that
     * never had a family keeps its approved image ({@link LogoFamily#LOCKUP}). A brand-new
     * direction leads with the composed horizontal logo.
     */
    static String primaryFor(DirectionOutput previous, boolean newDirection) {
        if (previous != null && previous.logoFamily() != null && previous.logoFamily().primary() != null) {
            return previous.logoFamily().primary();
        }
        return newDirection ? LogoFamily.HORIZONTAL : LogoFamily.LOCKUP;
    }
}
