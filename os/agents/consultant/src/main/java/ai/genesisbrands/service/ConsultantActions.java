package ai.genesisbrands.service;

import ai.genesisbrands.model.ConsultantAction;
import ai.genesisbrands.repository.ConsultantActionRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Proposals the customer Consultant makes and the client confirms (see {@link ConsultantAction}).
 * A tool calls {@link #propose}; the chat lists {@link #pending} after each turn and shows a card;
 * {@link #confirm} runs the matching {@link ConsultantActionHandler} exactly once.
 */
@Service
public class ConsultantActions {

    /** A card older than this asks the client to ask again: prices and quotas move. */
    static final Duration TTL = Duration.ofMinutes(30);

    private final ConsultantActionRepository repo;
    private final Map<String, ConsultantActionHandler> handlers;
    private final ObjectMapper mapper;

    @org.springframework.beans.factory.annotation.Autowired
    public ConsultantActions(ConsultantActionRepository repo, ObjectProvider<ConsultantActionHandler> handlers, ObjectMapper mapper) {
        this(repo, handlers.orderedStream().toList(), mapper);
    }

    ConsultantActions(ConsultantActionRepository repo, List<ConsultantActionHandler> handlers, ObjectMapper mapper) {
        this.repo = repo;
        this.handlers = handlers == null ? Map.of()
            : handlers.stream().collect(Collectors.toMap(ConsultantActionHandler::type, Function.identity(), (a, b) -> a));
        this.mapper = mapper;
    }

    /** What a tool proposes. {@code blockedReason} non-null means the card shows it instead of Confirm. */
    public record Proposal(String type, String title, String detail, String cost, String blockedReason,
                           String actionUrl, String actionLabel, Map<String, String> params) {}

    /** The card, as the chat renders it. */
    public record Card(String id, String type, String title, String detail, String cost, String blockedReason,
                       String actionUrl, String actionLabel, String status, String resultMessage,
                       String resultUrl, String resultLabel, String resultImageUrl, Instant createdAt) {
        static Card of(ConsultantAction a) {
            return new Card(a.getId(), a.getType(), a.getTitle(), a.getDetail(), a.getCost(), a.getBlockedReason(),
                a.getActionUrl(), a.getActionLabel(), a.getStatus(), a.getResultMessage(),
                a.getResultUrl(), a.getResultLabel(), a.getResultImageUrl(), a.getCreatedAt());
        }
    }

    /**
     * Records a proposal for the client and returns its id. An older pending proposal with the
     * same type and params is superseded, so asking twice leaves one card.
     */
    public String propose(String clientUserId, Proposal p) {
        if (clientUserId == null || p == null || !handlers.containsKey(p.type())) {
            throw new IllegalArgumentException("No handler for action " + (p == null ? null : p.type()));
        }
        String params = write(p.params() == null ? Map.of() : p.params());
        Instant now = Instant.now();
        for (ConsultantAction old : repo.findByClientUserIdAndStatusOrderByCreatedAtAsc(clientUserId, ConsultantAction.PENDING)) {
            if (old.getType().equals(p.type()) && Objects.equals(old.getParamsJson(), params)) {
                repo.transition(old.getId(), clientUserId, ConsultantAction.PENDING, ConsultantAction.EXPIRED, now);
            }
        }
        ConsultantAction a = new ConsultantAction();
        a.setId(UUID.randomUUID().toString());
        a.setClientUserId(clientUserId);
        a.setType(p.type());
        a.setStatus(ConsultantAction.PENDING);
        a.setTitle(p.title());
        a.setDetail(p.detail());
        a.setCost(p.cost());
        a.setBlockedReason(p.blockedReason());
        a.setActionUrl(p.actionUrl());
        a.setActionLabel(p.actionLabel());
        a.setParamsJson(params);
        a.setCreatedAt(now);
        return repo.save(a).getId();
    }

    /** The client's open cards, oldest first; stale ones expire on the way. */
    public List<Card> pending(String clientUserId) {
        Instant cutoff = Instant.now().minus(TTL);
        return repo.findByClientUserIdAndStatusOrderByCreatedAtAsc(clientUserId, ConsultantAction.PENDING).stream()
            .filter(a -> {
                if (a.getCreatedAt().isAfter(cutoff)) return true;
                repo.transition(a.getId(), clientUserId, ConsultantAction.PENDING, ConsultantAction.EXPIRED, Instant.now());
                return false;
            })
            .map(Card::of)
            .toList();
    }

    /** Runs the action once. 404 for someone else's or an unknown id, 409 when it is no longer open. */
    public Card confirm(String clientUserId, String id) {
        ConsultantAction a = owned(clientUserId, id);
        if (a.getBlockedReason() != null) throw new ResponseStatusException(HttpStatus.CONFLICT, a.getBlockedReason());
        if (!a.getCreatedAt().isAfter(Instant.now().minus(TTL))) {
            repo.transition(id, clientUserId, ConsultantAction.PENDING, ConsultantAction.EXPIRED, Instant.now());
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This request has expired. Ask your consultant again.");
        }
        if (repo.transition(id, clientUserId, ConsultantAction.PENDING, ConsultantAction.CONFIRMED, Instant.now()) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This request was already answered.");
        }
        ConsultantActionHandler handler = handlers.get(a.getType());
        try {
            ConsultantActionHandler.Done done = handler.complete(clientUserId, read(a.getParamsJson()));
            a.setStatus(ConsultantAction.CONFIRMED);
            a.setResultMessage(done == null ? null : done.message());
            if (done != null) {
                a.setResultUrl(local(done.url()));
                a.setResultLabel(done.url() == null ? null : done.label());
                a.setResultImageUrl(local(done.imageUrl()));
            }
        } catch (ResponseStatusException e) {
            a.setStatus(ConsultantAction.FAILED);
            a.setResultMessage(e.getReason() != null ? e.getReason() : "That did not work. Please try again.");
        } catch (RuntimeException e) {
            a.setStatus(ConsultantAction.FAILED);
            a.setResultMessage("That did not work. Please try again.");
        }
        a.setDecidedAt(Instant.now());
        return Card.of(repo.save(a));
    }

    public Card decline(String clientUserId, String id) {
        ConsultantAction a = owned(clientUserId, id);
        if (repo.transition(id, clientUserId, ConsultantAction.PENDING, ConsultantAction.DECLINED, Instant.now()) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This request was already answered.");
        }
        a.setStatus(ConsultantAction.DECLINED);
        return Card.of(a);
    }

    /** Only same-origin paths reach the card ("/..." but not "//host"); anything else is dropped. */
    static String local(String url) {
        if (url == null || !url.startsWith("/") || url.startsWith("//") || url.startsWith("/\\")) return null;
        return url;
    }

    private ConsultantAction owned(String clientUserId, String id) {
        return repo.findById(id)
            .filter(a -> a.getClientUserId().equals(clientUserId))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private String write(Map<String, String> params) {
        try {
            return mapper.writeValueAsString(new java.util.TreeMap<>(params));
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    private Map<String, String> read(String json) {
        try {
            return json == null ? Map.of() : mapper.readValue(json, new TypeReference<Map<String, String>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }
}
