package ai.genesisbrands.agent.logo;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogoExportServiceTest {

    @Test
    void thePackageCarriesEveryFamilyFileAndExplainsThem() throws Exception {
        var blobs = new LogoFamilyRendererTest.MemoryBlobs();
        blobs.upload("l.png", LogoFamilyRendererTest.symbol());
        blobs.upload("s.png", LogoFamilyRendererTest.symbol());
        var renderer = new LogoFamilyRenderer(blobs,
            new StaticListableBeanFactory(Map.of("r", new LogoFamilyRendererTest.FakeRasterizer()))
                .getBeanProvider(ai.genesisbrands.fulfilment.render.HtmlPageRasterizer.class));
        var service = new LogoExportService(blobs, new LogoVariantService(), renderer);
        LogoOutput logo = new LogoOutput("e", LogoOutput.Method.IDEOGRAM, null, null, null,
            "/api/assets/l.png", null, null, 1, "/api/assets/s.png", null, null, null);

        var pkg = service.export("e", "EVOLVED", logo, "#2F5D50",
            new LogoFamilyRenderer.Input("Harbour", "Fraunces", "#2F5D50", "#C8553D", LogoFamily.HORIZONTAL), "g1");

        assertNotNull(pkg.family());
        List<String> names = new ArrayList<>();
        String readme = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(blobs.files.get(pkg.zipBlobPath())))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                names.add(e.getName());
                if (e.getName().equals("README.txt")) readme = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        assertTrue(names.contains("evolved-logo-primary.png"));
        assertTrue(names.contains("logo-family/evolved-horizontal-full-colour.png"));
        assertTrue(names.contains("logo-family/evolved-stacked-one-colour.png"));
        assertTrue(names.contains("logo-family/evolved-wordmark-reversed.png"));
        assertTrue(names.contains("logo-family/evolved-icon-512.png"));
        assertTrue(names.contains("logo-family/evolved-icon-32.png"));
        assertEquals(2 + 5 * 3 + 2 + 1, names.size(), "two originals, every family file and the README");
        assertTrue(readme.contains(LogoFamilyText.CLEAR_SPACE));
    }
}
