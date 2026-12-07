package ai.genesisbrands.fulfilment.photos;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductPhoto;
import ai.genesisbrands.fulfilment.ProductPhotoRepository;
import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import ai.genesisbrands.fulfilment.library.LibraryFileRoutes;
import ai.genesisbrands.platform.OpenAiImageClient;
import ai.genesisbrands.service.BlobStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductPhotoServiceTest {

    private final ProductPhotoRepository repo = mock(ProductPhotoRepository.class);
    private final BlobStorageService blobs = mock(BlobStorageService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<OpenAiImageClient> images = mock(ObjectProvider.class);
    private final ObjectMapper json = new ObjectMapper();
    private final ProductPhotoService service = new ProductPhotoService(repo, blobs, images, json,
        mock(ai.genesisbrands.fulfilment.PrintTemplateRepository.class));

    @Test
    void aTemplatesOwnPhotosWinOverItsKinds() {
        PrintTemplate t = template("t1", "MUG", false);
        ProductPhoto own = photo("own", "MUG", "t1", true);
        ProductPhoto shared = photo("shared", "MUG", null, true);
        when(repo.findByTemplateIdAndActiveTrueOrderBySortOrderAscCreatedAtAsc("t1")).thenReturn(List.of(own));
        when(repo.findByAssetKindAndTemplateIdIsNullAndActiveTrueOrderBySortOrderAscCreatedAtAsc("MUG")).thenReturn(List.of(shared));
        assertThat(service.forTemplate(t)).extracting(ProductPhoto::getId).containsExactly("own");
    }

    @Test
    void withoutItsOwnATemplateUsesItsKindsReadyPhotosWithAnArea() {
        PrintTemplate t = template("t1", "MUG", false);
        ProductPhoto ready = photo("a", "MUG", null, true);
        ProductPhoto noArea = photo("b", "MUG", null, true);
        noArea.setPrintAreaJson(null);
        ProductPhoto generating = photo("c", "MUG", null, true);
        generating.setStatus(ProductPhoto.GENERATING);
        when(repo.findByTemplateIdAndActiveTrueOrderBySortOrderAscCreatedAtAsc("t1")).thenReturn(List.of());
        when(repo.findByAssetKindAndTemplateIdIsNullAndActiveTrueOrderBySortOrderAscCreatedAtAsc("MUG"))
            .thenReturn(List.of(ready, noArea, generating));
        assertThat(service.forTemplate(t)).extracting(ProductPhoto::getId).containsExactly("a");
        assertThat(service.belongsTo(ready, t)).isTrue();
        assertThat(service.belongsTo(noArea, t)).isFalse();
    }

    @Test
    void aClientSeesTheirSectorsPhotosFirstThenGeneralOnesAndNeverAnotherSectors() {
        PrintTemplate t = template("t1", "LABEL", false);
        ProductPhoto general = photo("flat", "LABEL", null, true);
        ProductPhoto coffee = photo("bag", "LABEL", null, true);
        coffee.setSectorTagsJson("[\"Coffee\"]");
        ProductPhoto bakery = photo("box", "LABEL", null, true);
        bakery.setSectorTagsJson("[\"bakery\"]");
        when(repo.findByTemplateIdAndActiveTrueOrderBySortOrderAscCreatedAtAsc("t1")).thenReturn(List.of());
        when(repo.findByAssetKindAndTemplateIdIsNullAndActiveTrueOrderBySortOrderAscCreatedAtAsc("LABEL"))
            .thenReturn(List.of(general, coffee, bakery));
        service.setClientSector((client, keys) -> {
            assertThat(keys).containsExactly("coffee", "bakery");
            return "roaster".equals(client) ? java.util.Optional.of("coffee") : java.util.Optional.empty();
        });
        assertThat(service.forTemplate(t, "roaster")).extracting(ProductPhoto::getId).containsExactly("bag", "flat");
        assertThat(service.forTemplate(t, "unknown")).extracting(ProductPhoto::getId).containsExactly("flat");
        assertThat(service.forTemplate(t)).extracting(ProductPhoto::getId).containsExactly("flat");
        // another sector's photo still belongs to the template
        assertThat(service.belongsTo(bakery, t)).isTrue();
    }

    @Test
    void onlySectorPhotosMeansAClientWithAnotherSectorStillSeesThem() {
        ProductPhoto coffee = photo("bag", "LABEL", null, true);
        coffee.setSectorTagsJson("[\"coffee\"]");
        assertThat(ProductPhotoService.sectorFirst(List.of(coffee), "bakery", json)).extracting(ProductPhoto::getId)
            .containsExactly("bag");
    }

    @Test
    void thePickedPhotoComesFirstAndTheChoicesAreTheNamedOnes() {
        PrintTemplate t = template("t1", "LABEL", false);
        ProductPhoto flat = photo("flat", "LABEL", null, true);
        flat.setShowsOn("Just the label");
        ProductPhoto jar = photo("jar", "LABEL", null, true);
        jar.setShowsOn("Jar");
        ProductPhoto studio = photo("studio", "LABEL", null, true);
        when(repo.findByTemplateIdAndActiveTrueOrderBySortOrderAscCreatedAtAsc("t1")).thenReturn(List.of());
        when(repo.findByAssetKindAndTemplateIdIsNullAndActiveTrueOrderBySortOrderAscCreatedAtAsc("LABEL"))
            .thenReturn(List.of(flat, jar, studio));
        assertThat(service.forTemplate(t, "c", "jar")).extracting(ProductPhoto::getId).containsExactly("jar", "flat", "studio");
        assertThat(service.forTemplate(t, "c", "gone")).extracting(ProductPhoto::getId).containsExactly("flat", "jar", "studio");
        assertThat(service.choices(t, "c")).extracting(ProductPhotoService.PhotoChoice::showsOn)
            .containsExactly("Just the label", "Jar");
    }

    @Test
    void adminSectorTagsAreShortLowerCaseKeys() {
        assertThat(ProductPhotoAdminController.cleanTags(java.util.Arrays.asList(" Coffee ", "pet care", "coffee", "", null)))
            .containsExactly("coffee", "pet-care");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ProductPhotoAdminController.cleanTags(List.of("café!")))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void digitalTemplatesHaveNoPhotos() {
        assertThat(service.forTemplate(template("t2", "SOCIAL_POSTS", true))).isEmpty();
    }

    @Test
    void theDesignIsCompositedOntoThePhotoAsJpeg() throws Exception {
        ProductPhoto p = photo("p", "MUG", null, true);
        p.setPrintAreaJson("{\"x\":20,\"y\":20,\"w\":60,\"h\":60}");
        when(blobs.download(anyString())).thenReturn(png(100, 100, Color.WHITE));
        byte[] out = service.composite(p, png(10, 10, Color.RED));
        assertThat(out[0] & 0xff).isEqualTo(0xFF); // JPEG SOI
        assertThat(out[1] & 0xff).isEqualTo(0xD8);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(out));
        Color mid = new Color(img.getRGB(50, 50));
        assertThat(mid.getRed()).isGreaterThan(200);
        assertThat(mid.getGreen()).isLessThan(60);
        assertThat(new Color(img.getRGB(5, 5)).getGreen()).isGreaterThan(240);
    }

    @Test
    void staleGenerationsFail() {
        ProductPhoto old = photo("old", "MUG", null, false);
        old.setStatus(ProductPhoto.GENERATING);
        old.setCreatedAt(Instant.now().minusSeconds(3600));
        ProductPhoto fresh = photo("fresh", "MUG", null, false);
        fresh.setStatus(ProductPhoto.GENERATING);
        fresh.setCreatedAt(Instant.now());
        when(repo.findByStatus(ProductPhoto.GENERATING)).thenReturn(List.of(old, fresh));
        service.failStaleGenerations();
        assertThat(old.getStatus()).isEqualTo(ProductPhoto.FAILED);
        assertThat(fresh.getStatus()).isEqualTo(ProductPhoto.GENERATING);
    }

    @Test
    void everyKnownKindHasThreeBlankSurfacePrompts() {
        for (PhotoPrompts.Scene s : PhotoPrompts.SCENES) {
            String prompt = PhotoPrompts.prompt("TSHIRT", s.key(), null);
            assertThat(prompt).contains("t-shirt").contains("completely blank").contains("no logo");
        }
        assertThat(PhotoPrompts.SCENES).hasSize(3);
        assertThat(PhotoPrompts.prompt("UNHEARD_OF", "studio", null)).contains("unheard of");
        Map<String, Object> a = PhotoPrompts.guessArea("MUG", 1536, 1024);
        assertThat(((Number) a.get("w")).doubleValue()).isPositive();
        assertThat(((Number) a.get("x")).doubleValue() + ((Number) a.get("w")).doubleValue()).isLessThanOrEqualTo(1536);
    }

    @Test
    void storageKeysStayInsideTheProductPhotoFolder() {
        assertThat(ProductPhotoService.storageKey("../MUG", "id", "jpg")).isEqualTo("fulfilment/product-photos/MUG/id.jpg");
    }

    @Test
    void printAreasMustStayInsideThePhoto() {
        ProductPhotoAdminController c = new ProductPhotoAdminController(repo, service, mock(PrintTemplateRepository.class),
            blobs, mock(CommerceAdminGuard.class));
        ProductPhoto p = photo("p", "MUG", null, false);
        p.setWidth(1000);
        p.setHeight(800);
        assertThat(c.validateArea(json.valueToTree(Map.of("x", 10, "y", 10, "w", 300, "h", 200)), p)).isEmpty();
        assertThat(c.validateArea(json.valueToTree(Map.of("x", 900, "y", 10, "w", 300, "h", 200)), p)).isNotEmpty();
        assertThat(c.validateArea(json.valueToTree(Map.of("x", 10, "y", 10, "w", 1, "h", 200)), p)).isNotEmpty();
        assertThat(c.validateArea(json.valueToTree(Map.of("corners",
            List.of(List.of(10, 10), List.of(200, 20), List.of(210, 300), List.of(5, 290)))), p)).isEmpty();
        assertThat(c.validateArea(json.valueToTree(Map.of("corners", List.of(List.of(10, 10)))), p)).isNotEmpty();
        var corners = List.of(List.of(100, 100), List.of(400, 100), List.of(400, 300), List.of(100, 300));
        assertThat(c.validateArea(json.valueToTree(Map.of("corners", corners,
            "bends", List.of(List.of(250, 60), List.of(400, 200), List.of(250, 330), List.of(100, 200)))), p)).isEmpty();
        assertThat(c.validateArea(json.valueToTree(Map.of("corners", corners,
            "bends", List.of(List.of(250, -400), List.of(400, 200), List.of(250, 330), List.of(100, 200)))), p))
            .contains("The print area must stay inside the photo.");
        assertThat(c.validateArea(json.valueToTree(Map.of("bends", corners)), p)).isNotEmpty();
        assertThat(c.validateArea(json.valueToTree(Map.of("corners", corners, "bends", List.of(List.of(1, 2)))), p)).isNotEmpty();
    }

    @Test
    void mockupAndPhotoRoutesLoadWithoutTheApiKey() {
        LibraryFileRoutes routes = new LibraryFileRoutes();
        assertThat(routes.exempts("/api/client/library/assets/a1/mockups/t1/p1")).isTrue();
        assertThat(routes.exempts("/api/client/templates/t1/photos/p1")).isTrue();
        assertThat(routes.exempts("/api/client/templates/t1/mockup")).isTrue();
        assertThat(routes.exempts("/api/client/library/assets/a1/mockups/t1")).isFalse();
        assertThat(routes.exempts("/api/client/templates/t1/photos")).isFalse();
    }

    private static PrintTemplate template(String id, String kind, boolean digital) {
        PrintTemplate t = new PrintTemplate();
        t.setId(id);
        t.setAssetKind(kind);
        t.setDigitalOnly(digital);
        t.setActive(true);
        return t;
    }

    private static ProductPhoto photo(String id, String kind, String templateId, boolean active) {
        ProductPhoto p = new ProductPhoto();
        p.setId(id);
        p.setAssetKind(kind);
        p.setTemplateId(templateId);
        p.setActive(active);
        p.setStatus(ProductPhoto.READY);
        p.setImageKey("fulfilment/product-photos/" + kind + "/" + id + ".jpg");
        p.setPrintAreaJson("{\"x\":10,\"y\":10,\"w\":100,\"h\":100}");
        p.setUpdatedAt(Instant.ofEpochMilli(1000));
        return p;
    }

    private static byte[] png(int w, int h, Color c) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
