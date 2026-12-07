package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.generation.AssetGenerationService;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A digital template with no print spec of its own is designed on its agent's declared default. */
@SuppressWarnings("unchecked")
class TemplateDefaultSpecTest {

    private static final Map<String, Object> A4 = Map.of("trim", Map.of("w", 210, "h", 297, "unit", "mm"));
    private static final Map<String, Object> POST = Map.of("trim", Map.of("w", 1080, "h", 1350, "unit", "px"));

    private static AssetKindCatalog catalog(String agent, Map<String, Map<String, Object>> kinds) throws Exception {
        Map<String, AssetKindCatalog.AssetKind> out = new LinkedHashMap<>();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("agent", agent);
        doc.put("kinds", kinds);
        AssetKindCatalog.parse(doc, new ObjectMapper(), out);
        return new AssetKindCatalog(out);
    }

    private static CoreAgent agent(String id, String... kinds) {
        CoreAgent a = mock(CoreAgent.class);
        when(a.agentId()).thenReturn(id);
        when(a.outputMode()).thenReturn(OutputMode.CREATE);
        when(a.producesAssetKinds()).thenReturn(List.of(kinds));
        return a;
    }

    private static AssetGenerationService service(AssetKindCatalog catalog, CoreAgent agent) {
        ObjectProvider<CoreAgent> agents = mock(ObjectProvider.class);
        when(agents.orderedStream()).thenAnswer(i -> Stream.of(agent));
        return new AssetGenerationService(null, null, agents, catalog, null, null, null, null, null, null,
            new ObjectMapper(), "");
    }

    private static PrintTemplate template(String name, String kind, String agent, String spec) {
        PrintTemplate t = new PrintTemplate();
        t.setId("t-" + name.hashCode());
        t.setName(name);
        t.setCategory("office");
        t.setAssetKind(kind);
        t.setProducedBy(agent);
        t.setPrintSpecJson(spec);
        return t;
    }

    private AssetGenerationService office() throws Exception {
        Map<String, Map<String, Object>> kinds = new LinkedHashMap<>();
        kinds.put("invoice-template", Map.of("layout", "document", "digital", true, "spec", A4));
        kinds.put("quote-template", Map.of("layout", "document", "digital", true, "spec", A4));
        kinds.put("email-signature", Map.of("layout", "card", "digital", true, "spec", A4));
        return service(catalog("office-templates", kinds),
            agent("office-templates", "invoice-template", "quote-template", "email-signature"));
    }

    @Test
    void aTemplateWithoutASpecTakesItsAgentsDefaultForItsKind() throws Exception {
        AssetGenerationService s = office();
        PrintTemplate t = template("Invoice template", "INVOICE_TEMPLATE", "office-templates", null);
        assertTrue(s.canDesign(t));
        PrintTemplate eff = s.withDefaults(t);
        assertTrue(eff.getPrintSpecJson().contains("297"));
        assertEquals("INVOICE_TEMPLATE", eff.getAssetKind());
        assertNull(t.getPrintSpecJson(), "the stored template is not changed");
    }

    @Test
    void aTemplateWithNeitherKindNorSpecIsFoundByItsName() throws Exception {
        AssetGenerationService s = office();
        PrintTemplate eff = s.withDefaults(template("Quote template", null, "office-templates", "  "));
        assertEquals("quote-template", eff.getAssetKind());
        assertNotNull(eff.getPrintSpecJson());
    }

    @Test
    void aTemplateWithNeitherTakesTheOnlyKindOfASingleKindAgent() throws Exception {
        AssetGenerationService s = service(
            catalog("solo", Map.of("poster-x", Map.<String, Object>of("layout", "poster", "spec", POST))),
            agent("solo", "poster-x"));
        PrintTemplate eff = s.withDefaults(template("Anything at all", null, "solo", null));
        assertEquals("poster-x", eff.getAssetKind());
    }

    @Test
    void anUnresolvedTemplateSaysWhichFieldIsMissing() throws Exception {
        AssetGenerationService s = office();
        PrintTemplate noKind = template("Mystery", null, "office-templates", null);
        assertFalse(s.canDesign(noKind));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> s.designForTemplate(noKind, "c1", null, null, null));
        assertTrue(e.getMessage().contains("no print spec and no kind"), e.getMessage());

        PrintTemplate badKind = template("Mystery", "BALLOON", "office-templates", null);
        e = assertThrows(IllegalArgumentException.class, () -> s.designForTemplate(badKind, "c1", null, null, null));
        assertTrue(e.getMessage().contains("kind BALLOON"), e.getMessage());

        PrintTemplate noAgent = template("Invoice template", "INVOICE", null, null);
        e = assertThrows(IllegalArgumentException.class, () -> s.designForTemplate(noAgent, "c1", null, null, null));
        assertTrue(e.getMessage().contains("producedBy"), e.getMessage());
    }

    @Test
    void aTemplateWithItsOwnSpecIsUntouched() throws Exception {
        AssetGenerationService s = office();
        PrintTemplate t = template("Invoice template", "INVOICE", "office-templates", "{\"x\":1}");
        assertSame(t, s.withDefaults(t));
    }

    @Test
    void theKitPiecesOfASocialSetAreFoundByNameWhenTheTemplateHasNoKind() throws Exception {
        Map<String, Map<String, Object>> kinds = new LinkedHashMap<>();
        kinds.put("post-template", Map.of("layout", "poster", "spec", POST, "kit", Map.of("SOCIAL_POSTS", 4)));
        kinds.put("story-template", Map.of("layout", "poster", "spec", POST, "kit", Map.of("SOCIAL_POSTS", 2)));
        kinds.put("profile-avatar", Map.of("layout", "mark", "spec", POST, "kit", Map.of("SOCIAL_KIT", 1)));
        AssetKindCatalog c = catalog("social-kit", kinds);
        var pieces = c.kitPieces("social-kit", null, "Social post templates (6)");
        assertEquals(6, pieces.stream().mapToInt(AssetKindCatalog.KitPiece::count).sum());
        assertEquals("SOCIAL_POSTS", c.catalogueKindFor("social-kit", "Social post templates (6)"));
    }
}
