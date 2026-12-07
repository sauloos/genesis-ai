package ai.genesisbrands.service;

import ai.genesisbrands.agent.purposeplaybook.PurposePlaybookOutput;
import ai.genesisbrands.fulfilment.ClientSector;
import ai.genesisbrands.fulfilment.StarterKit;
import ai.genesisbrands.fulfilment.StarterKitItem;
import ai.genesisbrands.fulfilment.StarterKitSelector;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.ResolvableType;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Genesis Brands' {@link StarterKitSelector}: keeps the kit items that fit the client's sector.
 * <p>
 * The rule:
 * <ol>
 *   <li>The sector keys are not listed in code. They are the tags found on the kit's own items
 *       ({@code sectorTagsJson}, e.g. {@code cafe}, {@code retail}).</li>
 *   <li>The client's text is read server-side from their own latest DONE engagement's Purpose
 *       Playbook: the sections written from the sector, one-liner, descriptor or business-name
 *       answers (their {@code sources} name {@code setup.sector} and the like; in practice the
 *       cover). Sections are keyed by the playbook's own structure ({@code cover},
 *       {@code situation}), never by signal key. Never from a request.</li>
 *   <li>A sector key matches when the key itself, or any alias configured under
 *       {@code genesis.fulfilment.kits.sector-aliases.<key>}, appears in that text as a whole
 *       word (case-insensitive, optional plural {@code s}). The sector with the most distinct
 *       matches wins; a tie goes to the key listed first on the kit.</li>
 *   <li>Items with no sector tags always apply. Tagged items apply only when the winning sector
 *       is among their tags.</li>
 *   <li>No playbook, no text or no match: the fallback is ALL items, unchanged.</li>
 * </ol>
 * It is also the {@link ClientSector} the product photos ask: the same text and matching rule,
 * over the sector keys tagged on the photos.
 */
@Component
public class EngagementStarterKitSelector implements StarterKitSelector, ClientSector {

    /** A Shop page asks once per product; the client's text is read once a minute at most. */
    private static final Duration TEXT_TTL = Duration.ofMinutes(1);
    private record CachedText(Optional<String> text, Instant at) {}
    private final Map<String, CachedText> textCache = new ConcurrentHashMap<>();

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};
    private static final Bindable<Map<String, List<String>>> ALIASES = Bindable.of(
        ResolvableType.forClassWithGenerics(Map.class, ResolvableType.forClass(String.class),
            ResolvableType.forClassWithGenerics(List.class, String.class)));

    private final EngagementRepository engagements;
    private final PurposePlaybookContextService playbooks;
    private final Map<String, List<String>> aliases;
    private final ObjectMapper json = new ObjectMapper();

    public EngagementStarterKitSelector(EngagementRepository engagements, PurposePlaybookContextService playbooks,
                                        Environment env) {
        this.engagements = engagements;
        this.playbooks = playbooks;
        this.aliases = Binder.get(env).bind("genesis.fulfilment.kits.sector-aliases", ALIASES).orElse(Map.of());
    }

    @Override
    public List<StarterKitItem> select(String clientRef, StarterKit kit, List<StarterKitItem> items) {
        Set<String> keys = new LinkedHashSet<>();
        items.forEach(i -> keys.addAll(tags(i)));
        if (keys.isEmpty()) return items;
        Optional<String> sector = clientText(clientRef).flatMap(t -> match(t, keys, aliases));
        if (sector.isEmpty()) return items;
        return items.stream().filter(i -> {
            List<String> tags = tags(i);
            return tags.isEmpty() || tags.contains(sector.get());
        }).toList();
    }

    @Override
    public Optional<String> sectorOf(String clientRef, Collection<String> keys) {
        if (clientRef == null || keys == null || keys.isEmpty()) return Optional.empty();
        return cachedText(clientRef).flatMap(t -> match(t, new LinkedHashSet<>(keys), aliases));
    }

    private Optional<String> cachedText(String clientRef) {
        Instant now = Instant.now();
        CachedText c = textCache.get(clientRef);
        if (c != null && c.at().plus(TEXT_TTL).isAfter(now)) return c.text();
        if (textCache.size() > 5_000) textCache.clear();
        Optional<String> text = clientText(clientRef);
        textCache.put(clientRef, new CachedText(text, now));
        return text;
    }

    /** Pure matching rule, see the class comment. Visible for tests. */
    static Optional<String> match(String text, Set<String> keys, Map<String, List<String>> aliases) {
        String hay = text.toLowerCase(Locale.ROOT);
        String best = null;
        int bestHits = 0;
        for (String key : keys) {
            List<String> words = new ArrayList<>();
            words.add(key);
            words.addAll(aliases.getOrDefault(key, List.of()));
            int hits = 0;
            for (String w : words) {
                if (w == null || w.isBlank()) continue;
                Pattern p = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(w.toLowerCase(Locale.ROOT).strip())
                    + "s?(?![\\p{L}\\p{N}])");
                if (p.matcher(hay).find()) hits++;
            }
            if (hits > bestHits) {
                best = key;
                bestHits = hits;
            }
        }
        return Optional.ofNullable(best);
    }

    private Optional<String> clientText(String clientRef) {
        return engagements.findAllByClientUserIdOrderByCreatedAtDesc(clientRef).stream()
            .filter(e -> e.getStatus() == Engagement.Status.DONE)
            .map(Engagement::getId)
            .map(playbooks::forEngagement)
            .flatMap(Optional::stream)
            .findFirst()
            .map(EngagementStarterKitSelector::setupText)
            .filter(t -> !t.isBlank());
    }

    /** The signals that say what the business is; a section written from any of them is read. */
    private static final Set<String> SECTOR_SIGNALS = Set.of("setup.sector", "setup.oneLiner", "setup.descriptor",
        "setup.businessName");

    static String setupText(PurposePlaybookOutput p) {
        StringBuilder sb = new StringBuilder();
        p.sections().forEach((k, s) -> {
            if (s == null || s.body() == null) return;
            boolean fromSector = s.sources().stream().anyMatch(SECTOR_SIGNALS::contains)
                || (k != null && k.startsWith("setup."));
            if (fromSector) sb.append(s.body()).append('\n');
        });
        return sb.toString();
    }

    private List<String> tags(StarterKitItem item) {
        String t = item.getSectorTagsJson();
        if (t == null || t.isBlank()) return List.of();
        try {
            return json.readValue(t, STRINGS).stream().map(s -> s.toLowerCase(Locale.ROOT).strip()).toList();
        } catch (Exception e) {
            return List.of();
        }
    }
}
