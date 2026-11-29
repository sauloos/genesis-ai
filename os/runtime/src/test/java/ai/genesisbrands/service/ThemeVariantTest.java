package ai.genesisbrands.service;

import ai.genesisbrands.model.Theme;
import ai.genesisbrands.repository.ThemeRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ThemeVariantTest {

    private static final String LIGHT_BASE = ":root { --theme-body-bg: #ffffff; --theme-text-primary: #111120; }";

    private static ClientBrand brand(String heading, ClientBrand.Swatch... swatches) {
        return new ClientBrand("Acme", "Go", List.of(swatches), heading, "Lato", null, null, "v1");
    }

    @Test
    void mapsPaletteRolesOntoTokens() {
        Map<String, String> t = ThemeVariantBuilder.deriveTokens(LIGHT_BASE,
            brand("Poppins", new ClientBrand.Swatch("#0b3d91", "primary"), new ClientBrand.Swatch("#222222", "neutral")));

        assertThat(t).containsEntry("--theme-accent", "#0b3d91")
            .containsEntry("--theme-link-color", "#0b3d91")
            .containsEntry("--theme-text-primary", "#222222")
            .containsEntry("--theme-input-border-focus", "#0b3d91")
            .containsEntry("--theme-font-heading", "'Poppins', sans-serif")
            .containsEntry("--theme-font-body", "'Lato', sans-serif");
    }

    @Test
    void failingContrastFallsBackToTheBaseValue() {
        // Pale yellow on white fails AA text (and the 3:1 focus ring); light grey neutral fails too.
        Map<String, String> t = ThemeVariantBuilder.deriveTokens(LIGHT_BASE,
            brand(null, new ClientBrand.Swatch("#ffee88", "primary"), new ClientBrand.Swatch("#cccccc", "neutral")));

        assertThat(t).doesNotContainKeys("--theme-accent", "--theme-link-color",
            "--theme-input-border-focus", "--theme-text-primary");
    }

    @Test
    void contrastIsJudgedAgainstTheBaseThemesBackground() {
        String dark = ":root { --theme-body-bg: #0e0e16; }";
        ClientBrand b = brand(null, new ClientBrand.Swatch("#0b3d91", "primary"));
        assertThat(ThemeVariantBuilder.deriveTokens(LIGHT_BASE, b)).containsKey("--theme-accent");
        assertThat(ThemeVariantBuilder.deriveTokens(dark, b)).doesNotContainKey("--theme-accent");
    }

    @Test
    void contrastRatioMatchesWcagReferenceValues() {
        assertThat(ThemeVariantBuilder.contrast("#000000", "#ffffff")).isBetween(20.9, 21.1);
        assertThat(ThemeVariantBuilder.contrast("#777777", "#ffffff")).isBetween(4.4, 4.6);
    }

    @Test
    void unknownFontsFallBackAndMalformedHexIsIgnored() {
        ClientBrand b = new ClientBrand("Acme", null,
            List.of(new ClientBrand.Swatch("red;}body{x:y", "primary")), "Totally Made Up Sans", "x');}", null, null, "v");
        Map<String, String> t = ThemeVariantBuilder.deriveTokens(LIGHT_BASE, b);
        assertThat(t).isEmpty();
        assertThat(ThemeVariantBuilder.compose(LIGHT_BASE, b)).doesNotContain("@import").doesNotContain("client brand");
    }

    @Test
    void composeImportsOnlyKnownFamiliesAndAppendsRootBlock() {
        String css = ThemeVariantBuilder.compose(LIGHT_BASE,
            brand("playfair display", new ClientBrand.Swatch("#0b3d91", "primary")));
        assertThat(css).startsWith("@import url('https://fonts.googleapis.com/css2?family=Lato&family=Playfair+Display&display=swap');");
        assertThat(css).contains(LIGHT_BASE).contains("client brand overrides").contains("--theme-accent: #0b3d91;");
    }

    @Test
    @SuppressWarnings("unchecked")
    void clientVariantsCanNeverBeActivated() {
        ThemeRepository repo = mock(ThemeRepository.class);
        ThemeService service = new ThemeService(repo, new ObjectMapper(), mock(ObjectProvider.class));
        Theme variant = new Theme();
        variant.setId("cv-1");
        variant.setKind(Theme.Kind.CLIENT);
        when(repo.findById("cv-1")).thenReturn(Optional.of(variant));

        assertThatThrownBy(() -> service.activate("cv-1")).isInstanceOf(IllegalStateException.class);
        verify(repo, never()).deactivateAll();
        verify(repo, never()).save(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void legacyRowsWithNullKindAreBaseAndListingHidesVariants() {
        ThemeRepository repo = mock(ThemeRepository.class);
        ThemeService service = new ThemeService(repo, new ObjectMapper(), mock(ObjectProvider.class));
        Theme legacy = new Theme();
        legacy.setId("old");
        legacy.setKind(null);
        Theme variant = new Theme();
        variant.setId("cv-1");
        variant.setKind(Theme.Kind.CLIENT);
        when(repo.findAll()).thenReturn(List.of(legacy, variant));

        assertThat(legacy.getKind()).isEqualTo(Theme.Kind.BASE);
        assertThat(service.list()).containsExactly(legacy);
        assertThat(service.list(true)).containsExactly(legacy, variant);
    }

    @Test
    @SuppressWarnings("unchecked")
    void variantIsStoredThenReusedUntilTheBrandVersionChanges() {
        ThemeRepository repo = mock(ThemeRepository.class);
        ObjectProvider<ClientBrandProvider> providers = mock(ObjectProvider.class);
        ClientBrandProvider provider = mock(ClientBrandProvider.class);
        when(providers.getIfAvailable()).thenReturn(provider);
        ThemeService service = new ThemeService(repo, new ObjectMapper(), providers);

        Theme base = new Theme();
        base.setId("base");
        base.setName("Base");
        base.setVersion("1");
        base.setCssContent(LIGHT_BASE);
        when(repo.findByActiveTrue()).thenReturn(Optional.of(base));
        when(repo.save(any(Theme.class))).thenAnswer(i -> i.getArgument(0));
        when(provider.brandFor("u1")).thenReturn(Optional.of(brand(null, new ClientBrand.Swatch("#0b3d91", "primary"))));
        when(repo.findByKindAndOwnerRef(Theme.Kind.CLIENT, "u1")).thenReturn(Optional.empty());

        Theme created = service.variantFor("u1").orElseThrow();
        assertThat(created.getKind()).isEqualTo(Theme.Kind.CLIENT);
        assertThat(created.getOwnerRef()).isEqualTo("u1");
        assertThat(created.getBaseThemeId()).isEqualTo("base");
        assertThat(created.isActive()).isFalse();
        assertThat(created.getCssContent()).contains("--theme-accent: #0b3d91;");

        // Same brand: the stored row is returned, nothing is saved again.
        when(repo.findByKindAndOwnerRef(Theme.Kind.CLIENT, "u1")).thenReturn(Optional.of(created));
        service.variantFor("u1");
        verify(repo, org.mockito.Mockito.times(1)).save(any());

        // New brand version: regenerated.
        when(provider.brandFor("u1")).thenReturn(Optional.of(new ClientBrand("Acme", "Go",
            List.of(new ClientBrand.Swatch("#8a1c1c", "primary")), null, null, null, null, "v2")));
        Theme refreshed = service.variantFor("u1").orElseThrow();
        assertThat(refreshed.getCssContent()).contains("--theme-accent: #8a1c1c;");
        assertThat(refreshed.getId()).isEqualTo(created.getId());
    }
}
