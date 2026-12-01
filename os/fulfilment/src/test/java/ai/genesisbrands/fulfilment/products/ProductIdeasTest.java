package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.photos.ProductPhotoService;
import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrandProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class ProductIdeasTest {

    private final PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    private final ObjectProvider<ClientBrandProvider> brands = mock(ObjectProvider.class);

    private ProductIdeas ideas(String logoUrl) {
        ClientBrand b = new ClientBrand("Harbour", null, List.of(), null, null, null, logoUrl, "v1");
        when(brands.getIfAvailable()).thenReturn(ref -> Optional.of(b));
        return new ProductIdeas(templates, mock(ProductPhotoService.class), mock(ProductService.class), brands,
            mock(BlobStorageService.class));
    }

    @Test
    void onlyALogoInTheAppsOwnStorageCanBeLaidOn() {
        assertEquals(Optional.of("brands/e1/logo.png"), ideas("/api/assets/brands/e1/logo.png?v=3").logoPath("c1"));
        assertTrue(ideas("https://cdn.example.com/logo.png").logoPath("c1").isEmpty());
        assertTrue(ideas("/api/assets/../secrets.png").logoPath("c1").isEmpty());
        assertTrue(ideas(null).logoPath("c1").isEmpty());
    }

    @Test
    void noLogoMeansNoIdeas() {
        ProductIdeas none = ideas(null);
        assertEquals(List.of(), none.ideas("c1"));
        assertTrue(none.image("c1", "t", "p").isEmpty());
        verifyNoInteractions(templates);
    }
}
