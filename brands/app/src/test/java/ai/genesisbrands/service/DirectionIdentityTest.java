package ai.genesisbrands.service;

import ai.genesisbrands.agent.copy.CopyOutput;
import ai.genesisbrands.agent.visualidentity.VisualIdentityOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DirectionIdentityTest {

    private static VisualIdentityOutput visual(List<VisualIdentityOutput.ColorSwatch> palette,
                                               VisualIdentityOutput.Typography type) {
        return new VisualIdentityOutput("e", palette, type, null, null, null, null, null, 1);
    }

    private static CopyOutput copy(CopyOutput.ToneGuide tone) {
        return new CopyOutput("e", "Made slowly.", "Fewer, better things.", "  ", "We make pots.", tone, null,
            List.of(new CopyOutput.BrandValue("Patience", "Time the work needs.", null),
                new CopyOutput.BrandValue(" ", "dropped", null)),
            List.of(new CopyOutput.VocabularyEntry("Kept", "In use for years.")), null, 1);
    }

    private static DirectionOutput dir(VisualIdentityOutput v, CopyOutput c) {
        return new DirectionOutput("EVOLVED", null, c, v, null, null, null, null, null);
    }

    @Test
    void coloursKeepValidHexWithPrintValues() {
        var swatches = List.of(
            new VisualIdentityOutput.ColorSwatch("Harbour", "#2f5d50", "primary", "Headlines.",
                new ColorSpecificationService.CmykValues(72, 30, 55, 35), "7477 C",
                new ColorSpecificationService.RgbValues(47, 93, 80)),
            new VisualIdentityOutput.ColorSwatch("Broken", "green", "accent", null));
        var out = DirectionIdentity.colours(visual(swatches, null));
        assertEquals(1, out.size());
        var c = out.get(0);
        assertEquals("#2F5D50", c.hex());
        assertEquals("Primary", c.role());
        assertEquals("47 93 80", c.rgb());
        assertEquals("72 30 55 35", c.cmyk());
        assertEquals("7477 C", c.pantone());
        assertEquals("Headlines.", c.usage());
    }

    @Test
    void voicePairsPrinciplesWithTheirExamples() {
        var tone = new CopyOutput.ToneGuide(
            List.of("Warm, not chummy", "Plain"),
            List.of(new CopyOutput.ToneExample("plain", "Fired twice.", "Artisanal excellence."),
                new CopyOutput.ToneExample("Warm, not chummy — always", "Glad you found us.", "Hey bestie"),
                new CopyOutput.ToneExample("Direct", "Three weeks.", null)));
        var v = DirectionIdentity.voice(copy(tone));
        assertEquals(List.of(
            new ClientWorkItem.Principle("Warm, not chummy", "Glad you found us.", "Hey bestie"),
            new ClientWorkItem.Principle("Plain", "Fired twice.", "Artisanal excellence."),
            new ClientWorkItem.Principle("Direct", "Three weeks.", null)), v.principles());
        assertNull(v.story(), "blank text is dropped");
        assertEquals(List.of(new ClientWorkItem.NamedText("Patience", "Time the work needs.")), v.values());
        assertEquals("Kept", v.words().get(0).name());
        assertEquals("We make pots.", v.elevatorPitch());
    }

    @Test
    void nothingToShowIsNull() {
        assertNull(DirectionIdentity.of(null));
        assertNull(DirectionIdentity.of(dir(null, null)));
        assertNull(DirectionIdentity.of(dir(visual(List.of(), new VisualIdentityOutput.Typography(" ", null, "x")), null)));
    }

    @Test
    void typographyCarriesBothFaces() {
        var id = DirectionIdentity.of(dir(
            visual(null, new VisualIdentityOutput.Typography("Fraunces", "Work Sans", "Warm over plain.")), null));
        assertEquals(new ClientWorkItem.Typography("Fraunces", "Work Sans", "Warm over plain."), id.typography());
        assertEquals(List.of(), id.colours());
    }
}
