package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.agent.config.AgentProperties;
import ai.genesisbrands.agent.stationery.StationeryCoreAgent;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.render.AssetKindCatalog;
import ai.genesisbrands.fulfilment.render.BrandTokenResolver;
import ai.genesisbrands.fulfilment.render.DefaultLayoutRenderer;
import ai.genesisbrands.fulfilment.render.HtmlPageRasterizer;
import ai.genesisbrands.fulfilment.render.PlaywrightPageRasterizer;
import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.service.GenericSingleShotAgentService;
import ai.genesisbrands.service.Layer1Service;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * One asset agent (stationery) end to end with a stubbed model: its asset-kinds.yml, the brief,
 * one evaluator round that asks for a revision, the layout, and a real Chromium render to a
 * print PDF (trim/bleed boxes) and a PNG preview. Skipped when Chromium cannot launch.
 */
class AssetGenerationEndToEndTest {

    private static PlaywrightPageRasterizer rasterizer;

    @BeforeAll
    static void browser() {
        try {
            rasterizer = new PlaywrightPageRasterizer();
            rasterizer.png("<html><body>ok</body></html>", 10, 10, 1, null, false);
        } catch (Throwable e) {
            Assumptions.abort("Chromium is not available: " + e.getMessage());
        }
    }

    @AfterAll
    static void close() {
        if (rasterizer != null) rasterizer.close();
    }

    @Test
    @SuppressWarnings("unchecked")
    void stationeryBusinessCardRendersAPrintPdfAndAPreview() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GenericSingleShotAgentService model = mock(GenericSingleShotAgentService.class);
        when(model.generate(eq("stationery"), any(), any())).thenReturn("""
            {"variant": "split", "headline": "Maya Chen", "subhead": "Founder",
             "contact": {"email": "maya@harbourpine.com", "phone": "+1 555 0100", "web": "harbourpine.com"},
             "background": "paper", "accent": "primary", "motif": "corner", "showLogo": true,
             "rationale": "Name leads; contact is quiet.",}
            """);
        when(model.generate(eq("stationery-evaluator"), any(), any(), any()))
            .thenReturn("{\"verdict\":\"REVISE\",\"summary\":\"Tighten\",\"issues\":[\"Drop the motif\"]}")
            .thenReturn("{\"verdict\":\"ACCEPT\",\"summary\":\"Ready\",\"issues\":[]}");

        AgentProperties props = mock(AgentProperties.class);
        AgentProperties.AgentConfig cfg = new AgentProperties.AgentConfig();
        cfg.setMaxIterations(2);
        when(props.get("stationery")).thenReturn(cfg);
        when(props.has("stationery-evaluator")).thenReturn(true);

        ObjectProvider<CoreAgent> agents = mock(ObjectProvider.class);
        when(agents.orderedStream()).thenAnswer(i -> Stream.of(new StationeryCoreAgent()));
        ObjectProvider<HtmlPageRasterizer> raster = mock(ObjectProvider.class);
        when(raster.getIfAvailable()).thenReturn(rasterizer);
        ObjectProvider<Layer1Service> layer1 = mock(ObjectProvider.class);
        PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
        when(templates.findByAssetKindAndActiveTrue("business-card")).thenReturn(List.of());

        AssetKindCatalog catalog = new AssetKindCatalog(mapper);
        assertThat(catalog.forAgent("stationery")).extracting(AssetKindCatalog.AssetKind::id)
            .containsExactlyInAnyOrderElementsOf(new StationeryCoreAgent().producesAssetKinds());

        AssetGenerationService service = new AssetGenerationService(model, props, agents, catalog, templates,
            new DefaultLayoutRenderer(raster, catalog, mapper, false), mock(BrandTokenResolver.class),
            mock(ClientAssetStore.class), mock(ClientAssetRepository.class), layer1, mapper, "");

        AssetGenerationService.AssetResult r = service.generate(new AssetGenerationService.AssetRequest(
            "stationery", "business-card", null, null, "Business card for Maya Chen", null, null, false, false));

        verify(model, times(2)).generate(eq("stationery"), any(), any());
        // the revised proof gets one final look; it passed, so nothing is flagged
        assertThat(r.reviews()).extracting(AssetGenerationService.Review::verdict).containsExactly("REVISE", "ACCEPT");
        assertThat(r.warnings()).noneMatch(w -> w.startsWith("Still flagged"));
        assertThat(r.html()).contains("Maya Chen");
        assertThat(r.assetId()).isNull();

        assertThat(r.pdf()).isNotEmpty();
        try (PDDocument pdf = PDDocument.load(r.pdf())) {
            // a business card prints two sides: the front the agent designed, the back as the brand side
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            PDPage back = pdf.getPage(1);
            assertThat(back.getTrimBox().getWidth()).isCloseTo(252f, org.assertj.core.data.Offset.offset(0.5f));
            PDPage page = pdf.getPage(0);
            // 3.5 x 2 in trim = 252 x 144 pt
            assertThat(page.getTrimBox().getWidth()).isCloseTo(252f, org.assertj.core.data.Offset.offset(0.5f));
            assertThat(page.getTrimBox().getHeight()).isCloseTo(144f, org.assertj.core.data.Offset.offset(0.5f));
            assertThat(page.getBleedBox().getWidth()).isCloseTo(270f, org.assertj.core.data.Offset.offset(0.5f));
            assertThat(pdf.getDocumentInformation().getCustomMetadataValue("ColourIntent")).contains("CMYK");
        }

        assertThat(r.previewPng()).isNotEmpty();
        BufferedImage preview = ImageIO.read(new ByteArrayInputStream(r.previewPng()));
        // the picture is the trim alone (no crop marks or slug), 3.5 in at the 4x preview cap
        assertThat(preview.getWidth()).isEqualTo(1344);
        assertThat(preview.getHeight()).isEqualTo(768);
        assertThat(r.printPng()).isNull(); // a business card prints from the PDF, not a raster
    }
}
