package ai.genesisbrands.widget;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrandProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BrandSnapshotControllerTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ClientBrandProvider> provider = mock(ObjectProvider.class);
    private final ClientBrandProvider brands = mock(ClientBrandProvider.class);
    private final ClientAuthHelper auth = mock(ClientAuthHelper.class);
    private final BlobStorageService blobs = mock(BlobStorageService.class);
    private final HttpServletRequest req = mock(HttpServletRequest.class);
    private BrandSnapshotController controller;

    @BeforeEach
    void setUp() {
        controller = new BrandSnapshotController(provider, auth, blobs);
        ClientUser u = new ClientUser();
        u.setId("u1");
        when(auth.resolve(req)).thenReturn(Optional.of(u));
        when(provider.getIfAvailable()).thenReturn(brands);
    }

    private ClientBrand brand(String svg, String url) {
        return new ClientBrand("One Way", "Here to stay",
            List.of(new ClientBrand.Swatch("#112233", "primary"), new ClientBrand.Swatch("#aabbcc", null)),
            "Fraunces", "Inter", svg, url, "v1");
    }

    @Test
    void signedOutIsRefused() {
        when(auth.resolve(req)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.snapshot(req)).isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void noBrandIsAnEmptyObject() {
        when(brands.brandFor("u1")).thenReturn(Optional.empty());
        assertThat(controller.snapshot(req)).isEmpty();
    }

    @Test
    void noProviderIsAnEmptyObject() {
        when(provider.getIfAvailable()).thenReturn(null);
        assertThat(controller.snapshot(req)).isEmpty();
    }

    @Test
    void snapshotCarriesTheBrandReadForTheSessionsClient() {
        when(brands.brandFor("u1")).thenReturn(Optional.of(brand("<svg/>", null)));
        Map<String, Object> s = controller.snapshot(req);
        assertThat(s).containsEntry("name", "One Way").containsEntry("tagline", "Here to stay")
            .containsEntry("headingFont", "Fraunces").containsEntry("bodyFont", "Inter");
        assertThat(s.get("logoUrl")).isEqualTo("/api/client/brand-snapshot/logo?v=v1");
        @SuppressWarnings("unchecked")
        List<Map<String, String>> palette = (List<Map<String, String>>) s.get("palette");
        assertThat(palette).extracting(m -> m.get("name")).containsExactly("Primary", "Colour 2");
        assertThat(palette).extracting(m -> m.get("hex")).containsExactly("#112233", "#aabbcc");
    }

    @Test
    void aBrandWithoutAServableLogoHasNoLogoUrl() {
        when(brands.brandFor("u1")).thenReturn(Optional.of(brand(null, "https://elsewhere/x.png")));
        assertThat(controller.snapshot(req).get("logoUrl")).isNull();
    }

    @Test
    void svgLogoIsServedAsSvg() {
        when(brands.brandFor("u1")).thenReturn(Optional.of(brand("<svg/>", null)));
        ResponseEntity<byte[]> r = controller.logo(req);
        assertThat(r.getHeaders().getContentType().toString()).isEqualTo("image/svg+xml");
        assertThat(new String(r.getBody())).isEqualTo("<svg/>");
    }

    @Test
    void storedLogoIsReadFromBlobStorage() throws Exception {
        when(brands.brandFor("u1")).thenReturn(Optional.of(brand(null, "/api/assets/logos/a.png")));
        when(blobs.download("logos/a.png")).thenReturn(new byte[] {1, 2, 3, 4});
        assertThat(controller.logo(req).getBody()).containsExactly(1, 2, 3, 4);
    }

    @Test
    void pathTraversalIsNotServed() {
        when(brands.brandFor("u1")).thenReturn(Optional.of(brand(null, "/api/assets/../secret")));
        assertThatThrownBy(() -> controller.logo(req)).isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
