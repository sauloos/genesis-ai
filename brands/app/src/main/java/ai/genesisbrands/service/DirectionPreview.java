package ai.genesisbrands.service;

import ai.genesisbrands.agent.copy.CopyOutput;
import ai.genesisbrands.agent.logo.LogoFamily;
import ai.genesisbrands.agent.logo.LogoFamilyText;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Builds the client-safe "look inside" block of one direction from its Copy, Visual Identity and
 * Logo output. It is deliberately a separate, small reader: it never touches the internal
 * playbook or the brand book content, and a direction the client does not own carries no file
 * URL (the logo versions are named, not linked). Pure, so it is unit-testable.
 */
final class DirectionPreview {

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final int MAX_LINES = 4;

    private DirectionPreview() {}

    static ClientWorkItem.Preview of(String engagementId, DirectionOutput dir, boolean owned) {
        if (dir == null) return null;
        return new ClientWorkItem.Preview(
            purpose(dir),
            logos(dir.logoFamily(), owned),
            colourRoles(dir),
            say(dir.copy(), true),
            say(dir.copy(), false),
            List.of(
                new ClientWorkItem.Application("card", "Business card", null),
                new ClientWorkItem.Application("banner", "Social banner", null),
                new ClientWorkItem.Application("signature", "Email signature", null)));
    }

    /** The mission from the Copy agent; the brief's own summary only when there is no mission. */
    private static String purpose(DirectionOutput dir) {
        String mission = dir.copy() == null ? null : clean(dir.copy().missionStatement());
        if (mission != null) return mission;
        var purpose = dir.brief() == null ? null : dir.brief().purpose();
        return purpose == null ? null : clean(purpose.summary());
    }

    private static List<ClientWorkItem.PreviewLogo> logos(LogoFamily family, boolean owned) {
        if (family == null) return List.of();
        List<ClientWorkItem.PreviewLogo> out = new ArrayList<>();
        for (LogoFamily.Version v : family.versions()) {
            if (v == null || v.key() == null) continue;
            String full = owned && v.files() != null ? v.files().get(LogoFamily.FULL) : null;
            String rev = owned && v.files() != null ? v.files().get(LogoFamily.REVERSED) : null;
            out.add(new ClientWorkItem.PreviewLogo(v.key(), LogoFamilyText.label(v.key()), LogoFamilyText.note(v.key()),
                clean(full), clean(rev)));
        }
        return out;
    }

    private static List<ClientWorkItem.ColourRole> colourRoles(DirectionOutput dir) {
        var visual = dir.visualIdentity();
        if (visual == null || visual.colorPalette() == null) return List.of();
        return visual.colorPalette().stream()
            .filter(s -> s != null && s.hex() != null && HEX.matcher(s.hex().trim()).matches())
            .limit(6)
            .map(s -> new ClientWorkItem.ColourRole(clean(s.name()), s.hex().trim().toUpperCase(),
                DirectionIdentity.role(s.role())))
            .toList();
    }

    private static List<String> say(CopyOutput copy, boolean yes) {
        if (copy == null || copy.toneGuide() == null || copy.toneGuide().examples() == null) return List.of();
        return copy.toneGuide().examples().stream()
            .filter(e -> e != null)
            .map(e -> clean(yes ? e.doThis() : e.notThis()))
            .filter(java.util.Objects::nonNull)
            .limit(MAX_LINES)
            .toList();
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
