package ai.genesisbrands.service;

import java.time.Instant;
import java.util.Map;

/**
 * One thing a client has to decide on (a regeneration draft, a standing-agent item, ...),
 * in a shape the generic inbox can list without knowing where it came from.
 *
 * @param id        provider-unique and prefixed with the kind, e.g. {@code regen:<jobId>}
 * @param kind      the provider's {@link ClientDecisionProvider#kind()}
 * @param agentName display name of the agent that made it, may be null
 * @param preview   what to show before deciding
 * @param actions   button labels
 * @param openUrl   optional page where the client can see it in full
 * @param payload   optional kind-specific data for richer rendering
 */
public record ClientDecision(
    String id,
    String kind,
    String title,
    String summary,
    Instant createdAt,
    String agentId,
    String agentName,
    Preview preview,
    Actions actions,
    String openUrl,
    Map<String, Object> payload
) {
    /** {@code type} is one of text, image, html or asset; only the matching fields are set. */
    public record Preview(String type, String text, String imageUrl, String html) {
        public static Preview text(String text) { return new Preview("text", text, null, null); }
        public static Preview image(String imageUrl) { return new Preview("image", null, imageUrl, null); }
        public static Preview html(String html) { return new Preview("html", null, null, html); }
        public static Preview asset(String imageUrl, String text) { return new Preview("asset", text, imageUrl, null); }
    }

    public record Actions(String approve, String reject) {
        public static Actions defaults() { return new Actions("Approve", "Reject"); }
    }
}
