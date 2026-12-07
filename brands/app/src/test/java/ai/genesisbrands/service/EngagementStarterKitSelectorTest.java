package ai.genesisbrands.service;

import ai.genesisbrands.agent.purposeplaybook.PurposePlaybookOutput;
import ai.genesisbrands.fulfilment.StarterKitItem;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EngagementStarterKitSelectorTest {

    private static final Set<String> KEYS = new LinkedHashSet<>(List.of("cafe", "retail", "services", "tech"));
    private static final Map<String, List<String>> ALIASES = Map.of(
        "cafe", List.of("coffee shop", "bakery"), "tech", List.of("software", "saas"));

    @Test
    void matchesKeyOrAliasAsWholeWord() {
        assertEquals(Optional.of("cafe"), EngagementStarterKitSelector.match("An independent Coffee Shop in Leeds", KEYS, ALIASES));
        assertEquals(Optional.of("tech"), EngagementStarterKitSelector.match("We build SaaS tools", KEYS, ALIASES));
        assertEquals(Optional.of("retail"), EngagementStarterKitSelector.match("two retail stores", KEYS, ALIASES));
        // "technical" must not match "tech"; no match at all means empty
        assertEquals(Optional.empty(), EngagementStarterKitSelector.match("a technical consultancy", KEYS, Map.of()));
    }

    @Test
    void mostMatchesWinsAndTieGoesToFirstKey() {
        assertEquals(Optional.of("cafe"), EngagementStarterKitSelector.match("a bakery and coffee shop", KEYS, ALIASES));
        assertEquals(Optional.of("cafe"), EngagementStarterKitSelector.match("cafe with a retail corner", KEYS, ALIASES));
    }

    private StarterKitItem item(String id, String tags) {
        StarterKitItem i = new StarterKitItem();
        i.setId(id);
        i.setSectorTagsJson(tags);
        return i;
    }

    private EngagementStarterKitSelector selector(String sectorText) {
        EngagementRepository repo = mock(EngagementRepository.class);
        PurposePlaybookContextService pb = mock(PurposePlaybookContextService.class);
        Engagement e = new Engagement();
        e.setId("e1");
        e.setStatus(Engagement.Status.DONE);
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("c1")).thenReturn(List.of(e));
        PurposePlaybookOutput out = sectorText == null ? null : new PurposePlaybookOutput("e1",
            Map.of("cover", new PurposePlaybookOutput.Section("cover", "Cover", sectorText,
                    List.of("setup.businessName", "setup.sector"), "high"),
                "situation", new PurposePlaybookOutput.Section("situation", "Where you are now",
                    "We want a retail corner one day.", List.of("belief.now", "setup.stage"), "high")),
            null, null, null, 1);
        when(pb.forEngagement(any())).thenReturn(Optional.ofNullable(out));
        MockEnvironment env = new MockEnvironment()
            .withProperty("genesis.fulfilment.kits.sector-aliases.cafe[0]", "coffee shop");
        return new EngagementStarterKitSelector(repo, pb, env);
    }

    private final List<StarterKitItem> items = List.of(item("all", null), item("cup", "[\"cafe\"]"),
        item("bag", "[\"retail\"]"), item("win", "[\"cafe\",\"retail\"]"));

    @Test
    void keepsUntaggedAndMatchingItemsOnly() {
        List<String> ids = selector("Specialty coffee shop").select("c1", null, items).stream().map(StarterKitItem::getId).toList();
        assertEquals(List.of("all", "cup", "win"), ids);
    }

    @Test
    void isTheClientSectorForProductPhotos() {
        assertEquals(Optional.of("coffee"), selector("Specialty coffee shop").sectorOf("c1", List.of("bakery", "coffee")));
        assertEquals(Optional.empty(), selector("Interstellar logistics").sectorOf("c1", List.of("coffee")));
        assertEquals(Optional.empty(), selector(null).sectorOf("c1", List.of("coffee")));
        assertEquals(Optional.empty(), selector("Specialty coffee shop").sectorOf("c1", List.of()));
    }

    @Test
    void fallsBackToAllWithoutPlaybookOrMatch() {
        assertEquals(items, selector(null).select("c1", null, items));
        assertEquals(items, selector("Interstellar logistics").select("c1", null, items));
    }
}
