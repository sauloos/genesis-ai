package ai.genesisbrands.fulfilment;

import ai.genesisbrands.agent.brandpattern.BrandPatternCoreAgent;
import ai.genesisbrands.agent.marketingprint.MarketingPrintCoreAgent;
import ai.genesisbrands.agent.merchgraphics.MerchGraphicsCoreAgent;
import ai.genesisbrands.agent.officetemplates.OfficeTemplatesCoreAgent;
import ai.genesisbrands.agent.packaging.PackagingCoreAgent;
import ai.genesisbrands.agent.signage.SignageCoreAgent;
import ai.genesisbrands.agent.socialkit.SocialKitCoreAgent;
import ai.genesisbrands.agent.stationery.StationeryCoreAgent;
import ai.genesisbrands.fulfilment.render.AssetKindCatalog;
import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.fulfilment.render.DefaultLayoutRenderer;
import ai.genesisbrands.fulfilment.render.HtmlPageRasterizer;
import ai.genesisbrands.fulfilment.render.LayoutFamily;
import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The 8 asset agents as adopted by genesis-brands: each kind they claim has a default layout in
 * its own asset-kinds.yml, no kind is claimed twice, each ships its evaluator config and a
 * playground view, and every kind composes to HTML with the sample brand.
 */
class AssetAgentKindsTest {

    private static final List<CoreAgent> AGENTS = List.of(new StationeryCoreAgent(), new MarketingPrintCoreAgent(),
        new SignageCoreAgent(), new MerchGraphicsCoreAgent(), new PackagingCoreAgent(), new BrandPatternCoreAgent(),
        new SocialKitCoreAgent(), new OfficeTemplatesCoreAgent());

    private final ObjectMapper mapper = new ObjectMapper();
    private final AssetKindCatalog catalog = new AssetKindCatalog(mapper);

    @Test
    void everyClaimedKindHasExactlyOneDefaultLayout() {
        Set<String> seen = new HashSet<>();
        for (CoreAgent a : AGENTS) {
            assertThat(a.outputMode()).isEqualTo(OutputMode.CREATE);
            assertThat(a.hasLiveView()).isFalse();
            assertThat(a.defaultAvailableForLiveView()).isFalse();
            assertThat(a.defaultAvailableForConsultant()).isTrue();
            assertThat(catalog.forAgent(a.agentId())).extracting(AssetKindCatalog.AssetKind::id)
                .as(a.agentId()).containsExactlyInAnyOrderElementsOf(a.producesAssetKinds());
            for (String k : a.producesAssetKinds()) assertThat(seen.add(k)).as("kind %s claimed twice", k).isTrue();
        }
    }

    @Test
    void eachAgentShipsItsConfigPromptsAndPlayground() throws Exception {
        PathMatchingResourcePatternResolver r = new PathMatchingResourcePatternResolver();
        for (CoreAgent a : AGENTS) {
            String id = a.agentId();
            for (String path : List.of("agents/" + id + "/agent.yml", "agents/" + id + "/system.md",
                "agents/" + id + "-evaluator/agent.yml", "agents/" + id + "-evaluator/system.md",
                "static/agent-views/" + id + "/playground.js")) {
                assertThat(r.getResource("classpath:" + path).exists()).as(path).isTrue();
            }
        }
        assertThat(r.getResource("classpath:agents/_shared/asset-design-evaluator.md").exists()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyKindComposesWithTheSampleBrand() {
        ObjectProvider<HtmlPageRasterizer> none = mock(ObjectProvider.class);
        DefaultLayoutRenderer renderer = new DefaultLayoutRenderer(none, catalog, mapper, false);
        Map<String, Object> brand = BrandTokens.sampleBrand().toMap();
        for (AssetKindCatalog.AssetKind k : catalog.all()) {
            PrintTemplate t = new PrintTemplate();
            t.setName(k.label());
            t.setAssetKind(k.id());
            t.setPrintSpecJson(k.specJson());
            for (boolean proof : new boolean[]{false, true}) {
                DefaultLayoutRenderer.RenderSet out = renderer.renderAll(t, brand,
                    // Not the brand name: beside a logo that carries it, the name is not set again.
                    Map.of("headline", "Bread & Coffee", "body", "Fresh every morning."), proof);
                assertThat(out.html()).as(k.id()).contains("<div class=\"page\">", "<div class=\"safe ").doesNotContain("<script");
                // A letterhead is a header and footer band around a blank middle, so it sets no headline.
                if ((k.family() == LayoutFamily.POSTER || k.family() == LayoutFamily.DOCUMENT)
                    && !"letterhead".equals(k.id())) {
                    assertThat(out.html()).as(k.id()).contains("Bread &amp; Coffee");
                }
                assertThat(out.family()).isEqualTo(k.family());
            }
        }
    }
}
