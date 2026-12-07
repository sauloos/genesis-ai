package ai.genesisbrands.service;

import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The brands one signed-in client is designing. A client may design several; each brand is the
 * group of their engagements that settled on the same business name (repeat runs of one brand stay
 * one brand, as earlier work inside it). An engagement whose name is not settled yet (it is still
 * reading the answers) is a brand of its own until its briefs land.
 *
 * <p>The active brand is the one the client last picked, unless they started an engagement after
 * picking: then the brand of that newest engagement is active, so a brand someone just started is
 * what they see. Everything brand-scoped on the client's screens (deliverables, next steps, the
 * header and theme, the Consultant's subject) reads {@link #activeEngagements}.
 */
@Component
public class ClientBrands {

    static final String NEW_BRAND = "New brand";
    private static final String NAME_KEY = "name:";
    private static final String ENGAGEMENT_KEY = "e:";

    private final EngagementRepository engagements;
    @Nullable private final ClientUserRepository users;
    private final ObjectMapper objectMapper;

    public ClientBrands(EngagementRepository engagements, @Nullable ClientUserRepository users, ObjectMapper objectMapper) {
        this.engagements = engagements;
        this.users = users;
        this.objectMapper = objectMapper;
    }

    /** One brand: its key (stable while the name stays), shown name, and engagements newest first. */
    public record Brand(String key, String name, List<Engagement> engagements) {
        public boolean inProgress() {
            return !engagements.isEmpty() && (engagements.get(0).getStatus() == Engagement.Status.PENDING
                || engagements.get(0).getStatus() == Engagement.Status.RUNNING);
        }
    }

    /** Every brand of this client, the one with the newest engagement first. */
    public List<Brand> brands(String clientUserId) {
        // An engagement an admin archived makes no brand.
        List<Engagement> all = engagements.findAllByClientUserIdOrderByCreatedAtDesc(clientUserId).stream()
            .filter(e -> e.getArchivedAt() == null).toList();
        Map<String, List<Engagement>> groups = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (int i = 0; i < all.size(); i++) {
            Engagement e = all.get(i);
            String name = nameOf(e);
            if (name == null) {
                // A failed run that never got a name is not a brand to switch to, unless it is the latest thing.
                if (e.getStatus() == Engagement.Status.FAILED && i > 0) continue;
                groups.computeIfAbsent(ENGAGEMENT_KEY + e.getId(), k -> new ArrayList<>()).add(e);
                continue;
            }
            String key = NAME_KEY + normalise(name);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(e);
            names.putIfAbsent(key, name.trim());
        }
        List<Brand> out = new ArrayList<>();
        groups.forEach((key, list) -> out.add(new Brand(key, names.getOrDefault(key, NEW_BRAND), List.copyOf(list))));
        return out;
    }

    /** The brand the client is working on now; empty when they have no engagements at all. */
    public Optional<Brand> active(String clientUserId) {
        List<Brand> all = brands(clientUserId);
        if (all.isEmpty()) return Optional.empty();
        ClientUser user = users == null ? null : users.findById(clientUserId).orElse(null);
        String picked = user == null ? null : user.getActiveWorkspaceId();
        Instant pickedAt = user == null ? null : user.getActiveWorkspaceAt();
        if (picked == null || pickedAt == null) return Optional.of(all.get(0));
        Instant newest = all.get(0).engagements().get(0).getCreatedAt();
        if (newest != null && newest.isAfter(pickedAt)) return Optional.of(all.get(0));
        return Optional.of(all.stream().filter(b -> b.key().equals(picked)).findFirst().orElse(all.get(0)));
    }

    /** The active brand's engagements, newest first: what brand-scoped screens list. */
    public List<Engagement> activeEngagements(String clientUserId) {
        return active(clientUserId).map(Brand::engagements).orElse(List.of());
    }

    static String normalise(String name) {
        return name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** The business name the engagement's own briefs settled, else its results' brief; null while unsettled. */
    String nameOf(Engagement e) {
        String fromBriefs = nameFromBriefs(e.getBriefsJson());
        if (fromBriefs != null) return fromBriefs;
        return nameFromResults(e.getResultsJson());
    }

    private String nameFromBriefs(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            List<DirectionBrief> briefs = objectMapper.readValue(json, new TypeReference<List<DirectionBrief>>() {});
            for (DirectionBrief b : briefs) {
                if (b != null && b.brand() != null && b.brand().name() != null && !b.brand().name().isBlank()) {
                    return b.brand().name();
                }
            }
        } catch (Exception ignored) {
            // an unreadable brief settles no name
        }
        return null;
    }

    private String nameFromResults(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            EngagementResults r = objectMapper.readValue(json, EngagementResults.class);
            if (r == null || r.directions() == null) return null;
            for (DirectionOutput d : r.directions()) {
                if (d != null && d.brief() != null && d.brief().brand() != null
                    && d.brief().brand().name() != null && !d.brief().brand().name().isBlank()) {
                    return d.brief().brand().name();
                }
            }
        } catch (Exception ignored) {
            // unreadable results settle no name
        }
        return null;
    }
}
